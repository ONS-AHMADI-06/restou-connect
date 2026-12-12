package tn.fstsbz.restou.commun;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Tous les montants sont stockés en MILLIMES (entiers long) :
 * 0,200 DT = 200 millimes. Un double ferait des erreurs d'arrondi
 * (0.1 + 0.2 = 0.30000000000000004), inacceptable pour de l'argent.
 */
public final class Montant {

    public static final long MILLIMES_PAR_DINAR = 1000L;

    private Montant() {
    }

    /** 3400 -> "3,400 DT" ; -150 -> "-0,150 DT" */
    public static String format(long millimes) {
        String signe = millimes < 0 ? "-" : "";
        long valeurAbsolue = Math.abs(millimes);
        return String.format("%s%d,%03d DT", signe,
                valeurAbsolue / MILLIMES_PAR_DINAR, valeurAbsolue % MILLIMES_PAR_DINAR);
    }

    /**
     * Convertit une saisie en dinars ("5", "2,5", "0.200") en millimes.
     * Refuse plus de 3 décimales (un millime est la plus petite unité).
     */
    public static long depuisDinars(String texte) {
        if (texte == null || texte.isBlank()) {
            throw new IllegalArgumentException("Montant vide");
        }
        try {
            BigDecimal dinars = new BigDecimal(texte.trim().replace(',', '.'));
            return dinars.movePointRight(3).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Montant invalide : \"" + texte + "\"");
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Au plus 3 décimales (millimes) : \"" + texte + "\"");
        }
    }
}