package tn.fstsbz.restou.gestionnaire;

import com.fasterxml.jackson.databind.JsonNode;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import tn.fstsbz.restou.commun.Config;
import tn.fstsbz.restou.commun.IdentifiantCarte;
import tn.fstsbz.restou.commun.Journal;
import tn.fstsbz.restou.commun.Montant;
import tn.fstsbz.restou.commun.grpc.BilanImport;
import tn.fstsbz.restou.commun.grpc.CarteReponse;
import tn.fstsbz.restou.commun.grpc.CreerCarteRequete;
import tn.fstsbz.restou.commun.grpc.Evenement;
import tn.fstsbz.restou.commun.grpc.StatistiquesReponse;
import tn.fstsbz.restou.commun.web.DiffuseurSse;
import tn.fstsbz.restou.commun.web.ServeurWeb;

/**
 * Site web du gestionnaire. C'est un CLIENT gRPC du serveur central (variante V2) :
 * navigateur --HTTP--> PortailGestionnaire --gRPC--> serveur central.
 *
 * Lancement : java -cp gestionnaire\target\gestionnaire.jar tn.fstsbz.restou.gestionnaire.PortailGestionnaire [hote] [portWeb]
 */
public final class PortailGestionnaire {

    private static final String TAG = "WEB-GESTION";
    private static final ScheduledExecutorService RELANCE = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("relance-suivi").daemon(true).factory());
    private static volatile boolean suiviActif = false;

    private PortailGestionnaire() {
    }

    public static void main(String[] args) throws Exception {
        Config config = Config.charger();
        String hote = (args.length >= 1) ? args[0] : "127.0.0.1";
        int portWeb = (args.length >= 2) ? Integer.parseInt(args[1]) : 8081;

        ClientGestion client = new ClientGestion(hote, config.portGrpc(), config.delaiAppelSecondes());
        DiffuseurSse diffuseur = new DiffuseurSse();
        suivre(client, diffuseur);   // flux serveur SuivreVentes, relayé aux navigateurs

        ServeurWeb web = new ServeurWeb(portWeb, TAG);

        web.get("/api/etat", e -> Map.of("suiviActif", suiviActif));

        web.get("/api/statistiques", e -> versMap(client.statistiques()));

        web.post("/api/cartes", e -> {
            JsonNode c = ServeurWeb.corps(e);
            return versMap(client.creerCarte(
                    IdentifiantCarte.normaliser(ServeurWeb.texte(c, "id")),
                    ServeurWeb.texte(c, "nom"),
                    Montant.depuisDinars(ServeurWeb.texte(c, "solde"))));
        });

        web.post("/api/recharge", e -> {
            JsonNode c = ServeurWeb.corps(e);
            return versMap(client.recharger(
                    IdentifiantCarte.normaliser(ServeurWeb.texte(c, "id")),
                    Montant.depuisDinars(ServeurWeb.texte(c, "montant"))));
        });

        web.post("/api/menu", e -> Map.of("message",
                client.publierMenu(ServeurWeb.texte(ServeurWeb.corps(e), "menu")).getMessage()));

        web.post("/api/lmax", e -> {
            int lmax;
            try {
                lmax = Integer.parseInt(ServeurWeb.texte(ServeurWeb.corps(e), "lmax"));
            } catch (NumberFormatException invalide) {
                throw new IllegalArgumentException("Lmax doit être un nombre entier");
            }
            return Map.of("message", client.modifierLmax(lmax).getMessage());
        });

        web.post("/api/import", e -> importer(client, ServeurWeb.corpsTexte(e)));

        web.contexte("/api/evenements", e -> diffuseur.ouvrir(e, null));

        web.demarrer();
        Journal.info(TAG, "Ouvrez http://localhost:" + portWeb + " dans votre navigateur");
    }

    /** Ouvre le flux serveur gRPC ; en cas de coupure, nouvel essai toutes les 3 s. */
    private static void suivre(ClientGestion client, DiffuseurSse diffuseur) {
        client.suivreVentes(new StreamObserver<>() {
            @Override
            public void onNext(Evenement evenement) {
                if (!suiviActif) {
                    suiviActif = true;
                    diffuseur.envoyer("etat", Map.of("suiviActif", true));
                }
                diffuseur.envoyer("evenement", versMap(evenement));
            }

            @Override
            public void onError(Throwable t) {
                perdu(Status.fromThrowable(t).getCode().toString());
            }

            @Override
            public void onCompleted() {
                perdu("TERMINE");
            }

            private void perdu(String code) {
                if (suiviActif) {
                    Journal.alerte(TAG, "Flux gRPC interrompu (" + code + ") : nouvel essai toutes les 3 s");
                }
                suiviActif = false;
                diffuseur.envoyer("etat", Map.of("suiviActif", false, "code", code));
                RELANCE.schedule(() -> suivre(client, diffuseur), 3, TimeUnit.SECONDS);
            }
        });
    }

    /** Flux client : le CSV reçu du navigateur est envoyé carte par carte dans un seul flux gRPC. */
    private static Map<String, Object> importer(ClientGestion client, String csv) throws InterruptedException {
        List<CreerCarteRequete> cartes = new ArrayList<>();
        List<String> erreurs = new ArrayList<>();
        int ignorees = 0;
        for (String ligne : csv.split("\\R")) {
            String l = ligne.replace("\uFEFF", "").trim();
            if (l.isEmpty() || l.startsWith("#")) {
                continue;
            }
            String[] champs = l.split(";");
            if (champs.length != 3) {
                erreurs.add("Ligne ignorée (3 champs attendus) : " + l);
                ignorees++;
                continue;
            }
            try {
                cartes.add(CreerCarteRequete.newBuilder()
                        .setId(champs[0].trim())   // envoyé tel quel : le SERVEUR contrôle le format
                        .setNom(champs[1].trim())
                        .setSoldeInitialMillimes(Montant.depuisDinars(champs[2]))
                        .build());
            } catch (IllegalArgumentException e) {
                erreurs.add("Ligne ignorée (" + e.getMessage() + ") : " + l);
                ignorees++;
            }
        }
        BilanImport bilan = client.importerCartes(cartes);
        erreurs.addAll(bilan.getErreursList());
        return Map.of("crees", bilan.getCrees(), "refuses", bilan.getRefuses() + ignorees, "erreurs", erreurs);
    }

    // ---------------- Messages gRPC -> JSON ----------------

    private static Map<String, Object> versMap(CarteReponse c) {
        return Map.of("id", c.getId(), "nom", c.getNom(), "soldeMillimes", c.getSoldeMillimes(),
                "ticketsAchetesAujourdhui", c.getTicketsAchetesAujourdhui(),
                "ticketsDisponibles", c.getTicketsDisponibles());
    }

    private static Map<String, Object> versMap(StatistiquesReponse s) {
        return Map.of("ventesDuJour", s.getVentesDuJour(), "recetteMillimes", s.getRecetteMillimes(),
                "nombreCartes", s.getNombreCartes(), "lmax", s.getLmax(),
                "seuilAlerteMillimes", s.getSeuilAlerteMillimes(),
                "tourniquets", s.getTourniquetsConnectesList());
    }

    private static Map<String, Object> versMap(Evenement e) {
        return Map.of("type", e.getType().name(), "idCarte", e.getIdCarte(),
                "soldeMillimes", e.getSoldeMillimes(), "message", e.getMessage(),
                "horodatageMs", e.getHorodatageMs());
    }
}