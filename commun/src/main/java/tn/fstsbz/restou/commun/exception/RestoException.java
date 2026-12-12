package tn.fstsbz.restou.commun.exception;

/**
 * Classe mère des exceptions MÉTIER (règles du restaurant).
 * Elle étend Exception (exception vérifiée) et NON RemoteException :
 * une erreur métier n'est pas une panne réseau, le client doit les distinguer.
 * Exception est Serializable : elle peut traverser le réseau en RMI.
 */
public abstract class RestoException extends Exception {

    private static final long serialVersionUID = 1L;

    protected RestoException(String message) {
        super(message);
    }
}