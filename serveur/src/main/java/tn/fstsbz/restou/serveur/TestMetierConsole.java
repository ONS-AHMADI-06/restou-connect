package tn.fstsbz.restou.serveur;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import tn.fstsbz.restou.commun.Config;
import tn.fstsbz.restou.commun.Journal;
import tn.fstsbz.restou.commun.Montant;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.ResultatAchatDTO;
import tn.fstsbz.restou.commun.exception.CarteDejaExistanteException;
import tn.fstsbz.restou.commun.exception.CarteInconnueException;
import tn.fstsbz.restou.commun.exception.LimiteAtteinteException;
import tn.fstsbz.restou.commun.exception.SoldeInsuffisantException;
import tn.fstsbz.restou.serveur.metier.EcouteurEvenements;
import tn.fstsbz.restou.serveur.metier.ServiceCartes;
import tn.fstsbz.restou.serveur.stockage.StockageJson;

/**
 * Étape 1 du sujet : tester le cœur métier en console, SANS réseau.
 * Achat, refus à Lmax, rejeu, alerte S, passage, concurrence, Lmax à chaud, redémarrage.
 */
public final class TestMetierConsole {

    private static int reussis = 0;
    private static int echecs = 0;

    @FunctionalInterface
    private interface Action {
        void executer() throws Exception;
    }

    public static void main(String[] args) throws Exception {
        Config config = Config.charger();
        Journal.info("TEST", "Configuration : " + config.resume());

        int lmax = config.lmax();
        long prix = config.prixTicketMillimes();
        long seuil = config.seuilAlerteMillimes();

        // Fichier séparé pour ne pas toucher aux vraies données
        Path fichierTest = Path.of("donnees", "test-cartes.json");
        Files.deleteIfExists(fichierTest);
        ServiceCartes service = new ServiceCartes(lmax, seuil, prix, new StockageJson(fichierTest));

        AtomicInteger alertesSoldeFaible = new AtomicInteger();
        service.ajouterEcouteur(new EcouteurEvenements() {
            @Override
            public void soldeFaible(CarteDTO carte, long seuilMillimes) {
                alertesSoldeFaible.incrementAndGet();
            }
        });

        // ------------------------------------------------------------------
        titre("1. Création et recharge");
        service.creerCarte("C001", "Etudiant 1", 0);
        CarteDTO c1 = service.recharger("C001", Montant.depuisDinars("5"));
        verifier(c1.soldeMillimes() == 5000, "Recharge de 5 DT -> " + Montant.format(c1.soldeMillimes()));
        verifierException(() -> service.creerCarte("C001", "Doublon", 0),
                CarteDejaExistanteException.class, "Création d'une carte existante refusée");
        verifierException(() -> service.recharger("C001", -1000),
                IllegalArgumentException.class, "Recharge négative refusée");

        // ------------------------------------------------------------------
        titre("2. Achats jusqu'à Lmax = " + lmax);
        UUID premiereRequete = UUID.randomUUID();
        ResultatAchatDTO premierAchat = service.acheterTicket("C001", premiereRequete);
        System.out.println("    " + premierAchat.resume());
        for (int i = 2; i <= lmax; i++) {
            System.out.println("    " + service.acheterTicket("C001", UUID.randomUUID()).resume());
        }
        verifierException(() -> service.acheterTicket("C001", UUID.randomUUID()),
                LimiteAtteinteException.class, "Achat n° " + (lmax + 1) + " refusé");

        // ------------------------------------------------------------------
        titre("3. Rejeu du même requestId (A5)");
        long soldeAvantRejeu = service.consulter("C001").soldeMillimes();
        ResultatAchatDTO rejeu = service.acheterTicket("C001", premiereRequete);
        verifier(rejeu.equals(premierAchat), "Même réponse renvoyée (même horodatage " + rejeu.horodatage() + ")");
        verifier(service.consulter("C001").soldeMillimes() == soldeAvantRejeu, "Aucun débit supplémentaire");

        // ------------------------------------------------------------------
        titre("4. Alerte solde faible (S = " + Montant.format(seuil) + ")");
        service.creerCarte("C002", "Etudiant 2", seuil + 100);
        int alertesAvant = alertesSoldeFaible.get();
        service.acheterTicket("C002", UUID.randomUUID());
        verifier(alertesSoldeFaible.get() == alertesAvant + 1, "Alerte reçue : solde passé sous le seuil");

        // ------------------------------------------------------------------
        titre("5. Solde insuffisant");
        service.creerCarte("C003", "Etudiant 3", 150);
        verifierException(() -> service.acheterTicket("C003", UUID.randomUUID()),
                SoldeInsuffisantException.class, "Achat avec 0,150 DT refusé");
        verifierException(() -> service.acheterTicket("X999", UUID.randomUUID()),
                CarteInconnueException.class, "Achat sur une carte inconnue refusé");

        // ------------------------------------------------------------------
        titre("6. Passage au tourniquet");
        verifier(service.validerPassage("C002"), "C002 avec un ticket -> OK");
        verifier(!service.validerPassage("C002"), "C002 ticket déjà utilisé -> ERR");
        verifier(!service.validerPassage("C003"), "C003 sans ticket -> ERR");
        verifierException(() -> service.validerPassage("X999"),
                CarteInconnueException.class, "Passage d'une carte inconnue refusé");

        // ------------------------------------------------------------------
        titre("7. Concurrence : 3 clients simultanés x 5 achats (A3)");
        service.creerCarte("C010", "Concurrence", Montant.depuisDinars("10"));
        CountDownLatch depart = new CountDownLatch(1);
        AtomicInteger acceptes = new AtomicInteger();
        AtomicInteger refuses = new AtomicInteger();
        try (ExecutorService executeur = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int client = 1; client <= 3; client++) {
                executeur.submit(() -> {
                    depart.await(); // les 3 clients démarrent exactement en même temps
                    for (int k = 0; k < 5; k++) {
                        try {
                            service.acheterTicket("C010", UUID.randomUUID());
                            acceptes.incrementAndGet();
                        } catch (LimiteAtteinteException e) {
                            refuses.incrementAndGet();
                        }
                    }
                    return null;
                });
            }
            depart.countDown(); // top départ
        } // close() attend la fin de toutes les tâches
        CarteDTO c10 = service.consulter("C010");
        verifier(acceptes.get() == lmax, "Exactement " + lmax + " achats acceptés, "
                + refuses.get() + " refusés sur 15 tentatives");
        verifier(c10.soldeMillimes() == 10000 - lmax * prix,
                "Aucun double débit : solde final " + Montant.format(c10.soldeMillimes()));

        // ------------------------------------------------------------------
        titre("8. Modification de Lmax à chaud");
        service.modifierLmax(lmax + 1);
        ResultatAchatDTO enPlus = service.acheterTicket("C010", UUID.randomUUID());
        verifier(enPlus.ticketsAchetesAujourdhui() == lmax + 1, "Achat supplémentaire accepté avec Lmax = " + (lmax + 1));
        verifierException(() -> service.modifierLmax(0), IllegalArgumentException.class, "Lmax = 0 refusé");

        // ------------------------------------------------------------------
        titre("9. Redémarrage : rechargement depuis le fichier (A4)");
        ServiceCartes redemarre = new ServiceCartes(lmax, seuil, prix, new StockageJson(fichierTest));
        CarteDTO relue = redemarre.consulter("C001");
        verifier(relue.equals(service.consulter("C001")), "C001 retrouvée à l'identique : " + relue.resume());
        verifier(redemarre.nombreCartes() == 4, "4 cartes rechargées");

        // ------------------------------------------------------------------
        titre("Bilan");
        System.out.println("    Ventes du jour : " + service.ventesDuJour()
                + " ticket(s), recette " + Montant.format(service.recetteDuJourMillimes()));
        System.out.printf("%n    %d vérification(s) réussie(s), %d échec(s)%n", reussis, echecs);
        System.out.println("    Fichier généré : " + fichierTest.toAbsolutePath());
        if (echecs > 0) {
            System.exit(1);
        }
    }

    // ---------------------------------------------------------------------

    private static void titre(String texte) {
        System.out.println();
        System.out.println("=== " + texte + " ===");
    }

    private static void verifier(boolean condition, String description) {
        if (condition) {
            reussis++;
            System.out.println("  [OK]    " + description);
        } else {
            echecs++;
            System.out.println("  [ECHEC] " + description);
        }
    }

    private static void verifierException(Action action, Class<? extends Exception> attendue, String description) {
        try {
            action.executer();
            verifier(false, description + " (aucune exception levée)");
        } catch (Exception e) {
            verifier(attendue.isInstance(e),
                    description + " -> " + e.getClass().getSimpleName() + " : " + e.getMessage());
        }
    }
}