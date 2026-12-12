package tn.fstsbz.restou.commun;

import java.io.PrintStream;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/**
 * Journaux horodatés (exigence A8).
 * Exemple : [10:42:03.512] [INFO ] [TCP] T1 PASSAGE C001 -> OK
 */
public final class Journal {

    private static final DateTimeFormatter FORMAT_HEURE = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    private Journal() {
        // Classe utilitaire : pas d'instance
    }

    public static void info(String tag, String message) {
        ecrire(System.out, "INFO", tag, message);
    }

    public static void alerte(String tag, String message) {
        ecrire(System.out, "ALERT", tag, message);
    }

    public static void erreur(String tag, String message) {
        ecrire(System.err, "ERR", tag, message);
    }

    /**
     * synchronized : plusieurs threads écrivent en même temps (un par tourniquet,
     * threads RMI, threads gRPC). Sans verrou, deux lignes pourraient se mélanger.
     */
    private static synchronized void ecrire(PrintStream flux, String niveau, String tag, String message) {
        flux.printf("[%s] [%-5s] [%s] %s%n", LocalTime.now().format(FORMAT_HEURE), niveau, tag, message);
    }
}