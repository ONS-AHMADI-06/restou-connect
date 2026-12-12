package tn.fstsbz.restou.etudiant;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.InetAddress;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import tn.fstsbz.restou.commun.Config;
import tn.fstsbz.restou.commun.IdentifiantCarte;
import tn.fstsbz.restou.commun.Journal;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.web.DiffuseurSse;
import tn.fstsbz.restou.commun.web.ServeurWeb;

/**
 * Site web de l'étudiant. C'est un CLIENT RMI du serveur central (variante V2) :
 * navigateur --HTTP--> PortailEtudiant --RMI--> serveur central.
 *
 * Lancement : java -cp etudiant\target\etudiant.jar tn.fstsbz.restou.etudiant.PortailEtudiant [hote] [portWeb]
 */
public final class PortailEtudiant {

    private static final String TAG = "WEB-ETUDIANT";

    private static final Map<String, ObservateurWeb> observateurs = new ConcurrentHashMap<>();
    private static ClientEtudiant client;
    private static DiffuseurSse diffuseur;

    private PortailEtudiant() {
    }

    public static void main(String[] args) throws Exception {
        Config config = Config.charger();
        String hote = (args.length >= 1) ? args[0] : "127.0.0.1";
        int portWeb = (args.length >= 2) ? Integer.parseInt(args[1]) : 8080;

        // Délai sur chaque appel RMI (A5) + adresse de rappel en démo locale
        System.setProperty("sun.rmi.transport.tcp.responseTimeout",
                String.valueOf(config.delaiAppelSecondes() * 1000));
        if (InetAddress.getByName(hote).isLoopbackAddress()) {
            System.setProperty("java.rmi.server.hostname", "127.0.0.1");
        }

        client = new ClientEtudiant(hote, config.portRmi());
        diffuseur = new DiffuseurSse();
        connecterAvecAttente();

        ServeurWeb web = new ServeurWeb(portWeb, TAG);
        web.surIndisponibilite(PortailEtudiant::reconnecter);

        // Paramètres affichés par la page
        web.get("/api/infos", e -> Map.of(
                "prixMillimes", config.prixTicketMillimes(),
                "seuilMillimes", config.seuilAlerteMillimes(),
                "lmax", config.lmax(),
                "format", IdentifiantCarte.FORMAT));

        // Connexion : contrôle du format, vérification de la carte (RMI), abonnement aux rappels
        web.post("/api/connexion", e -> {
            String id = IdentifiantCarte.normaliser(ServeurWeb.texte(ServeurWeb.corps(e), "carte"));
            CarteDTO carte = client.consulter(id);
            abonner(id);
            Journal.info(TAG, "Connexion web de la carte " + id);
            return carte;
        });

        web.get("/api/carte", e -> client.consulter(IdentifiantCarte.normaliser(ServeurWeb.parametre(e, "id"))));

        web.get("/api/menu", e -> Map.of("menu", client.menu()));

        // Achat : le requestId est créé par le NAVIGATEUR (crypto.randomUUID) -> "au plus une fois" (A5)
        web.post("/api/achat", e -> {
            JsonNode corps = ServeurWeb.corps(e);
            String id = IdentifiantCarte.normaliser(ServeurWeb.texte(corps, "carte"));
            UUID requestId = UUID.fromString(ServeurWeb.texte(corps, "requestId"));
            return client.acheter(id, requestId);
        });

        // Notifications en direct (SSE) pour une carte
        web.contexte("/api/evenements", e -> {
            String id;
            try {
                id = IdentifiantCarte.normaliser(ServeurWeb.parametre(e, "carte"));
            } catch (IllegalArgumentException invalide) {
                e.sendResponseHeaders(400, -1);
                e.close();
                return;
            }
            diffuseur.ouvrir(e, id);
        });

        web.demarrer();
        Journal.info(TAG, "Ouvrez http://localhost:" + portWeb + " dans votre navigateur");
    }

    /** Un observateur RMI par carte connectée (créé une seule fois). */
    private static synchronized void abonner(String id) throws Exception {
        if (observateurs.containsKey(id)) {
            return;
        }
        ObservateurWeb observateur = new ObservateurWeb(diffuseur, id);
        client.abonner(id, observateur);
        observateurs.put(id, observateur);
    }

    /** Serveur central redémarré : nouveau lookup + réabonnement de toutes les cartes. */
    private static void reconnecter() {
        client.reconnecter();
        observateurs.forEach((id, observateur) -> {
            try {
                client.abonner(id, observateur);
            } catch (Exception e) {
                Journal.alerte(TAG, "Réabonnement impossible pour " + id + " : " + ClientEtudiant.cause(e));
            }
        });
    }

    private static void connecterAvecAttente() throws InterruptedException {
        while (true) {
            try {
                client.connecter();
                return;
            } catch (Exception e) {
                Journal.alerte(TAG, "Serveur RMI introuvable (" + ClientEtudiant.cause(e)
                        + "), nouvel essai dans 2 s...");
                Thread.sleep(2000);
            }
        }
    }
}