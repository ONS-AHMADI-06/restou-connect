package tn.fstsbz.restou.commun.protocole;

import java.io.IOException;

/**
 * Trame reçue mais non conforme au protocole.
 * "fatale" = le flux est désynchronisé (on ne sait plus où commence la trame suivante) :
 * la seule réaction sûre est de fermer la connexion.
 */
public class TrameInvalideException extends IOException {

    private static final long serialVersionUID = 1L;

    private final String motif;
    private final boolean fatale;

    public TrameInvalideException(String motif, String message, boolean fatale) {
        super(message);
        this.motif = motif;
        this.fatale = fatale;
    }

    public String getMotif() {
        return motif;
    }

    public boolean isFatale() {
        return fatale;
    }
}