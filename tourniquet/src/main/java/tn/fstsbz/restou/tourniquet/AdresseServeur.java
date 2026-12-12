package tn.fstsbz.restou.tourniquet;

/** Adresse du serveur TCP, découverte par UDP ou passée en argument. */
public record AdresseServeur(String hote, int port) {

    /** "127.0.0.1:20020" -> AdresseServeur */
    public static AdresseServeur depuisTexte(String texte) {
        int separateur = texte.lastIndexOf(':');
        if (separateur <= 0) {
            throw new IllegalArgumentException("Format attendu hote:port, reçu : " + texte);
        }
        return new AdresseServeur(texte.substring(0, separateur),
                Integer.parseInt(texte.substring(separateur + 1)));
    }

    @Override
    public String toString() {
        return hote + ":" + port;
    }
}