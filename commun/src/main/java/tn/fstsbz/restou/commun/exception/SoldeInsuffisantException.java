package tn.fstsbz.restou.commun.exception;

import tn.fstsbz.restou.commun.Montant;

public class SoldeInsuffisantException extends RestoException {

    private static final long serialVersionUID = 1L;

    private final long soldeMillimes;
    private final long prixMillimes;

    public SoldeInsuffisantException(long soldeMillimes, long prixMillimes) {
        super("Solde insuffisant : " + Montant.format(soldeMillimes)
                + " disponible, " + Montant.format(prixMillimes) + " requis. Rechargez votre carte.");
        this.soldeMillimes = soldeMillimes;
        this.prixMillimes = prixMillimes;
    }

    public long getSoldeMillimes() {
        return soldeMillimes;
    }

    public long getPrixMillimes() {
        return prixMillimes;
    }
}