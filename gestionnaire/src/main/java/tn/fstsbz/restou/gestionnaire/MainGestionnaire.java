package tn.fstsbz.restou.gestionnaire;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import tn.fstsbz.restou.commun.Config;
import tn.fstsbz.restou.commun.IdentifiantCarte;
import tn.fstsbz.restou.commun.Montant;
import tn.fstsbz.restou.commun.grpc.BilanImport;
import tn.fstsbz.restou.commun.grpc.CarteReponse;
import tn.fstsbz.restou.commun.grpc.CreerCarteRequete;
import tn.fstsbz.restou.commun.grpc.Evenement;
import tn.fstsbz.restou.commun.grpc.StatistiquesReponse;

/**
 * Application gestionnaire (client gRPC, variante V2).
 * Lancement : java -jar gestionnaire\target\gestionnaire.jar [adresseServeur]
 */
public final class MainGestionnaire {

    private static final DateTimeFormatter HEURE = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static volatile boolean suiviActif = false;

    private MainGestionnaire() {
    }

    public static void main(String[] args) throws Exception {
        Config config = Config.charger();
        String hote = (args.length >= 1) ? args[0] : "127.0.0.1";
        BufferedReader console = new BufferedReader(new InputStreamReader(System.in));

        System.out.println();
        System.out.println("=== RestoU Connect - Espace gestionnaire (gRPC) ===");

        try (ClientGestion client = new ClientGestion(hote, config.portGrpc(), config.delaiAppelSecondes())) {
            demarrerSuivi(client);   // ventes et alertes en direct dès le lancement

            boolean continuer = true;
            while (continuer) {
                afficherMenu();
                String choix = console.readLine();
                if (choix == null) {
                    break;
                }
                try {
                    switch (choix.trim()) {
                        case "1" -> creerCarte(client, console);
                        case "2" -> recharger(client, console);
                        case "3" -> publierMenu(client, console);
                        case "4" -> afficherStatistiques(client.statistiques());
                        case "5" -> demarrerSuivi(client);
                        case "6" -> importer(client, console);
                        case "7" -> modifierLmax(client, console);
                        case "0" -> continuer = false;
                        default -> System.out.println("   Choix invalide.");
                    }
                } catch (StatusRuntimeException e) {
                    System.out.println("   [ERREUR " + ClientGestion.decrire(e) + "]");
                } catch (IllegalArgumentException e) {
                    System.out.println("   [SAISIE INVALIDE] " + e.getMessage());
                }
            }
        }
        System.out.println("Au revoir !");
        System.exit(0);
    }

    // ------------------------------------------------------------------

    private static void creerCarte(ClientGestion client, BufferedReader console) throws IOException {
        String id = lireIdentifiant(console);
        String nom = lire(console, "Nom de l'étudiant : ");
        long solde = Montant.depuisDinars(lire(console, "Solde initial en DT (ex. 0 ou 4) : "));
        CarteReponse carte = client.creerCarte(id, nom, solde);
        System.out.println("   [CARTE CRÉÉE] " + carte.getId() + " (" + carte.getNom() + ") | solde "
                + Montant.format(carte.getSoldeMillimes()));
    }

    private static void recharger(ClientGestion client, BufferedReader console) throws IOException {
        String id = lireIdentifiant(console);
        long montant = Montant.depuisDinars(lire(console, "Montant à recharger en DT (ex. 4) : "));
        CarteReponse carte = client.recharger(id, montant);
        System.out.println("   [RECHARGE OK] " + carte.getId() + " | nouveau solde "
                + Montant.format(carte.getSoldeMillimes()));
    }

    private static void publierMenu(ClientGestion client, BufferedReader console) throws IOException {
        String menu = lire(console, "Menu du jour : ");
        System.out.println("   [OK] " + client.publierMenu(menu).getMessage());
    }

    private static void modifierLmax(ClientGestion client, BufferedReader console) throws IOException {
        int lmax;
        try {
            lmax = Integer.parseInt(lire(console, "Nouvelle valeur de Lmax : "));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Lmax doit être un nombre entier");
        }
        System.out.println("   [OK] " + client.modifierLmax(lmax).getMessage());
    }

    private static void afficherStatistiques(StatistiquesReponse s) {
        System.out.println("   --- Statistiques du jour ---");
        System.out.println("   Tickets vendus : " + s.getVentesDuJour());
        System.out.println("   Recette        : " + Montant.format(s.getRecetteMillimes()));
        System.out.println("   Cartes         : " + s.getNombreCartes());
        System.out.println("   Lmax / seuil S : " + s.getLmax() + " / " + Montant.format(s.getSeuilAlerteMillimes()));
        System.out.println("   Tourniquets    : " + s.getTourniquetsConnectesList());
    }

    /** Flux client : lit un CSV "id;nom;solde" et envoie toutes les cartes dans un seul flux. */
    private static void importer(ClientGestion client, BufferedReader console) throws Exception {
        String saisie = lire(console, "Fichier CSV (Entrée = cartes.csv) : ");
        Path fichier = Path.of(saisie.isBlank() ? "cartes.csv" : saisie);
        List<CreerCarteRequete> cartes = new ArrayList<>();
        for (String ligne : Files.readAllLines(fichier, StandardCharsets.UTF_8)) {
            String l = ligne.trim();
            if (l.isEmpty() || l.startsWith("#")) {
                continue;
            }
            String[] champs = l.split(";");
            if (champs.length != 3) {
                System.out.println("   Ligne ignorée (3 champs attendus) : " + l);
                continue;
            }
            try {
                cartes.add(CreerCarteRequete.newBuilder()
                        .setId(champs[0].trim())   // envoyé tel quel : le SERVEUR contrôle le format
                        .setNom(champs[1].trim())
                        .setSoldeInitialMillimes(Montant.depuisDinars(champs[2]))
                        .build());
            } catch (IllegalArgumentException e) {
                System.out.println("   Ligne ignorée (" + e.getMessage() + ") : " + l);
            }
        }
        System.out.println("   Envoi de " + cartes.size() + " carte(s) dans un flux client...");
        BilanImport bilan = client.importerCartes(cartes);
        System.out.println("   [BILAN] " + bilan.getCrees() + " créée(s), " + bilan.getRefuses() + " refusée(s)");
        bilan.getErreursList().forEach(err -> System.out.println("     - " + err));
    }

    /** Flux serveur : chaque événement s'affiche dès qu'il arrive. */
    private static void demarrerSuivi(ClientGestion client) {
        if (suiviActif) {
            System.out.println("   Le suivi en direct est déjà actif.");
            return;
        }
        suiviActif = true;
        client.suivreVentes(new StreamObserver<>() {
            @Override
            public void onNext(Evenement e) {
                String heure = LocalTime.ofInstant(Instant.ofEpochMilli(e.getHorodatageMs()), ZoneId.systemDefault())
                        .format(HEURE);
                String texte = switch (e.getType()) {
                    case VENTE -> "[VENTE] " + e.getIdCarte() + " | " + e.getMessage()
                            + " | solde " + Montant.format(e.getSoldeMillimes());
                    case SOLDE_FAIBLE -> "[ALERTE SOLDE] " + e.getIdCarte() + " : "
                            + Montant.format(e.getSoldeMillimes()) + " (" + e.getMessage() + ")";
                    case MENU_PUBLIE -> "[MENU PUBLIÉ] " + e.getMessage();
                    default -> "[INFO] " + e.getMessage();
                };
                System.out.println();
                System.out.println("  >>> " + heure + " " + texte);
                System.out.print("Votre choix > ");
            }

            @Override
            public void onError(Throwable t) {
                suiviActif = false;
                System.out.println();
                System.out.println("  >>> [SUIVI INTERROMPU] " + Status.fromThrowable(t).getCode()
                        + " (choix 5 pour le relancer)");
                System.out.print("Votre choix > ");
            }

            @Override
            public void onCompleted() {
                suiviActif = false;
                System.out.println();
                System.out.println("  >>> [SUIVI TERMINÉ] le serveur a fermé le flux");
            }
        });
    }

    // ------------------------------------------------------------------

    /** Contrôle de saisie côté client : on redemande tant que le format est faux. */
    private static String lireIdentifiant(BufferedReader console) throws IOException {
        while (true) {
            String saisie = lire(console, "Identifiant de carte (ex. C001) : ");
            if (IdentifiantCarte.estValide(saisie)) {
                return IdentifiantCarte.normaliser(saisie);
            }
            System.out.println("   [SAISIE INVALIDE] format attendu : " + IdentifiantCarte.FORMAT);
        }
    }

    private static String lire(BufferedReader console, String invite) throws IOException {
        System.out.print("   " + invite);
        String ligne = console.readLine();
        return (ligne == null) ? "" : ligne.trim();
    }

    private static void afficherMenu() {
        System.out.println();
        System.out.println("--- Gestionnaire ---");
        System.out.println("  1. Créer une carte");
        System.out.println("  2. Recharger une carte");
        System.out.println("  3. Publier le menu du jour");
        System.out.println("  4. Statistiques du jour");
        System.out.println("  5. (Re)lancer le suivi en direct");
        System.out.println("  6. Importer des cartes (CSV, flux client)");
        System.out.println("  7. Modifier Lmax");
        System.out.println("  0. Quitter");
        System.out.print("Votre choix > ");
    }
}