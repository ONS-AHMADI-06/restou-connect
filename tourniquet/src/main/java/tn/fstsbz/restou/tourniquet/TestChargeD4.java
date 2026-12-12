package tn.fstsbz.restou.tourniquet;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tn.fstsbz.restou.commun.Config;
import tn.fstsbz.restou.commun.protocole.Trame;

/**
 * DÉFI D4 - Test de charge et de concurrence.
 *
 * Phase 1 : débit du protocole TCP binaire (N tourniquets simultanés x M passages).
 * Phase 2 : 100 achats SIMULTANÉS sur la même carte (navigateur -> portail -> RMI -> serveur).
 *           Règle vérifiée : jamais plus de Lmax tickets, solde jamais négatif, aucun débit perdu ou doublé.
 * Phase 3 : N tourniquets passent la MÊME carte au même instant.
 *           Règle vérifiée : exactement autant de passages autorisés que de tickets disponibles.
 *
 * Lancement : java -cp tourniquet\target\tourniquet.jar tn.fstsbz.restou.tourniquet.TestChargeD4 [carte] [nbTourniquets] [passages] [portWeb]
 * Prérequis : serveur central + portail étudiant (8080) lancés ; la carte existe et a du solde.
 */
public final class TestChargeD4 {

    private static final int ACHATS_SIMULTANES = 100;

    private TestChargeD4() {
    }

    public static void main(String[] args) throws Exception {
        String carte = (args.length >= 1) ? args[0] : "C201";
        int nbTourniquets = (args.length >= 2) ? Integer.parseInt(args[1]) : 50;
        int passagesParTourniquet = (args.length >= 3) ? Integer.parseInt(args[2]) : 200;
        String portail = "http://localhost:" + ((args.length >= 4) ? args[3] : "8080");

        titre("DÉFI D4 - TEST DE CHARGE ET DE CONCURRENCE (carte " + carte + ")");
        Config config = Config.charger();
        AdresseServeur adresse = DecouverteUdp.attendreAnnonce(config.adresseMulticast(), config.portUdp(), 5000);
        System.out.println("Serveur découvert par UDP : " + adresse);

        boolean ok1 = phaseDebitTcp(adresse, nbTourniquets, passagesParTourniquet);
        boolean ok2 = phaseAchatsSimultanes(portail, carte);
        boolean ok3 = phasePassagesSimultanes(adresse, portail, carte, nbTourniquets);

        titre("BILAN DU DÉFI D4");
        System.out.printf("  Phase 1 - débit TCP binaire              : %s%n", verdict(ok1));
        System.out.printf("  Phase 2 - 100 achats simultanés (RMI)    : %s%n", verdict(ok2));
        System.out.printf("  Phase 3 - passages simultanés (TCP)      : %s%n", verdict(ok3));
        System.out.println(ok1 && ok2 && ok3
                ? "\n  >>> D4 RÉUSSI : le serveur tient la charge et aucune règle métier n'est cassée."
                : "\n  >>> D4 : au moins une vérification a échoué (voir détails ci-dessus).");
        System.exit(0);
    }

    // ===================== PHASE 1 : débit du protocole TCP binaire =====================
    private static boolean phaseDebitTcp(AdresseServeur adresse, int nb, int passages) throws Exception {
        titre("PHASE 1 - " + nb + " tourniquets simultanés x " + passages + " passages (TCP binaire)");
        String carteInconnue = "C999";   // aucune modification de données : le serveur répond ERR CARTE_INCONNUE
        ConcurrentLinkedQueue<Long> latences = new ConcurrentLinkedQueue<>();
        AtomicInteger reponsesOk = new AtomicInteger();
        AtomicInteger reponsesErr = new AtomicInteger();
        AtomicInteger connectes = new AtomicInteger();
        CountDownLatch prets = new CountDownLatch(nb);
        CountDownLatch depart = new CountDownLatch(1);

        List<Future<Void>> taches = new ArrayList<>();
        long debut;
        try (ExecutorService executeur = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < nb; i++) {
                String id = "T" + (100 + i);
                taches.add(executeur.submit((Callable<Void>) () -> {
                    ClientTourniquet client = null;
                    try {
                        client = new ClientTourniquet(adresse, id, 5000);   // trame BONJOUR
                        connectes.incrementAndGet();
                    } finally {
                        prets.countDown();
                    }
                    try {
                        depart.await();                                     // tous partent ensemble
                        for (int k = 0; k < passages; k++) {
                            long t0 = System.nanoTime();
                            Trame r = client.passage(carteInconnue);
                            latences.add(System.nanoTime() - t0);
                            if (r.estOk()) {
                                reponsesOk.incrementAndGet();
                            } else {
                                reponsesErr.incrementAndGet();
                            }
                        }
                    } finally {
                        fermer(client);
                    }
                    return null;
                }));
            }
            prets.await();
            debut = System.nanoTime();
            depart.countDown();
        }
        long dureeNs = System.nanoTime() - debut;
        int echecs = compterEchecs(taches);

        int attendu = nb * passages;
        int recues = reponsesOk.get() + reponsesErr.get();
        double secondes = dureeNs / 1e9;
        System.out.printf("  Tourniquets connectés     : %d / %d%n", connectes.get(), nb);
        System.out.printf("  Trames PASSAGE envoyées   : %d%n", attendu);
        System.out.printf("  Réponses reçues           : %d (OK %d, ERR %d)%n", recues, reponsesOk.get(), reponsesErr.get());
        System.out.printf("  Durée                     : %.2f s%n", secondes);
        System.out.printf("  Débit                     : %.0f trames/s%n", recues / secondes);
        afficherLatences(latences);
        System.out.printf("  Connexions en échec       : %d%n", echecs);
        return echecs == 0 && recues == attendu;
    }

    // ===================== PHASE 2 : achats simultanés sur la même carte =====================
    private static boolean phaseAchatsSimultanes(String portail, String carte) throws Exception {
        titre("PHASE 2 - " + ACHATS_SIMULTANES + " achats SIMULTANÉS sur la carte " + carte + " (portail -> RMI)");
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
                .executor(Executors.newVirtualThreadPerTaskExecutor()).build();

        String infos = get(http, portail + "/api/infos");
        long prix = nombre(infos, "prixMillimes");
        long lmax = nombre(infos, "lmax");
        String avant = get(http, portail + "/api/carte?id=" + carte);
        long soldeAvant = nombre(avant, "soldeMillimes");
        long achetesAvant = nombre(avant, "ticketsAchetesAujourdhui");
        System.out.printf("  Avant : solde %s, %d ticket(s) acheté(s) aujourd'hui, Lmax = %d, prix = %s%n",
                dt(soldeAvant), achetesAvant, lmax, dt(prix));

        AtomicInteger reussis = new AtomicInteger();
        Map<String, AtomicInteger> refus = new ConcurrentHashMap<>();
        ConcurrentLinkedQueue<Long> latences = new ConcurrentLinkedQueue<>();
        CountDownLatch depart = new CountDownLatch(1);
        List<Future<Void>> taches = new ArrayList<>();
        long debut;
        try (ExecutorService executeur = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < ACHATS_SIMULTANES; i++) {
                taches.add(executeur.submit((Callable<Void>) () -> {
                    String corps = "{\"carte\":\"" + carte + "\",\"requestId\":\"" + UUID.randomUUID() + "\"}";
                    depart.await();
                    long t0 = System.nanoTime();
                    HttpResponse<String> r = post(http, portail + "/api/achat", corps);
                    latences.add(System.nanoTime() - t0);
                    if (r.statusCode() == 200) {
                        reussis.incrementAndGet();
                    } else {
                        refus.computeIfAbsent(texte(r.body(), "erreur"), k -> new AtomicInteger()).incrementAndGet();
                    }
                    return null;
                }));
            }
            debut = System.nanoTime();
            depart.countDown();
        }
        double secondes = (System.nanoTime() - debut) / 1e9;
        int echecs = compterEchecs(taches);

        String apres = get(http, portail + "/api/carte?id=" + carte);
        long soldeApres = nombre(apres, "soldeMillimes");
        long achetesApres = nombre(apres, "ticketsAchetesAujourdhui");
        long maxAutorise = Math.min(Math.max(0, lmax - achetesAvant), soldeAvant / prix);

        System.out.printf("  Achats acceptés           : %d%n", reussis.get());
        refus.forEach((motif, n) -> System.out.printf("  Refusés (%d)              : %s%n", n.get(), motif));
        System.out.printf("  Durée / débit             : %.2f s / %.0f requêtes/s%n", secondes, ACHATS_SIMULTANES / secondes);
        afficherLatences(latences);
        System.out.printf("  Après : solde %s, %d ticket(s) acheté(s) aujourd'hui%n", dt(soldeApres), achetesApres);

        boolean c1 = reussis.get() == maxAutorise;
        boolean c2 = achetesApres == achetesAvant + reussis.get();
        boolean c3 = soldeApres == soldeAvant - reussis.get() * prix;
        boolean c4 = soldeApres >= 0 && achetesApres <= lmax;
        System.out.println("  Vérifications :");
        System.out.printf("    [%s] achats acceptés = maximum autorisé (%d)%n", coche(c1), maxAutorise);
        System.out.printf("    [%s] tickets du jour = avant + acceptés (aucun achat perdu ni doublé)%n", coche(c2));
        System.out.printf("    [%s] solde débité exactement %d fois%n", coche(c3), reussis.get());
        System.out.printf("    [%s] solde jamais négatif et jamais plus de Lmax tickets%n", coche(c4));
        return echecs == 0 && c1 && c2 && c3 && c4;
    }

    // ===================== PHASE 3 : passages simultanés de la même carte =====================
    private static boolean phasePassagesSimultanes(AdresseServeur adresse, String portail, String carte, int nb) throws Exception {
        titre("PHASE 3 - " + nb + " tourniquets passent la carte " + carte + " AU MÊME INSTANT");
        HttpClient http = HttpClient.newHttpClient();
        long dispoAvant = nombre(get(http, portail + "/api/carte?id=" + carte), "ticketsDisponibles");
        System.out.printf("  Tickets disponibles avant : %d%n", dispoAvant);

        AtomicInteger autorises = new AtomicInteger();
        Map<String, AtomicInteger> refus = new ConcurrentHashMap<>();
        CountDownLatch prets = new CountDownLatch(nb);
        CountDownLatch depart = new CountDownLatch(1);
        List<Future<Void>> taches = new ArrayList<>();
        try (ExecutorService executeur = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < nb; i++) {
                String id = "T" + (300 + i);
                taches.add(executeur.submit((Callable<Void>) () -> {
                    ClientTourniquet client = null;
                    try {
                        client = new ClientTourniquet(adresse, id, 5000);
                    } finally {
                        prets.countDown();
                    }
                    try {
                        depart.await();
                        Trame r = client.passage(carte);
                        if (r.estOk()) {
                            autorises.incrementAndGet();
                        } else {
                            refus.computeIfAbsent(String.valueOf(r.donnees()), k -> new AtomicInteger()).incrementAndGet();
                        }
                    } finally {
                        fermer(client);
                    }
                    return null;
                }));
            }
            prets.await();
            depart.countDown();
        }
        int echecs = compterEchecs(taches);
        long dispoApres = nombre(get(http, portail + "/api/carte?id=" + carte), "ticketsDisponibles");
        long attendu = Math.min(dispoAvant, nb);

        System.out.printf("  Passages autorisés        : %d%n", autorises.get());
        refus.forEach((motif, n) -> System.out.printf("  Passages refusés (%d)      : %s%n", n.get(), motif));
        System.out.printf("  Tickets disponibles après : %d%n", dispoApres);
        boolean c1 = autorises.get() == attendu;
        boolean c2 = dispoApres == dispoAvant - autorises.get();
        System.out.println("  Vérifications :");
        System.out.printf("    [%s] passages autorisés = tickets disponibles (%d) : aucun ticket utilisé deux fois%n", coche(c1), attendu);
        System.out.printf("    [%s] tickets restants cohérents%n", coche(c2));
        return echecs == 0 && c1 && c2;
    }

    // ===================== Outils =====================
    private static void afficherLatences(ConcurrentLinkedQueue<Long> brutes) {
        List<Long> l = new ArrayList<>(brutes);
        if (l.isEmpty()) {
            return;
        }
        Collections.sort(l);
        System.out.printf("  Latence (ms)              : moyenne %.2f | p50 %.2f | p95 %.2f | p99 %.2f | max %.2f%n",
                l.stream().mapToLong(Long::longValue).average().orElse(0) / 1e6,
                centile(l, 50), centile(l, 95), centile(l, 99), l.get(l.size() - 1) / 1e6);
    }

    private static double centile(List<Long> triees, int p) {
        int index = (int) Math.ceil(p / 100.0 * triees.size()) - 1;
        return triees.get(Math.max(0, index)) / 1e6;
    }

    private static int compterEchecs(List<Future<Void>> taches) {
        int echecs = 0;
        for (Future<Void> f : taches) {
            try {
                f.get();
            } catch (Exception e) {
                echecs++;
                if (echecs <= 3) {
                    System.out.println("  ! échec : " + e.getCause());
                }
            }
        }
        return echecs;
    }

    private static void fermer(ClientTourniquet client) {
        if (client == null) {
            return;
        }
        try {
            client.close();
        } catch (IOException ignoree) {
            // déjà fermé
        }
    }

    static String get(HttpClient http, String url) throws IOException, InterruptedException {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) {
            throw new IOException("HTTP " + r.statusCode() + " sur " + url + " : " + r.body());
        }
        return r.body();
    }

    static HttpResponse<String> post(HttpClient http, String url, String json) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** Lit un champ numérique d'une réponse JSON simple. */
    static long nombre(String json, String champ) {
        Matcher m = Pattern.compile("\"" + champ + "\"\\s*:\\s*(-?\\d+)").matcher(json);
        if (!m.find()) {
            throw new IllegalStateException("Champ " + champ + " absent : " + json);
        }
        return Long.parseLong(m.group(1));
    }

    /** Lit un champ texte d'une réponse JSON simple. */
    static String texte(String json, String champ) {
        Matcher m = Pattern.compile("\"" + champ + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        return m.find() ? m.group(1) : json;
    }

    static String dt(long millimes) {
        return String.format("%d,%03d DT", millimes / 1000, Math.abs(millimes % 1000));
    }

    static String coche(boolean ok) {
        return ok ? "OK" : "ÉCHEC";
    }

    private static String verdict(boolean ok) {
        return ok ? "RÉUSSI" : "ÉCHEC";
    }

    static void titre(String t) {
        System.out.println();
        System.out.println("=".repeat(78));
        System.out.println(" " + t);
        System.out.println("=".repeat(78));
    }
}
