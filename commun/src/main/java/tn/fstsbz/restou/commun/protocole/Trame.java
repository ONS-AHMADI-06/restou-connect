package tn.fstsbz.restou.commun.protocole;

/**
 * Une trame décodée : un code de type (1 octet) et des données texte.
 * On garde le code BRUT (byte) pour pouvoir répondre "TYPE_INVALIDE"
 * à un code inconnu sans couper la connexion.
 */
public record Trame(byte code, String donnees) {

    public Trame {
        donnees = (donnees == null) ? "" : donnees;
    }

    public static Trame de(TypeTrame type, String donnees) {
        return new Trame(type.code(), donnees);
    }

    public static Trame ok(String message) {
        return de(TypeTrame.OK, message);
    }

    public static Trame err(String motif) {
        return de(TypeTrame.ERR, motif);
    }

    /** @return le type, ou null si le code est inconnu. */
    public TypeTrame type() {
        return TypeTrame.depuisCode(code);
    }

    public boolean estOk() {
        return type() == TypeTrame.OK;
    }

    @Override
    public String toString() {
        TypeTrame type = type();
        String nom = (type != null) ? type.name() : String.format("0x%02X", code);
        return donnees.isEmpty() ? nom : nom + " " + donnees;
    }
}