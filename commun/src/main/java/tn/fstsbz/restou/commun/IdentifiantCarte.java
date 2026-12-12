package tn.fstsbz.restou.commun;

import java.util.regex.Pattern;

/**
 * Format UNIQUE des identifiants de carte, partagé par le serveur et tous les clients.
 * Format STRICT : la lettre C MAJUSCULE suivie de 3 chiffres, de C001 à C999.
 * "c001" (c minuscule) est refusé.
 * Pour changer de format, il suffit de modifier MOTIF et FORMAT ici.
 */
public final class IdentifiantCarte {

    public static final String FORMAT = "C majuscule suivi de 3 chiffres, de C001 à C999 (ex. C001)";

    /**
     * C          : la lettre C MAJUSCULE uniquement (les regex Java sont sensibles à la casse)
     * (?!000)    : interdit C000 (aucune carte n'a le numéro 0)
     * \d{3}      : exactement 3 chiffres
     * matches() exige que TOUTE la chaîne corresponde (pas seulement une partie).
     */
    private static final Pattern MOTIF = Pattern.compile("C(?!000)\\d{3}");

    private IdentifiantCarte() {
    }

    /** Vérifie le format exact (seuls les espaces autour de la saisie sont ignorés). */
    public static boolean estValide(String saisie) {
        return saisie != null && MOTIF.matcher(saisie.trim()).matches();
    }

    /**
     * Renvoie l'identifiant sans espaces autour ("  C001 " -> "C001").
     * @throws IllegalArgumentException si le format est incorrect (ex. "c001", "20", "C1")
     */
    public static String normaliser(String saisie) {
        if (!estValide(saisie)) {
            String affichee = (saisie == null) ? "" : saisie.trim();
            throw new IllegalArgumentException("Identifiant de carte invalide : \"" + affichee
                    + "\". Format attendu : " + FORMAT);
        }
        return saisie.trim();
    }
}