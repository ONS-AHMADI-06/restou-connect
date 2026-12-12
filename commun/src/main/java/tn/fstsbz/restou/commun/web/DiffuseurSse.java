package tn.fstsbz.restou.commun.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import tn.fstsbz.restou.commun.Journal;

/**
 * Server-Sent Events : le navigateur garde une connexion HTTP ouverte,
 * et le portail y POUSSE les événements (menu publié, solde faible, ventes...).
 * C'est le relais "temps réel" entre les rappels RMI / flux gRPC et la page web.
 */
public class DiffuseurSse {

    private static final long INTERVALLE_PING_MS = 15_000;

    /** Un navigateur connecté ; "cle" permet de cibler une carte (null = tout le monde). */
    private static final class Client {
        private final OutputStream sortie;
        private final String cle;

        Client(OutputStream sortie, String cle) {
            this.sortie = sortie;
            this.cle = cle;
        }
    }

    private final Set<Client> clients = ConcurrentHashMap.newKeySet();

    /** Bloque le thread (virtuel) de la requête tant que le navigateur reste connecté. */
    public void ouvrir(HttpExchange echange, String cle) throws IOException {
        echange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        echange.getResponseHeaders().set("Cache-Control", "no-cache");
        echange.sendResponseHeaders(200, 0);   // 0 = longueur inconnue : réponse envoyée par morceaux
        Client client = new Client(echange.getResponseBody(), cle);
        clients.add(client);
        try {
            ecrire(client, ": connecte\n\n");
            while (true) {
                Thread.sleep(INTERVALLE_PING_MS);
                ecrire(client, ": ping\n\n");    // commentaire SSE : garde la connexion vivante
            }
        } catch (IOException e) {
            // navigateur fermé ou page rechargée : rien à faire
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            clients.remove(client);
            echange.close();
        }
    }

    public void envoyer(String type, Object donnees) {
        envoyer(type, donnees, null);
    }

    public void envoyer(String type, Object donnees, String cle) {
        String message;
        try {
            message = "event: " + type + "\ndata: " + ServeurWeb.JSON.writeValueAsString(donnees) + "\n\n";
        } catch (JsonProcessingException e) {
            Journal.erreur("SSE", "Événement non convertible en JSON : " + e.getMessage());
            return;
        }
        for (Client client : clients) {
            if (cle == null || cle.equals(client.cle)) {
                try {
                    ecrire(client, message);
                } catch (IOException e) {
                    clients.remove(client);   // navigateur parti
                }
            }
        }
    }

    /** Un seul thread à la fois écrit vers un même navigateur (ping et événements). */
    private static void ecrire(Client client, String texte) throws IOException {
        synchronized (client) {
            client.sortie.write(texte.getBytes(StandardCharsets.UTF_8));
            client.sortie.flush();
        }
    }
}