package tn.fstsbz.restou.commun;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Lit config.properties et fournit tous les paramètres du projet.
 * Les ports, Lmax et S sont calculés à partir du numéro de binôme n,
 * sauf si une valeur est forcée dans le fichier.
 */
public final class Config {

    private static final String FICHIER_PAR_DEFAUT = "config.properties";

    private final Properties proprietes = new Properties();
    private final Path fichier;

    private Config(Path fichier) {
        this.fichier = fichier;
        if (!Files.exists(fichier)) {
            throw new IllegalStateException("Fichier de configuration introuvable : "
                    + fichier.toAbsolutePath() + " (lancez le programme depuis le dossier restou-connect)");
        }
        // Lecture en UTF-8 pour accepter les accents dans les commentaires
        try (Reader lecteur = Files.newBufferedReader(fichier, StandardCharsets.UTF_8)) {
            proprietes.load(lecteur);
        } catch (IOException e) {
            throw new IllegalStateException("Lecture impossible de " + fichier + " : " + e.getMessage(), e);
        }
    }

    /** Charge config.properties, ou le fichier indiqué par -Drestou.config=... */
    public static Config charger() {
        String chemin = System.getProperty("restou.config", FICHIER_PAR_DEFAUT);
        return new Config(Path.of(chemin));
    }

    // ---------- Paramètres du binôme (section 1 du sujet) ----------

    public int groupe() {
        return lireEntier("groupe.n", null);
    }

    public int lmax() {
        return lireEntier("lmax", 1 + (groupe() % 3));
    }

    public long seuilAlerteMillimes() {
        return lireLong("seuil.alerte.millimes", (1 + (groupe() % 4)) * Montant.MILLIMES_PAR_DINAR);
    }

    public int portTcp() {
        return lireEntier("port.tcp", 20000 + 10 * groupe());
    }

    public int portUdp() {
        return lireEntier("port.udp", portTcp() + 1);
    }

    public int portRmi() {
        return lireEntier("port.rmi", portTcp() + 2);
    }

    public int portGrpc() {
        return lireEntier("port.grpc", portTcp() + 3);
    }

    // ---------- Autres paramètres ----------

    public long prixTicketMillimes() {
        return lireLong("prix.ticket.millimes", 200L);
    }

    public String fichierCartes() {
        return proprietes.getProperty("fichier.cartes", "donnees/cartes.json").trim();
    }

    public int delaiAppelSecondes() {
        return lireEntier("delai.appel.secondes", 3);
    }

    public String adresseMulticast() {
        return proprietes.getProperty("udp.multicast.adresse", "230.0.0.1").trim();
    }

    public int intervalleAnnonceMs() {
        return lireEntier("udp.annonce.intervalle.ms", 2000);
    }

    /** Adresse annoncée par UDP, ou null pour une détection automatique. */
    public String adresseAnnoncee() {
        String valeur = proprietes.getProperty("udp.adresse.annoncee");
        return (valeur == null || valeur.isBlank()) ? null : valeur.trim();
    }

    /** Résumé affiché au démarrage : l'enseignant vérifie les paramètres d'un coup d'œil. */
    public String resume() {
        return String.format("G%02d | Lmax=%d | S=%s | TCP=%d UDP=%d RMI=%d gRPC=%d | ticket=%s",
                groupe(), lmax(), Montant.format(seuilAlerteMillimes()),
                portTcp(), portUdp(), portRmi(), portGrpc(),
                Montant.format(prixTicketMillimes()));
    }

    // ---------- Lecture sécurisée ----------

    private int lireEntier(String cle, Integer valeurParDefaut) {
        String valeur = proprietes.getProperty(cle);
        if (valeur == null || valeur.isBlank()) {
            if (valeurParDefaut == null) {
                throw new IllegalStateException("Paramètre obligatoire manquant : " + cle + " dans " + fichier);
            }
            return valeurParDefaut;
        }
        try {
            return Integer.parseInt(valeur.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Valeur invalide pour " + cle + " : \"" + valeur + "\"", e);
        }
    }

    private long lireLong(String cle, long valeurParDefaut) {
        String valeur = proprietes.getProperty(cle);
        if (valeur == null || valeur.isBlank()) {
            return valeurParDefaut;
        }
        try {
            return Long.parseLong(valeur.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Valeur invalide pour " + cle + " : \"" + valeur + "\"", e);
        }
    }
}