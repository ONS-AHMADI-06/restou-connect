package tn.fstsbz.restou.commun.exception;

public class CarteDejaExistanteException extends RestoException {

    private static final long serialVersionUID = 1L;

    private final String idCarte;

    public CarteDejaExistanteException(String idCarte) {
        super("Une carte existe déjà avec l'identifiant : " + idCarte);
        this.idCarte = idCarte;
    }

    public String getIdCarte() {
        return idCarte;
    }
}