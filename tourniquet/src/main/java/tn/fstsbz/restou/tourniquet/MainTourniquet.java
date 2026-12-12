package tn.fstsbz.restou.tourniquet;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.SocketTimeoutException;
import tn.fstsbz.restou.commun.Config;
import tn.fstsbz.restou.commun.IdentifiantCarte;
import tn.fstsbz.restou.commun.Journal;
import tn.fstsbz.restou.commun.protocole.Trame;

/**
 * Tourniquet simulé.
 * Lancement : java -jar tourniquet\target\tourniquet.jar T1 [hote:port]
 *  - sans hote:port : le serveur est découvert par l'annonce UDP (V2)
 *  - avec hote:port : connexion directe (secours si le multicast est bloqué)
 */
public final class MainTourniquet {

    private static final String TAG = "TOURNIQUET";
    private static final int DELAI_DECOUVERTE_MS = 5000;

    private MainTourniquet() {
    }

    public static void main(String[] args) throws IOException {
        Config config = Config.charger();
        String id = (args.length >= 1) ? args[0] : "T1";
        AdresseServeur adresseForcee = (args.length >= 2) ? AdresseServeur.depuisTexte(args[1]) : null;
        int delaiAppelMs = config.delaiAppelSecondes() * 1000;

        BufferedReader console = new BufferedReader(new InputStreamReader(System.in));
        afficherAide(id);

        while (true) {
            AdresseServeur adresse = (adresseForcee != null) ? adresseForcee : decouvrir(config);
            try (ClientTourniquet client = new ClientTourniquet(adresse, id, delaiAppelMs)) {
                Journal.info(TAG, id + " connecté au serveur " + adresse + " : " + client.messageAccueil());
                if (boucleSaisie(id, client, console)) {
                    Journal.info(TAG, "Arrêt du tourniquet " + id);
                    return;
                }
            } catch (IOException e) {
                // Serveur arrêté, délai dépassé, connexion refusée... : erreur explicite, jamais de blocage
                Journal.erreur(TAG, "Connexion au serveur perdue ou impossible : " + e.getMessage());
                Journal.info(TAG, "Nouvelle tentative dans 2 s...");
                pause(2000);
            }
        }
    }

    /** Écoute les annonces jusqu'à trouver le serveur, en signalant chaque délai dépassé. */
    private static AdresseServeur decouvrir(Config config) {
        while (true) {
            try {
                return DecouverteUdp.attendreAnnonce(config.adresseMulticast(), config.portUdp(), DELAI_DECOUVERTE_MS);
            } catch (SocketTimeoutException e) {
                Journal.alerte(TAG, "Aucune annonce reçue en " + (DELAI_DECOUVERTE_MS / 1000)
                        + " s : serveur introuvable, on continue d'écouter...");
            } catch (IOException e) {
                Journal.erreur(TAG, "Écoute UDP impossible : " + e.getMessage());
                pause(2000);
            }
        }
    }

    /** @return true pour quitter, false pour se reconnecter. */
    private static boolean boucleSaisie(String id, ClientTourniquet client, BufferedReader console) throws IOException {
        while (true) {
            System.out.print(id + "> ");
            String ligne = console.readLine();
            if (ligne == null) {
                return true;   // fin de l'entrée standard
            }
            String saisie = ligne.trim();

            if (saisie.isEmpty()) {
                continue;
            }
            if (saisie.equals("quitter")) {
                return true;
            }
            if (saisie.equals("aide")) {
                afficherAide(id);
                continue;
            }
            if (saisie.equals("!invalide")) {
                afficher(client.envoyerTypeInconnu());
                continue;
            }
            if (saisie.equals("!long")) {
                afficher(client.envoyerLongueurInvalide());
                Journal.info(TAG, "Le serveur a fermé la connexion (flux désynchronisé) : reconnexion");
                return false;
            }
            if (saisie.startsWith("!brut ")) {
                // Démonstration : on CONTOURNE le contrôle client pour prouver que le serveur contrôle aussi
                afficher(client.passage(saisie.substring("!brut ".length()).trim()));
                continue;
            }

            // Contrôle de saisie CÔTÉ CLIENT : rien n'est envoyé si le format est faux
            if (!IdentifiantCarte.estValide(saisie)) {
                System.out.println("   [SAISIE INVALIDE] \"" + saisie + "\" : format attendu "
                        + IdentifiantCarte.FORMAT);
                continue;
            }
            afficher(client.passage(IdentifiantCarte.normaliser(saisie)));
        }
    }

    private static void afficher(Trame reponse) {
        if (reponse.estOk()) {
            System.out.println("   [PORTE OUVERTE] " + reponse.donnees());
        } else {
            System.out.println("   [REFUS] " + reponse);
        }
    }

    private static void afficherAide(String id) {
        System.out.println();
        System.out.println("=== Tourniquet " + id + " ===");
        System.out.println("  <identifiant carte>  présenter une carte (format " + IdentifiantCarte.FORMAT + ")");
        System.out.println("  !brut <texte>        envoyer SANS contrôle client (test du contrôle serveur)");
        System.out.println("  !invalide            envoyer une commande de type inconnu");
        System.out.println("  !long                envoyer une longueur de trame absurde");
        System.out.println("  aide | quitter");
        System.out.println();
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}