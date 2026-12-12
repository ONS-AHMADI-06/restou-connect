package tn.fstsbz.restou.tourniquet;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;

/**
 * DÉFI D2 - Tolérance aux pannes : réessais avec attente exponentielle + idempotence (requestId).
 *
 * Partie A : la réponse d'un achat est "perdue" -> le client renvoie la MÊME requête 25 fois
 *            (20 en parallèle + 5 à la suite). Le serveur ne débite qu'UNE seule fois.
 * Partie B : le service tombe en panne pendant l'achat. Le client réessaie avec une attente
 *            exponentielle (250 ms, 500 ms, 1 s, 2 s, 4 s, 8 s max + aléa) et le MÊME requestId.
 *            Quand le service revient, l'achat aboutit UNE seule fois.
 *
 * Lancement : java -cp tourniquet\target\tourniquet.jar tn.fstsbz.restou.tourniquet.TestRepriseD2 [carte] [portWeb] [secondesAvantPanne]
 * Prérequis : serveur central + portail étudiant (8080) lancés ; la carte existe, a du solde et n'a pas atteint Lmax.
 */
public final class TestRepriseD2 {

    private static final long ATTENTE_INITIALE_MS = 250;
    private static final long ATTENTE_MAX_MS = 8000;
    private static final long ABANDON_APRES_MS = 120_000;

    private TestRepriseD2() {
    }

    public static void main(String[] args) throws Exception {
        String carte = (args.length >= 1) ? args[0] : "C202";
        String portail = "http://localhost:" + ((args.length >= 2) ? args[1] : "8080");
        int secondesAvantPanne = (args.length >= 3) ? Integer.parseInt(args[2]) : 15;
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                .executor(Executors.newVirtualThreadPerTaskExecutor()).build();

        TestChargeD4.titre("DÉFI D2 - REPRISE SUR PANNE ET IDEMPOTENCE (carte " + carte + ")");
        long prix = TestChargeD4.nombre(TestChargeD4.get(http, portail + "/api/infos"), "prixMillimes");

        boolean okA = partieRejeu(http, portail, carte, prix);
        boolean okB = partiePanne(http, portail, carte, prix, secondesAvantPanne);

        TestChargeD4.titre("BILAN DU DÉFI D2");
        System.out.printf("  Partie A - réponse perdue, requête renvoyée 25 fois : %s%n", okA ? "RÉUSSI" : "ÉCHEC");
        System.out.printf("  Partie B - panne + réessais exponentiels            : %s%n", okB ? "RÉUSSI" : "ÉCHEC");
        System.out.println(okA && okB
                ? "\n  >>> D2 RÉUSSI : malgré les pannes et les renvois, chaque achat est débité exactement une fois."
                : "\n  >>> D2 : au moins une vérification a échoué (voir détails ci-dessus).");
        System.exit(0);
    }

    // ===================== PARTIE A : rejeu de la même requête =====================
    private static boolean partieRejeu(HttpClient http, String portail, String carte, long prix) throws Exception {
        TestChargeD4.titre("PARTIE A - la réponse est perdue : la MÊME requête est renvoyée 25 fois");
        long soldeAvant = solde(http, portail, carte);
        String requestId = UUID.randomUUID().toString();
        String corps = corps(carte, requestId);
        System.out.println("  requestId utilisé : " + requestId);
        System.out.println("  Solde avant       : " + TestChargeD4.dt(soldeAvant));

        Set<String> reponses = ConcurrentHashMap.newKeySet();   // réponses distinctes reçues
        CountDownLatch depart = new CountDownLatch(1);
        List<Future<Integer>> taches = new ArrayList<>();
        try (ExecutorService executeur = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) {
                taches.add(executeur.submit((Callable<Integer>) () -> {
                    depart.await();
                    HttpResponse<String> r = TestChargeD4.post(http, portail + "/api/achat", corps);
                    reponses.add(r.statusCode() + " " + resume(r.body()));
                    return r.statusCode();
                }));
            }
            depart.countDown();
        }
        int succes = 0;
        for (Future<Integer> f : taches) {
            if (f.get() == 200) {
                succes++;
            }
        }
        for (int i = 0; i < 5; i++) {
            HttpResponse<String> r = TestChargeD4.post(http, portail + "/api/achat", corps);
            reponses.add(r.statusCode() + " " + resume(r.body()));
            if (r.statusCode() == 200) {
                succes++;
            }
        }
        long soldeApres = solde(http, portail, carte);
        long debite = soldeAvant - soldeApres;

        System.out.println("  Envois            : 25 (20 simultanés + 5 à la suite)");
        System.out.println("  Réponses 200      : " + succes);
        System.out.println("  Réponses distinctes reçues : " + reponses.size());
        reponses.forEach(r -> System.out.println("     -> " + r));
        System.out.println("  Solde après       : " + TestChargeD4.dt(soldeApres) + " (débité de " + TestChargeD4.dt(debite) + ")");

        boolean c1 = reponses.size() == 1;
        boolean c2 = (succes > 0) ? debite == prix : debite == 0;
        System.out.println("  Vérifications :");
        System.out.printf("    [%s] les 25 envois reçoivent exactement la même réponse (rejouée depuis le cache)%n", TestChargeD4.coche(c1));
        System.out.printf("    [%s] la carte est débitée une seule fois (%s)%n", TestChargeD4.coche(c2),
                succes > 0 ? TestChargeD4.dt(prix) : "achat refusé : 0 DT");
        return c1 && c2;
    }

    // ===================== PARTIE B : panne + réessais exponentiels =====================
    private static boolean partiePanne(HttpClient http, String portail, String carte, long prix, int secondes) throws Exception {
        TestChargeD4.titre("PARTIE B - panne pendant l'achat : réessais avec attente exponentielle");
        long soldeAvant = solde(http, portail, carte);
        String requestId = UUID.randomUUID().toString();
        System.out.println("  requestId utilisé : " + requestId + " (le même à chaque tentative)");
        System.out.println("  Solde avant       : " + TestChargeD4.dt(soldeAvant));

        if (secondes > 0) {
            System.out.println();
            System.out.println("  >>> SIMULEZ LA PANNE : allez dans le terminal du PORTAIL ÉTUDIANT et faites Ctrl+C.");
            System.out.println("  >>> Puis relancez-le (flèche Haut + Entrée) quand vous voyez les tentatives échouer.");
            for (int s = secondes; s > 0; s--) {
                System.out.print("\r  L'achat part dans " + s + " s...  ");
                Thread.sleep(1000);
            }
            System.out.println();
        }

        HttpResponse<String> r = acheterAvecReprise(http, portail + "/api/achat", corps(carte, requestId));
        if (r == null) {
            System.out.println("  Abandon après " + ABANDON_APRES_MS / 1000 + " s : le service n'est pas revenu.");
            return false;
        }
        System.out.println("  Réponse finale    : " + r.statusCode() + " " + resume(r.body()));

        // Contre-vérification : on renvoie encore la même requête, elle ne doit rien débiter de plus
        HttpResponse<String> rejeu = TestChargeD4.post(http, portail + "/api/achat", corps(carte, requestId));
        long soldeApres = solde(http, portail, carte);
        long debite = soldeAvant - soldeApres;
        System.out.println("  Rejeu de contrôle : " + rejeu.statusCode() + " " + resume(rejeu.body()));
        System.out.println("  Solde après       : " + TestChargeD4.dt(soldeApres) + " (débité de " + TestChargeD4.dt(debite) + ")");

        boolean c1 = r.statusCode() < 500;
        boolean c2 = resume(r.body()).equals(resume(rejeu.body()));
        boolean c3 = (r.statusCode() == 200) ? debite == prix : debite == 0;
        System.out.println("  Vérifications :");
        System.out.printf("    [%s] le service répond malgré la panne (réessais automatiques)%n", TestChargeD4.coche(c1));
        System.out.printf("    [%s] le rejeu donne la même réponse (idempotence)%n", TestChargeD4.coche(c2));
        System.out.printf("    [%s] débité une seule fois malgré toutes les tentatives%n", TestChargeD4.coche(c3));
        return c1 && c2 && c3;
    }

    /**
     * Réessaie tant que le service est indisponible (connexion refusée, délai dépassé ou HTTP 5xx).
     * Une erreur métier (4xx : solde insuffisant, limite atteinte...) n'est PAS réessayée : elle est définitive.
     */
    static HttpResponse<String> acheterAvecReprise(HttpClient http, String url, String corps) throws InterruptedException {
        long debut = System.currentTimeMillis();
        long attente = ATTENTE_INITIALE_MS;
        for (int tentative = 1; ; tentative++) {
            String probleme;
            try {
                HttpResponse<String> r = TestChargeD4.post(http, url, corps);
                if (r.statusCode() < 500) {
                    System.out.printf("  Tentative %2d : le service répond (HTTP %d)%n", tentative, r.statusCode());
                    return r;
                }
                probleme = "HTTP " + r.statusCode() + " " + resume(r.body());
            } catch (IOException e) {
                probleme = e.getClass().getSimpleName() + " (service injoignable)";
            }
            if (System.currentTimeMillis() - debut > ABANDON_APRES_MS) {
                return null;
            }
            long alea = ThreadLocalRandom.current().nextLong(attente / 4 + 1);   // évite que tous les clients réessaient ensemble
            System.out.printf("  Tentative %2d : échec - %s -> nouvel essai dans %d ms%n", tentative, probleme, attente + alea);
            Thread.sleep(attente + alea);
            attente = Math.min(attente * 2, ATTENTE_MAX_MS);
        }
    }

    // ===================== Outils =====================
    private static long solde(HttpClient http, String portail, String carte) throws Exception {
        return TestChargeD4.nombre(TestChargeD4.get(http, portail + "/api/carte?id=" + carte), "soldeMillimes");
    }

    private static String corps(String carte, String requestId) {
        return "{\"carte\":\"" + carte + "\",\"requestId\":\"" + requestId + "\"}";
    }

    /** Résumé stable d'une réponse : horodatage + solde pour un succès, message pour une erreur. */
    private static String resume(String json) {
        if (json.contains("\"horodatage\"")) {
            return "ticket " + TestChargeD4.nombre(json, "ticketsAchetesAujourdhui")
                    + ", solde " + TestChargeD4.dt(TestChargeD4.nombre(json, "nouveauSoldeMillimes"))
                    + ", horodatage " + horodatage(json);
        }
        return TestChargeD4.texte(json, "erreur");
    }

    private static String horodatage(String json) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"horodatage\"\\s*:\\s*\"?([^\",}]+)").matcher(json);
        return m.find() ? m.group(1) : "?";
    }
}
