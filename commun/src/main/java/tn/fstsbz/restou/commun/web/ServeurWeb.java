package tn.fstsbz.restou.commun.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.rmi.RemoteException;
import java.util.Map;
import java.util.concurrent.Executors;
import tn.fstsbz.restou.commun.Journal;
import tn.fstsbz.restou.commun.exception.CarteInconnueException;
import tn.fstsbz.restou.commun.exception.RestoException;

/**
 * Mini-serveur web (HttpServer inclus dans le JDK) partagé par les deux portails.
 * - sert les pages HTML/CSS/JS et les images rangées dans /web/ (ressources du JAR)
 * - expose des routes JSON /api/...
 * - traduit UNE SEULE FOIS les erreurs (métier, RMI, gRPC) en codes HTTP
 * Le navigateur parle HTTP au portail ; le portail parle RMI ou gRPC au serveur central.
 */
public class ServeurWeb {

    /** Convertisseur JSON (records Java, dates ISO). */
    public static final ObjectMapper JSON = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    /** Traitement d'une route : renvoie l'objet à transformer en JSON. */
    @FunctionalInterface
    public interface Action {
        Object traiter(HttpExchange echange) throws Exception;
    }

    private final HttpServer serveur;
    private final String tag;
    private final int port;
    private volatile Runnable surIndisponibilite = () -> { };

    public ServeurWeb(int port, String tag) throws IOException {
        this.port = port;
        this.tag = tag;
        this.serveur = HttpServer.create(new InetSocketAddress(port), 0);
        // un thread virtuel par requête : une connexion SSE ouverte ne bloque personne
        this.serveur.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        this.serveur.createContext("/", this::servirFichier);
    }

    /** Action à lancer quand le serveur central ne répond plus (ex. reconnexion RMI). */
    public void surIndisponibilite(Runnable action) {
        this.surIndisponibilite = action;
    }

    public void get(String chemin, Action action) {
        route("GET", chemin, action);
    }

    public void post(String chemin, Action action) {
        route("POST", chemin, action);
    }

    public void contexte(String chemin, HttpHandler gestionnaire) {
        serveur.createContext(chemin, gestionnaire);
    }

    public void demarrer() {
        serveur.start();
        Journal.info(tag, "Interface web disponible sur http://localhost:" + port);
    }

    // ------------------------------------------------------------------

    private void route(String methode, String chemin, Action action) {
        serveur.createContext(chemin, echange -> {
            try {
                if (!methode.equals(echange.getRequestMethod())) {
                    repondre(echange, 405, Map.of("erreur", "Méthode non autorisée"));
                    return;
                }
                Object resultat = action.traiter(echange);
                repondre(echange, 200, (resultat != null) ? resultat : Map.of("ok", true));
            } catch (Exception e) {
                int statut = statutHttp(e);
                if (statut == 503) {
                    surIndisponibilite.run();
                }
                if (statut == 500) {
                    Journal.erreur(tag, chemin + " : " + e);
                }
                repondre(echange, statut, Map.of("erreur", messageErreur(e)));
            } finally {
                echange.close();
            }
        });
    }

    /** Erreur Java / RMI / gRPC -> code HTTP. */
    private static int statutHttp(Exception e) {
        if (e instanceof JsonProcessingException || e instanceof IllegalArgumentException) {
            return 400;                                   // saisie invalide
        }
        if (e instanceof CarteInconnueException) {
            return 404;                                   // introuvable
        }
        if (e instanceof RestoException) {
            return 409;                                   // règle métier (solde, limite...)
        }
        if (e instanceof RemoteException) {
            return 503;                                   // serveur RMI indisponible
        }
        if (e instanceof StatusRuntimeException s) {
            return switch (s.getStatus().getCode()) {
                case INVALID_ARGUMENT -> 400;
                case NOT_FOUND -> 404;
                case FAILED_PRECONDITION -> 409;
                case UNAVAILABLE, DEADLINE_EXCEEDED -> 503;
                default -> 500;
            };
        }
        return 500;
    }

    private static String messageErreur(Exception e) {
        if (e instanceof JsonProcessingException) {
            return "Requête JSON invalide";
        }
        if (e instanceof RemoteException) {
            return "Serveur central indisponible. Réessayez dans un instant.";
        }
        if (e instanceof StatusRuntimeException s) {
            Status.Code code = s.getStatus().getCode();
            if (code == Status.Code.UNAVAILABLE) {
                return "Serveur central indisponible. Réessayez dans un instant.";
            }
            if (code == Status.Code.DEADLINE_EXCEEDED) {
                return "Le serveur central n'a pas répondu à temps.";
            }
            return s.getStatus().getDescription();
        }
        return e.getMessage();
    }

    private static void repondre(HttpExchange echange, int statut, Object corps) throws IOException {
        byte[] octets = JSON.writeValueAsBytes(corps);
        echange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        echange.sendResponseHeaders(statut, octets.length);
        echange.getResponseBody().write(octets);
    }

    /** Sert les fichiers de /web/ ; les noms sont filtrés : aucun accès au reste du disque. */
    private void servirFichier(HttpExchange echange) throws IOException {
        try {
            String chemin = echange.getRequestURI().getPath();
            String nom = chemin.equals("/") ? "index.html" : chemin.substring(1);
            InputStream flux = nom.matches("[a-z0-9-]+\\.(html|css|js|svg|png|jpg|jpeg|webp)")
                    ? ServeurWeb.class.getResourceAsStream("/web/" + nom)
                    : null;
            if (flux == null) {
                byte[] message = "Page introuvable".getBytes(StandardCharsets.UTF_8);
                echange.sendResponseHeaders(404, message.length);
                echange.getResponseBody().write(message);
                return;
            }
            byte[] octets;
            try (flux) {
                octets = flux.readAllBytes();
            }
            String type = switch (nom.substring(nom.lastIndexOf('.') + 1)) {
                case "html" -> "text/html; charset=utf-8";
                case "css" -> "text/css; charset=utf-8";
                case "js" -> "application/javascript; charset=utf-8";
                case "svg" -> "image/svg+xml";
                case "png" -> "image/png";
                case "webp" -> "image/webp";
                default -> "image/jpeg";
            };
            echange.getResponseHeaders().set("Content-Type", type);
            echange.getResponseHeaders().set("Cache-Control", "no-cache");
            echange.sendResponseHeaders(200, octets.length);
            echange.getResponseBody().write(octets);
        } finally {
            echange.close();
        }
    }

    // ---------------- Outils pour lire les requêtes ----------------

    public static JsonNode corps(HttpExchange echange) throws IOException {
        JsonNode noeud = JSON.readTree(echange.getRequestBody());
        return (noeud == null || noeud.isMissingNode()) ? JSON.createObjectNode() : noeud;
    }

    public static String corpsTexte(HttpExchange echange) throws IOException {
        return new String(echange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    public static String texte(JsonNode corps, String champ) {
        JsonNode valeur = corps.get(champ);
        if (valeur == null || valeur.isNull() || valeur.asText().isBlank()) {
            throw new IllegalArgumentException("Champ obligatoire manquant : " + champ);
        }
        return valeur.asText().trim();
    }

    public static String parametre(HttpExchange echange, String nom) {
        String requete = echange.getRequestURI().getRawQuery();
        if (requete != null) {
            for (String paire : requete.split("&")) {
                int egal = paire.indexOf('=');
                if (egal > 0 && paire.substring(0, egal).equals(nom)) {
                    return URLDecoder.decode(paire.substring(egal + 1), StandardCharsets.UTF_8);
                }
            }
        }
        throw new IllegalArgumentException("Paramètre manquant : " + nom);
    }
}