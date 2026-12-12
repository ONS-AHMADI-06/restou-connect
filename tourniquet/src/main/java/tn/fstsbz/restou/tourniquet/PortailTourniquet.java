package tn.fstsbz.restou.tourniquet;

import java.io.IOException;
import java.util.Map;
import tn.fstsbz.restou.commun.Config;
import tn.fstsbz.restou.commun.IdentifiantCarte;
import tn.fstsbz.restou.commun.Journal;
import tn.fstsbz.restou.commun.protocole.Trame;
import tn.fstsbz.restou.commun.web.ServeurWeb;

/**
 * Borne web du tourniquet. Elle reste un CLIENT TCP BINAIRE du serveur central,
 * exactement comme la version console :
 *   navigateur --HTTP--> PortailTourniquet --UDP (découverte) + TCP binaire--> serveur central.
 *
 * Lancement : java -cp tourniquet\target\tourniquet.jar tn.fstsbz.restou.tourniquet.PortailTourniquet [id] [portWeb]
 * (par défaut : id = T2, port web = 8082 ; T1 reste disponible pour la console)
 */
public final class PortailTourniquet {

    private static final String TAG = "WEB-TOURNIQUET";
    private static final int DELAI_DECOUVERTE_MS = 3000;

    private static Config config;
    private static String idTourniquet;
    private static int delaiAppelMs;

    // Connexion TCP au serveur : utilisée sous le verrou de la classe (un seul échange à la fois)
    private static ClientTourniquet client;
    private static AdresseServeur adresse;

    private PortailTourniquet() {
    }

    public static void main(String[] args) throws Exception {
        config = Config.charger();
        idTourniquet = (args.length >= 1) ? args[0] : "T2";
        int portWeb = (args.length >= 2) ? Integer.parseInt(args[1]) : 8082;
        delaiAppelMs = config.delaiAppelSecondes() * 1000;

        // En arrière-plan : découverte UDP, présentation TCP (BONJOUR) et reconnexion automatique
        Thread.ofVirtual().name("connexion-tourniquet").start(PortailTourniquet::maintenirConnexion);

        ServeurWeb web = new ServeurWeb(portWeb, TAG);
        web.get("/api/etat", e -> etat());
        // Contrôle de saisie AVANT l'envoi (IllegalArgumentException -> HTTP 400)
        web.post("/api/passage", e -> passage(
                IdentifiantCarte.normaliser(ServeurWeb.texte(ServeurWeb.corps(e), "carte"))));
        web.demarrer();
        Journal.info(TAG, "Borne " + idTourniquet + " : ouvrez http://localhost:" + portWeb);
    }

    /** Toutes les 3 s : si la borne n'est pas connectée, elle cherche le serveur et se présente. */
    private static void maintenirConnexion() {
        while (true) {
            synchronized (PortailTourniquet.class) {
                if (client == null) {
                    connecter();
                }
            }
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** Appelée sous le verrou de la classe : découverte UDP puis connexion TCP + trame BONJOUR. */
    private static void connecter() {
        try {
            AdresseServeur trouvee = DecouverteUdp.attendreAnnonce(
                    config.adresseMulticast(), config.portUdp(), DELAI_DECOUVERTE_MS);
            client = new ClientTourniquet(trouvee, idTourniquet, delaiAppelMs);
            adresse = trouvee;
            Journal.info(TAG, idTourniquet + " connecté au serveur " + trouvee + " : " + client.messageAccueil());
        } catch (IOException e) {
            client = null;
            Journal.alerte(TAG, "Serveur central introuvable (" + e.getClass().getSimpleName() + "), nouvel essai dans 3 s");
        }
    }

    private static synchronized Map<String, Object> etat() {
        return Map.of("id", idTourniquet,
                "connecte", client != null,
                "serveur", (adresse == null) ? "" : adresse.toString());
    }

    /** Un passage = une trame PASSAGE envoyée en TCP binaire ; le serveur répond OK ou ERR + motif. */
    private static synchronized Map<String, Object> passage(String idCarte) {
        if (client == null) {
            connecter();
        }
        if (client == null) {
            return Map.of("statut", "INDISPONIBLE", "carte", idCarte,
                    "message", "Serveur central indisponible : passage impossible");
        }
        try {
            Trame reponse = client.passage(idCarte);
            Journal.info(TAG, idTourniquet + " PASSAGE " + idCarte + " -> " + reponse);
            return Map.of("statut", reponse.estOk() ? "OK" : "REFUS", "carte", idCarte,
                    "message", reponse.donnees());
        } catch (IOException e) {
            // Serveur arrêté ou délai dépassé : erreur explicite, jamais de blocage
            fermer();
            return Map.of("statut", "INDISPONIBLE", "carte", idCarte,
                    "message", "Connexion au serveur perdue : reconnexion automatique en cours");
        }
    }

    private static void fermer() {
        try {
            if (client != null) {
                client.close();
            }
        } catch (IOException ignoree) {
            // connexion déjà fermée
        }
        client = null;
    }
}
