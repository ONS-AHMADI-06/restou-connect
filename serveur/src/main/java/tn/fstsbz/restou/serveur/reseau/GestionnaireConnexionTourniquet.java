package tn.fstsbz.restou.serveur.reseau;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import tn.fstsbz.restou.commun.Journal;
import tn.fstsbz.restou.commun.exception.CarteInconnueException;
import tn.fstsbz.restou.commun.protocole.CodecTrame;
import tn.fstsbz.restou.commun.protocole.Trame;
import tn.fstsbz.restou.commun.protocole.TrameInvalideException;
import tn.fstsbz.restou.commun.protocole.TypeTrame;
import tn.fstsbz.restou.serveur.metier.ServiceCartes;

/**
 * Dialogue avec UN tourniquet (exécuté dans un thread virtuel).
 * Boucle : lire une trame -> la traiter -> répondre, jusqu'à la fin du flux.
 */
public class GestionnaireConnexionTourniquet implements Runnable {

    private static final String TAG = "TCP";

    private final Socket socket;
    private final ServiceCartes service;
    private final ServeurTcp serveur;

    private String idTourniquet;   // connu après la trame BONJOUR
    private String adresse;

    public GestionnaireConnexionTourniquet(Socket socket, ServiceCartes service, ServeurTcp serveur) {
        this.socket = socket;
        this.service = service;
        this.serveur = serveur;
    }

    @Override
    public void run() {
        adresse = String.valueOf(socket.getRemoteSocketAddress());
        Journal.info(TAG, "Connexion entrante de " + adresse);

        try (Socket s = socket;
             DataInputStream entree = new DataInputStream(new BufferedInputStream(s.getInputStream()));
             DataOutputStream sortie = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()))) {

            s.setKeepAlive(true);
            while (true) {
                Trame requete;
                try {
                    requete = CodecTrame.lire(entree);
                } catch (TrameInvalideException e) {
                    Journal.alerte(TAG, nom() + " trame invalide : " + e.getMessage());
                    CodecTrame.ecrire(sortie, Trame.err(e.getMotif()));
                    if (e.isFatale()) {
                        Journal.alerte(TAG, nom() + " flux désynchronisé : connexion fermée");
                        break;
                    }
                    continue;
                }
                Trame reponse = traiter(requete);
                Journal.info(TAG, nom() + " " + requete + " -> " + reponse);
                CodecTrame.ecrire(sortie, reponse);
            }

        } catch (EOFException e) {
            Journal.info(TAG, nom() + " fin de flux : le tourniquet a fermé la connexion");
        } catch (IOException e) {
            Journal.info(TAG, nom() + " connexion interrompue : " + e.getMessage());
        } finally {
            if (idTourniquet != null) {
                serveur.retirerTourniquet(idTourniquet);
            }
            serveur.connexionTerminee(socket);
        }
    }

    private Trame traiter(Trame requete) {
        TypeTrame type = requete.type();
        if (type == null) {
            return Trame.err("TYPE_INVALIDE");
        }
        return switch (type) {
            case BONJOUR -> traiterBonjour(requete.donnees().trim());
            case PASSAGE -> traiterPassage(requete.donnees().trim());
            default -> Trame.err("TYPE_INVALIDE");   // OK / ERR ne sont pas des requêtes
        };
    }

    private Trame traiterBonjour(String id) {
        if (id.isEmpty()) {
            return Trame.err("ID_INVALIDE");
        }
        if (idTourniquet != null) {
            return Trame.err("DEJA_PRESENTE");
        }
        if (!serveur.enregistrerTourniquet(id, adresse)) {
            return Trame.err("ID_DEJA_CONNECTE");
        }
        idTourniquet = id;
        return Trame.ok("Bienvenue " + id);
    }

    private Trame traiterPassage(String idCarte) {
        if (idTourniquet == null) {
            return Trame.err("BONJOUR_ATTENDU");   // protocole : se présenter d'abord
        }
        if (idCarte.isEmpty()) {
            return Trame.err("CARTE_VIDE");
        }
        try {
            boolean autorise = service.validerPassage(idCarte);
            return autorise ? Trame.ok("Bon appetit") : Trame.err("SANS_TICKET");
        } catch (IllegalArgumentException e) {
            // Contrôle côté serveur : on ne fait jamais confiance au client
            return Trame.err("FORMAT_INVALIDE");
        } catch (CarteInconnueException e) {
            return Trame.err("CARTE_INCONNUE");
        }
    }

    private String nom() {
        return (idTourniquet != null) ? idTourniquet : adresse;
    }
}