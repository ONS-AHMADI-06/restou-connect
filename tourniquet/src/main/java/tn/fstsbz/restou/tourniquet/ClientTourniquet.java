package tn.fstsbz.restou.tourniquet;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import tn.fstsbz.restou.commun.protocole.CodecTrame;
import tn.fstsbz.restou.commun.protocole.Trame;
import tn.fstsbz.restou.commun.protocole.TypeTrame;

/**
 * Connexion TCP d'un tourniquet au serveur.
 * Délai sur la connexion ET sur chaque réponse : si le serveur s'arrête,
 * le tourniquet obtient une erreur explicite au lieu de rester bloqué.
 */
public class ClientTourniquet implements AutoCloseable {

    private final Socket socket;
    private final DataInputStream entree;
    private final DataOutputStream sortie;
    private final String messageAccueil;

    public ClientTourniquet(AdresseServeur adresse, String idTourniquet, int delaiMs) throws IOException {
        socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(adresse.hote(), adresse.port()), delaiMs);
            socket.setSoTimeout(delaiMs);   // délai sur chaque lecture de réponse
            entree = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            sortie = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

            // Première trame : le tourniquet signale sa présence
            Trame reponse = echanger(Trame.de(TypeTrame.BONJOUR, idTourniquet));
            if (!reponse.estOk()) {
                throw new IOException("Présentation refusée par le serveur : " + reponse.donnees());
            }
            messageAccueil = reponse.donnees();
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    public String messageAccueil() {
        return messageAccueil;
    }

    public Trame passage(String idCarte) throws IOException {
        return echanger(Trame.de(TypeTrame.PASSAGE, idCarte));
    }

    /** Test A1 : commande invalide (type 0x7F inconnu). Le serveur répond ERR et garde la connexion. */
    public Trame envoyerTypeInconnu() throws IOException {
        return echanger(new Trame((byte) 0x7F, "TEST"));
    }

    /** Test A1 : longueur absurde. Le serveur répond ERR puis ferme la connexion. */
    public Trame envoyerLongueurInvalide() throws IOException {
        sortie.writeInt(1_000_000);
        sortie.writeByte(TypeTrame.PASSAGE.code());
        sortie.flush();
        return CodecTrame.lire(entree);
    }

    private Trame echanger(Trame requete) throws IOException {
        CodecTrame.ecrire(sortie, requete);
        return CodecTrame.lire(entree);
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}