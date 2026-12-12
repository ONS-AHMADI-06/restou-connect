package tn.fstsbz.restou.commun.protocole;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Encodage / décodage des trames binaires : [int longueur][byte type][données UTF-8].
 * Utilisé à l'identique par le serveur et par le tourniquet.
 * Aucun ObjectInputStream : le format est explicite et documenté (exigence A4).
 */
public final class CodecTrame {

    /** Taille maximale des données : protège la mémoire du serveur contre une longueur absurde. */
    public static final int TAILLE_MAX_DONNEES = 1024;

    private CodecTrame() {
    }

    public static void ecrire(DataOutputStream sortie, Trame trame) throws IOException {
        byte[] donnees = trame.donnees().getBytes(StandardCharsets.UTF_8);
        if (donnees.length > TAILLE_MAX_DONNEES) {
            throw new IllegalArgumentException("Données trop longues : " + donnees.length + " octets");
        }
        sortie.writeInt(donnees.length);   // 4 octets, big-endian
        sortie.writeByte(trame.code());    // 1 octet
        sortie.write(donnees);             // N octets
        sortie.flush();                    // envoi immédiat (flux bufferisé)
    }

    /**
     * Lit UNE trame complète.
     * @throws java.io.EOFException si le flux se termine (connexion fermée par l'autre côté)
     * @throws TrameInvalideException si la trame ne respecte pas le protocole
     */
    public static Trame lire(DataInputStream entree) throws IOException {
        int longueur = entree.readInt();
        if (longueur < 0 || longueur > TAILLE_MAX_DONNEES) {
            // On ne peut pas "sauter" une longueur absurde : le flux est désynchronisé
            throw new TrameInvalideException("LONGUEUR_INVALIDE",
                    "Longueur annoncée invalide : " + longueur, true);
        }
        byte code = entree.readByte();
        byte[] donnees = new byte[longueur];
        entree.readFully(donnees);         // lit EXACTEMENT longueur octets (read() pourrait en lire moins)
        return new Trame(code, decoderUtf8(donnees));
    }

    /** Décodage strict : des octets non UTF-8 sont refusés au lieu d'être remplacés par '?'. */
    private static String decoderUtf8(byte[] octets) throws TrameInvalideException {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(octets))
                    .toString();
        } catch (CharacterCodingException e) {
            // Toute la trame a été lue : le flux reste synchronisé, l'erreur n'est pas fatale
            throw new TrameInvalideException("UTF8_INVALIDE", "Données non UTF-8", false);
        }
    }
}