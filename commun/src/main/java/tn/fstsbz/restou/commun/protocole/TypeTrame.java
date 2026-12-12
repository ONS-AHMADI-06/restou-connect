package tn.fstsbz.restou.commun.protocole;

/**
 * Les types de trame du protocole TCP binaire (variante V2).
 * Chaque type est codé sur UN octet dans la trame.
 */
public enum TypeTrame {

    BONJOUR((byte) 0x01),   // tourniquet -> serveur : "je suis T1" (signale sa présence)
    PASSAGE((byte) 0x02),   // tourniquet -> serveur : identifiant de la carte présentée
    OK((byte) 0x10),        // serveur -> tourniquet : passage autorisé / accueil
    ERR((byte) 0x11);       // serveur -> tourniquet : refus + motif

    private final byte code;

    TypeTrame(byte code) {
        this.code = code;
    }

    public byte code() {
        return code;
    }

    /** @return le type correspondant, ou null si le code est inconnu. */
    public static TypeTrame depuisCode(byte code) {
        for (TypeTrame type : values()) {
            if (type.code == code) {
                return type;
            }
        }
        return null;
    }
}