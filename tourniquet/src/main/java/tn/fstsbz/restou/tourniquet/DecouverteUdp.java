package tn.fstsbz.restou.tourniquet;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import tn.fstsbz.restou.commun.Journal;

/**
 * Découverte du serveur (variante V2) : on écoute l'annonce "RESTOU;<adresse>;<portTCP>".
 * MulticastSocket active SO_REUSEADDR : plusieurs tourniquets peuvent écouter
 * le même port UDP sur le même PC (impossible avec un simple DatagramSocket).
 */
public final class DecouverteUdp {

    private static final String TAG = "UDP";

    private DecouverteUdp() {
    }

    /**
     * Attend une annonce valide pendant au plus delaiMs.
     * @throws java.net.SocketTimeoutException si rien n'arrive : JAMAIS de blocage infini (A2)
     */
    public static AdresseServeur attendreAnnonce(String adresseGroupe, int port, int delaiMs) throws IOException {
        InetAddress groupe = InetAddress.getByName(adresseGroupe);
        try (MulticastSocket socket = new MulticastSocket(port)) {
            int interfaces = rejoindreGroupe(socket, groupe);
            socket.setSoTimeout(delaiMs);
            Journal.info(TAG, "Écoute des annonces sur " + adresseGroupe + ":" + port
                    + " (" + interfaces + " interface(s) réseau)");

            byte[] tampon = new byte[512];
            while (true) {
                DatagramPacket paquet = new DatagramPacket(tampon, tampon.length);
                socket.receive(paquet);   // SocketTimeoutException après delaiMs sans datagramme
                String message = new String(paquet.getData(), paquet.getOffset(), paquet.getLength(),
                        StandardCharsets.UTF_8);
                AdresseServeur adresse = analyser(message);
                if (adresse != null) {
                    Journal.info(TAG, "Annonce reçue de " + paquet.getAddress().getHostAddress() + " : " + message);
                    return adresse;
                }
                Journal.alerte(TAG, "Datagramme ignoré (format inconnu) : " + message);
            }
        }
    }

    /**
     * Sous Windows, un PC a souvent plusieurs cartes réseau (Wi-Fi, Ethernet, VirtualBox...).
     * On rejoint le groupe sur TOUTES les interfaces actives pour ne rater aucune annonce.
     */
    private static int rejoindreGroupe(MulticastSocket socket, InetAddress groupe) throws IOException {
        InetSocketAddress adresseGroupe = new InetSocketAddress(groupe, 0);
        int rejointes = 0;
        for (NetworkInterface carte : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            try {
                if (carte.isUp() && carte.supportsMulticast()) {
                    socket.joinGroup(adresseGroupe, carte);
                    rejointes++;
                }
            } catch (IOException ignoree) {
                // interface sans IPv4 ou refusée : on passe à la suivante
            }
        }
        if (rejointes == 0) {
            socket.joinGroup(adresseGroupe, null);   // interface par défaut
            rejointes = 1;
        }
        return rejointes;
    }

    /** "RESTOU;127.0.0.1;20020" -> AdresseServeur, ou null si le format est incorrect. */
    static AdresseServeur analyser(String message) {
        String[] parties = message.trim().split(";");
        if (parties.length != 3 || !"RESTOU".equals(parties[0]) || parties[1].isBlank()) {
            return null;
        }
        try {
            int port = Integer.parseInt(parties[2]);
            return (port >= 1 && port <= 65535) ? new AdresseServeur(parties[1], port) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}