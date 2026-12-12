package tn.fstsbz.restou.serveur.metier;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import tn.fstsbz.restou.commun.Config;
import tn.fstsbz.restou.commun.IdentifiantCarte;
import tn.fstsbz.restou.commun.Journal;
import tn.fstsbz.restou.commun.Montant;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.ResultatAchatDTO;
import tn.fstsbz.restou.commun.exception.CarteDejaExistanteException;
import tn.fstsbz.restou.commun.exception.CarteInconnueException;
import tn.fstsbz.restou.commun.exception.LimiteAtteinteException;
import tn.fstsbz.restou.commun.exception.RestoException;
import tn.fstsbz.restou.commun.exception.SoldeInsuffisantException;
import tn.fstsbz.restou.serveur.stockage.StockageJson;

/**
 * CŒUR MÉTIER : toutes les règles du restaurant sont ici et seulement ici.
 * RMI, gRPC et TCP ne font qu'appeler ces méthodes.
 *
 * Contrôle de saisie : tout identifiant de carte est validé et normalisé par
 * IdentifiantCarte (format C001..C999). Le serveur ne fait JAMAIS confiance au client.
 *
 * Règles de verrouillage (pour éviter tout interblocage) :
 *  1. Chaque carte est protégée par son propre verrou : synchronized (carte).
 *  2. La sauvegarde prend verrouSauvegarde PUIS les verrous des cartes.
 *  3. On n'appelle JAMAIS sauvegarder() ni les écouteurs en tenant le verrou d'une carte.
 */
public class ServiceCartes {

    private static final String TAG = "METIER";

    private final Map<String, Carte> cartes = new ConcurrentHashMap<>();
    private final Map<UUID, ReponseMemorisee> reponsesMemorisees = new ConcurrentHashMap<>();
    private final List<EcouteurEvenements> ecouteurs = new CopyOnWriteArrayList<>();
    private final Object verrouSauvegarde = new Object();

    private final StockageJson stockage;
    private final long seuilAlerteMillimes;
    private final long prixTicketMillimes;

    /** volatile : une modification par le gestionnaire est vue immédiatement par tous les threads. */
    private volatile int lmax;
    private volatile String menuDuJour = "Aucun menu publié pour le moment.";

    /** Réponse d'un achat mémorisée pour le "au plus une fois" : un succès OU une erreur métier. */
    private record ReponseMemorisee(ResultatAchatDTO resultat, RestoException erreur) {
        ResultatAchatDTO rejouer() throws RestoException {
            if (erreur != null) {
                throw erreur;
            }
            return resultat;
        }
    }

    public ServiceCartes(int lmax, long seuilAlerteMillimes, long prixTicketMillimes, StockageJson stockage) {
        if (lmax <= 0) {
            throw new IllegalArgumentException("Lmax doit être strictement positif");
        }
        if (prixTicketMillimes <= 0) {
            throw new IllegalArgumentException("Le prix du ticket doit être strictement positif");
        }
        this.lmax = lmax;
        this.seuilAlerteMillimes = seuilAlerteMillimes;
        this.prixTicketMillimes = prixTicketMillimes;
        this.stockage = stockage;

        for (Carte carte : stockage.charger()) {
            cartes.put(carte.getId(), carte);
        }
        Journal.info(TAG, cartes.size() + " carte(s) chargée(s) depuis " + stockage.chemin());
    }

    /** Construit le service à partir de config.properties. */
    public static ServiceCartes depuisConfig(Config config) {
        return new ServiceCartes(config.lmax(), config.seuilAlerteMillimes(), config.prixTicketMillimes(),
                new StockageJson(Path.of(config.fichierCartes())));
    }

    // =====================================================================
    //  Gestionnaire : créer, recharger, publier le menu, modifier Lmax
    // =====================================================================

    public CarteDTO creerCarte(String id, String nom, long soldeInitialMillimes) throws CarteDejaExistanteException {
        String idPropre = IdentifiantCarte.normaliser(id);   // IllegalArgumentException si format invalide
        String nomPropre = exigerTexte(nom, "Le nom");
        if (soldeInitialMillimes < 0) {
            throw new IllegalArgumentException("Le solde initial ne peut pas être négatif");
        }

        Carte nouvelle = new Carte(idPropre, nomPropre, soldeInitialMillimes);
        // putIfAbsent est atomique : deux créations simultanées du même id -> une seule réussit
        if (cartes.putIfAbsent(idPropre, nouvelle) != null) {
            throw new CarteDejaExistanteException(idPropre);
        }
        sauvegarder();
        Journal.info(TAG, "Carte créée : " + idPropre + " (" + nomPropre + "), solde "
                + Montant.format(soldeInitialMillimes));
        synchronized (nouvelle) {
            return nouvelle.versDTO();
        }
    }

    public CarteDTO recharger(String id, long montantMillimes) throws CarteInconnueException {
        if (montantMillimes <= 0) {
            throw new IllegalArgumentException("Le montant de recharge doit être strictement positif");
        }
        Carte carte = trouver(id);
        CarteDTO apres;
        synchronized (carte) {
            carte.reinitialiserSiNouveauJour(LocalDate.now());
            carte.setSoldeMillimes(Math.addExact(carte.getSoldeMillimes(), montantMillimes));
            apres = carte.versDTO();
        }
        sauvegarder();
        Journal.info(TAG, "Recharge de " + Montant.format(montantMillimes) + " sur " + apres.id()
                + " -> solde " + Montant.format(apres.soldeMillimes()));
        return apres;
    }

    public void publierMenu(String menu) {
        String menuPropre = exigerTexte(menu, "Le menu");
        this.menuDuJour = menuPropre;
        Journal.info(TAG, "Menu publié : " + menuPropre);
        notifier(e -> e.menuPublie(menuPropre));
    }

    public void modifierLmax(int nouvelleValeur) {
        if (nouvelleValeur <= 0) {
            throw new IllegalArgumentException("Lmax doit être strictement positif (reçu : " + nouvelleValeur + ")");
        }
        int ancienne = this.lmax;
        this.lmax = nouvelleValeur;
        String message = "Lmax modifié à chaud : " + ancienne + " -> " + nouvelleValeur;
        Journal.alerte(TAG, message);
        notifier(e -> e.alerte(message));
    }

    /** Permet aux autres composants (ex. supervision des tourniquets) de lever une alerte. */
    public void signalerAlerte(String message) {
        Journal.alerte(TAG, message);
        notifier(e -> e.alerte(message));
    }

    // =====================================================================
    //  Étudiant : consulter, acheter
    // =====================================================================

    public CarteDTO consulter(String id) throws CarteInconnueException {
        Carte carte = trouver(id);
        synchronized (carte) {
            carte.reinitialiserSiNouveauJour(LocalDate.now());
            return carte.versDTO();
        }
    }

    /**
     * Achat d'un ticket, protégé "au plus une fois" (A5) et contre la concurrence (A3).
     * Tout se passe dans UNE section critique sur la carte :
     * vérification du requestId -> nouveau jour ? -> Lmax -> solde -> débit -> mémorisation.
     */
    public ResultatAchatDTO acheterTicket(String id, UUID requestId) throws RestoException {
        if (requestId == null) {
            throw new IllegalArgumentException("Le requestId est obligatoire");
        }
        Carte carte = trouver(id);

        ResultatAchatDTO resultat;
        CarteDTO etatApres;
        synchronized (carte) {
            ReponseMemorisee deja = reponsesMemorisees.get(requestId);
            if (deja != null) {
                Journal.info(TAG, "Rejeu de la requête " + court(requestId)
                        + " : réponse mémorisée renvoyée, AUCUN nouveau débit");
                return deja.rejouer();
            }
            try {
                resultat = executerAchat(carte, requestId);
            } catch (RestoException erreurMetier) {
                reponsesMemorisees.put(requestId, new ReponseMemorisee(null, erreurMetier));
                Journal.info(TAG, "Achat refusé pour " + carte.getId() + " : " + erreurMetier.getMessage());
                throw erreurMetier;
            }
            reponsesMemorisees.put(requestId, new ReponseMemorisee(resultat, null));
            etatApres = carte.versDTO();
        }

        // ---- Hors du verrou : sauvegarde et notifications (règle n° 3) ----
        sauvegarder();
        final ResultatAchatDTO resultatFinal = resultat;
        final CarteDTO carteFinale = etatApres;
        Journal.info(TAG, "Vente : " + carteFinale.id() + " | " + resultatFinal.resume());
        notifier(e -> e.venteEffectuee(carteFinale, resultatFinal));

        if (carteFinale.soldeMillimes() < seuilAlerteMillimes) {
            Journal.alerte(TAG, "Solde faible pour " + carteFinale.id() + " : "
                    + Montant.format(carteFinale.soldeMillimes()) + " < " + Montant.format(seuilAlerteMillimes));
            notifier(e -> e.soldeFaible(carteFinale, seuilAlerteMillimes));
        }
        return resultatFinal;
    }

    /** Appelée UNIQUEMENT sous le verrou de la carte. */
    private ResultatAchatDTO executerAchat(Carte carte, UUID requestId) throws RestoException {
        carte.reinitialiserSiNouveauJour(LocalDate.now());
        int limite = this.lmax; // une seule lecture de la valeur volatile

        if (carte.getTicketsAchetes() >= limite) {
            throw new LimiteAtteinteException(limite);
        }
        if (carte.getSoldeMillimes() < prixTicketMillimes) {
            throw new SoldeInsuffisantException(carte.getSoldeMillimes(), prixTicketMillimes);
        }
        carte.setSoldeMillimes(carte.getSoldeMillimes() - prixTicketMillimes);
        carte.setTicketsAchetes(carte.getTicketsAchetes() + 1);

        return new ResultatAchatDTO(requestId, carte.getId(), carte.getSoldeMillimes(),
                carte.getTicketsAchetes(), limite, Instant.now());
    }

    // =====================================================================
    //  Tourniquet
    // =====================================================================

    /** @return true si la carte a un ticket du jour non utilisé (il est alors consommé). */
    public boolean validerPassage(String id) throws CarteInconnueException {
        Carte carte = trouver(id);
        boolean autorise;
        synchronized (carte) {
            carte.reinitialiserSiNouveauJour(LocalDate.now());
            autorise = carte.nombreTicketsDisponibles() > 0;
            if (autorise) {
                carte.setTicketsUtilises(carte.getTicketsUtilises() + 1);
            }
        }
        if (autorise) {
            sauvegarder();
        }
        return autorise;
    }

    // =====================================================================
    //  Consultations et statistiques
    // =====================================================================

    public String menuDuJour() {
        return menuDuJour;
    }

    public int lmax() {
        return lmax;
    }

    public long seuilAlerteMillimes() {
        return seuilAlerteMillimes;
    }

    public long prixTicketMillimes() {
        return prixTicketMillimes;
    }

    public int nombreCartes() {
        return cartes.size();
    }

    /** Nombre de tickets vendus aujourd'hui, calculé à partir des cartes (survit au redémarrage). */
    public int ventesDuJour() {
        LocalDate aujourdhui = LocalDate.now();
        int total = 0;
        for (Carte carte : cartes.values()) {
            synchronized (carte) {
                if (aujourdhui.equals(carte.getDateTickets())) {
                    total += carte.getTicketsAchetes();
                }
            }
        }
        return total;
    }

    public long recetteDuJourMillimes() {
        return ventesDuJour() * prixTicketMillimes;
    }

    public List<CarteDTO> listerCartes() {
        List<CarteDTO> liste = new ArrayList<>();
        for (Carte carte : cartes.values()) {
            synchronized (carte) {
                carte.reinitialiserSiNouveauJour(LocalDate.now());
                liste.add(carte.versDTO());
            }
        }
        liste.sort(Comparator.comparing(CarteDTO::id));
        return liste;
    }

    // =====================================================================
    //  Écouteurs (patron Observateur)
    // =====================================================================

    public void ajouterEcouteur(EcouteurEvenements ecouteur) {
        ecouteurs.add(ecouteur);
    }

    public void retirerEcouteur(EcouteurEvenements ecouteur) {
        ecouteurs.remove(ecouteur);
    }

    /** Un écouteur défaillant ne doit jamais casser une opération métier déjà validée. */
    private void notifier(Consumer<EcouteurEvenements> action) {
        for (EcouteurEvenements ecouteur : ecouteurs) {
            try {
                action.accept(ecouteur);
            } catch (RuntimeException e) {
                Journal.erreur(TAG, "Écouteur en erreur (ignoré) : " + e.getMessage());
            }
        }
    }

    // =====================================================================
    //  Outils internes
    // =====================================================================

    /**
     * Recherche une carte après CONTRÔLE DU FORMAT.
     * @throws IllegalArgumentException si le format est invalide (ex. "20")
     * @throws CarteInconnueException  si le format est bon mais que la carte n'existe pas (ex. "C999")
     */
    private Carte trouver(String id) throws CarteInconnueException {
        String idNormalise = IdentifiantCarte.normaliser(id);
        Carte carte = cartes.get(idNormalise);
        if (carte == null) {
            throw new CarteInconnueException(idNormalise);
        }
        return carte;
    }

    /**
     * Sauvegarde un INSTANTANÉ cohérent de toutes les cartes.
     * verrouSauvegarde garantit qu'une seule écriture a lieu à la fois et que
     * les écritures se font dans l'ordre des instantanés (aucune modification perdue).
     */
    private void sauvegarder() {
        synchronized (verrouSauvegarde) {
            List<Carte> instantane = new ArrayList<>();
            for (Carte carte : cartes.values()) {
                synchronized (carte) {
                    instantane.add(carte.copie());
                }
            }
            instantane.sort(Comparator.comparing(Carte::getId));
            try {
                stockage.sauvegarder(instantane);
            } catch (IOException e) {
                Journal.erreur(TAG, "Sauvegarde impossible : " + e.getMessage());
            }
        }
    }

    private static String exigerTexte(String valeur, String libelle) {
        if (valeur == null || valeur.isBlank()) {
            throw new IllegalArgumentException(libelle + " est obligatoire");
        }
        return valeur.trim();
    }

    private static String court(UUID uuid) {
        return uuid.toString().substring(0, 8);
    }
}