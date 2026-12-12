package tn.fstsbz.restou.commun.exception;

public class LimiteAtteinteException extends RestoException {

    private static final long serialVersionUID = 1L;

    private final int lmax;

    public LimiteAtteinteException(int lmax) {
        super("Limite atteinte : " + lmax + " ticket(s) maximum par jour. Revenez demain.");
        this.lmax = lmax;
    }

    public int getLmax() {
        return lmax;
    }
}