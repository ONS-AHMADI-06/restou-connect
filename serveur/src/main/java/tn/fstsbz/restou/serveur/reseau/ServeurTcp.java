package tn.fstsbz.restou.serveur.reseau;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import tn.fstsbz.restou.commun.Journal;
import tn.fstsbz.restou.serveur.metier.ServiceCartes;

/**
 * Serveur TCP concurrent (exigences A1 et A3).
 * Un thread dédié accepte les connexions ; chaque tourniquet est ensuite servi
 * par son propre THREAD VIRTUEL (léger : on peut en avoir des milliers).
 */
public class ServeurTcp implements AutoCloseable {

    private static final String TAG = "TCP";

    private final int port;
    private final ServiceCartes service;
    private final ExecutorService executeur = Executors.newVirtualThreadPerTaskExecutor();
    private final Set<Socket> connexions = ConcurrentHashMap.newKeySet();
    private final Map<String, String> tourniquets = new ConcurrentHashMap<>(); // id -> adresse

    private volatile boolean actif;
    private ServerSocket serveur;

    public ServeurTcp(int port, ServiceCartes service) {
        this.port = port;
        this.service = service;
    }

    public void demarrer() throws IOException {
        serveur = new ServerSocket(port);   // BindException si le port est déjà pris
        actif = true;
        Thread.ofPlatform().name("tcp-acceptation").daemon(true).start(this::boucleAcceptation);
        Journal.info(TAG, "Serveur TCP binaire en écoute sur le port " + port);
    }

    private void boucleAcceptation() {
        while (actif) {
            try {
                Socket client = serveur.accept();   // bloque jusqu'à une nouvelle connexion
                connexions.add(client);
                executeur.submit(new GestionnaireConnexionTourniquet(client, service, this));
            } catch (IOException e) {
                if (actif) {
                    Journal.erreur(TAG, "Erreur d'acceptation : " + e.getMessage());
                }
                // si !actif : c'est close() qui a fermé le ServerSocket, arrêt normal
            }
        }
    }

    /** @return false si un tourniquet avec cet identifiant est déjà connecté. */
    boolean enregistrerTourniquet(String id, String adresse) {
        boolean nouveau = tourniquets.putIfAbsent(id, adresse) == null;
        if (nouveau) {
            Journal.info(TAG, "Tourniquet " + id + " présent (" + adresse + ") | connectés : "
                    + tourniquets.keySet());
        }
        return nouveau;
    }

    void retirerTourniquet(String id) {
        if (tourniquets.remove(id) != null && actif) {
            service.signalerAlerte("Tourniquet " + id + " déconnecté | encore connectés : " + tourniquets.keySet());
        }
    }

    void connexionTerminee(Socket socket) {
        connexions.remove(socket);
    }

    public Set<String> tourniquetsConnectes() {
        return Set.copyOf(tourniquets.keySet());
    }

    @Override
    public void close() {
        actif = false;
        try {
            if (serveur != null) {
                serveur.close();   // débloque accept()
            }
        } catch (IOException ignoree) {
            // fermeture : rien d'autre à faire
        }
        for (Socket socket : connexions) {
            try {
                socket.close();    // débloque les lectures en cours : les tourniquets voient la coupure
            } catch (IOException ignoree) {
                // déjà fermée
            }
        }
        executeur.shutdownNow();
        Journal.info(TAG, "Serveur TCP arrêté");
    }
}