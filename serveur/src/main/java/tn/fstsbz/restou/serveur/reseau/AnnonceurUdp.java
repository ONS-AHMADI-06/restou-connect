package tn.fstsbz.restou.serveur.reseau;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import tn.fstsbz.restou.commun.Config;
import tn.fstsbz.restou.commun.Journal;

/**
 * Annonce UDP périodique (variante V2) : "RESTOU;<adresse>;<portTCP>"
 * envoyée à un groupe MULTICAST, pour que plusieurs tourniquets
 * (même sur un seul PC) puissent tous l'écouter.
 */
public class AnnonceurUdp implements AutoCloseable {

    private static final String TAG = "UDP";

    private final String adresseMulticast;
    private final int portUdp;
    private final int portTcp;
    private final int intervalleMs;
    private final String adresseAnnoncee;
    private final ScheduledExecutorService planificateur = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("udp-annonce").daemon(true).factory());

    private DatagramSocket socket;

    public AnnonceurUdp(Config config) {
        this.adresseMulticast = config.adresseMulticast();
        this.portUdp = config.portUdp();
        this.portTcp = config.portTcp();
        this.intervalleMs = config.intervalleAnnonceMs();
        this.adresseAnnoncee = config.adresseAnnoncee();
    }

    public void demarrer() throws IOException {
        String adresse = (adresseAnnoncee != null)
                ? adresseAnnoncee
                : InetAddress.getLocalHost().getHostAddress();
        String texte = "RESTOU;" + adresse + ";" + portTcp;
        byte[] message = texte.getBytes(StandardCharsets.UTF_8);

        InetAddress groupe = InetAddress.getByName(adresseMulticast);
        if (!groupe.isMulticastAddress()) {
            throw new IllegalStateException(adresseMulticast + " n'est pas une adresse multicast (224.0.0.0 à 239.255.255.255)");
        }
        socket = new DatagramSocket();   // port local choisi par le système
        DatagramPacket paquet = new DatagramPacket(message, message.length, groupe, portUdp);

        planificateur.scheduleAtFixedRate(() -> envoyer(paquet), 0, intervalleMs, TimeUnit.MILLISECONDS);
        Journal.info(TAG, "Annonce \"" + texte + "\" vers " + adresseMulticast + ":" + portUdp
                + " toutes les " + intervalleMs + " ms");
    }

    /**
     * IMPORTANT : si une tâche planifiée lève une exception, scheduleAtFixedRate
     * annule TOUTES les exécutions suivantes. On attrape donc tout ici.
     */
    private void envoyer(DatagramPacket paquet) {
        try {
            socket.send(paquet);
        } catch (Exception e) {
            Journal.erreur(TAG, "Annonce non envoyée : " + e.getMessage());
        }
    }

    @Override
    public void close() {
        planificateur.shutdownNow();
        if (socket != null) {
            socket.close();
        }
        Journal.info(TAG, "Annonces UDP arrêtées");
    }
}