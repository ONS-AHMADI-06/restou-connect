package tn.fstsbz.restou.commun.exception;

public class CarteInconnueException extends RestoException {

    private static final long serialVersionUID = 1L;

    private final String idCarte;

    public CarteInconnueException(String idCarte) {
        super("Carte inconnue : " + idCarte);
        this.idCarte = idCarte;
    }

    public String getIdCarte() {
        return idCarte;
    }
}