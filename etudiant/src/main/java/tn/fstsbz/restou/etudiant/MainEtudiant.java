package tn.fstsbz.restou.etudiant;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.UUID;
import tn.fstsbz.restou.commun.Config;
import tn.fstsbz.restou.commun.IdentifiantCarte;
import tn.fstsbz.restou.commun.Journal;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.ResultatAchatDTO;
import tn.fstsbz.restou.commun.exception.CarteInconnueException;
import tn.fstsbz.restou.commun.exception.RestoException;

/**
 * Application étudiant (client RMI, variante V2).
 * Lancement : java -jar etudiant\target\etudiant.jar [adresseServeur]
 */
public final class MainEtudiant {

    private static final String TAG = "ETUDIANT";

    private MainEtudiant() {
    }

    public static void main(String[] args) throws Exception {
        Config config = Config.charger();
        String hote = (args.length >= 1) ? args[0] : "127.0.0.1";

        // Délai sur CHAQUE appel RMI (A5) : à régler AVANT tout appel RMI
        System.setProperty("sun.rmi.transport.tcp.responseTimeout",
                String.valueOf(config.delaiAppelSecondes() * 1000));
        // Démo sur un seul PC : le serveur rappellera l'observateur sur 127.0.0.1
        if (InetAddress.getByName(hote).isLoopbackAddress()) {
            System.setProperty("java.rmi.server.hostname", "127.0.0.1");
        }

        BufferedReader console = new BufferedReader(new InputStreamReader(System.in));
        System.out.println();
        System.out.println("=== RestoU Connect - Espace étudiant (RMI) ===");

        ClientEtudiant client = new ClientEtudiant(hote, config.portRmi());
        connecterAvecAttente(client);

        String idCarte = demanderCarte(console, client);
        ObservateurImpl observateur = new ObservateurImpl();
        client.abonner(idCarte, observateur);
        System.out.println("   Notifications activées (solde faible, menu publié).");

        UUID dernierRequestId = null;
        boolean continuer = true;
        while (continuer) {
            afficherMenu(idCarte);
            String choix = console.readLine();
            if (choix == null) {
                break;
            }
            try {
                switch (choix.trim()) {
                    case "1" -> System.out.println("   " + client.consulter(idCarte).resume());
                    case "2" -> System.out.println("   Menu du jour : " + client.menu());
                    case "3" -> {
                        dernierRequestId = UUID.randomUUID();   // identifiant UNIQUE de cet achat
                        ResultatAchatDTO r = client.acheter(idCarte, dernierRequestId);
                        System.out.println("   [ACHAT OK] " + r.resume());
                    }
                    case "4" -> {
                        if (dernierRequestId == null) {
                            System.out.println("   Aucun achat à rejouer.");
                        } else {
                            ResultatAchatDTO r = client.acheter(idCarte, dernierRequestId);   // MÊME requestId
                            System.out.println("   [REJEU] " + r.resume());
                            System.out.println("   -> même réponse, même horodatage : aucun nouveau débit");
                        }
                    }
                    case "0" -> continuer = false;
                    default -> System.out.println("   Choix invalide.");
                }
            } catch (RestoException e) {
                System.out.println("   [REFUS] " + e.getMessage());
            } catch (RemoteException e) {
                System.out.println("   [SERVEUR INDISPONIBLE] " + ClientEtudiant.cause(e) + " : réessayez dans un instant.");
                client.reconnecter();
            } catch (IllegalArgumentException e) {
                System.out.println("   [ERREUR] " + e.getMessage());
            }
        }

        client.desabonner();
        UnicastRemoteObject.unexportObject(observateur, true);   // libère le port du rappel
        System.out.println("Au revoir !");
        System.exit(0);
    }

    private static void connecterAvecAttente(ClientEtudiant client) throws InterruptedException {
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

    /** Contrôle de saisie côté client, puis vérification de l'existence côté serveur. */
    private static String demanderCarte(BufferedReader console, ClientEtudiant client) throws Exception {
        while (true) {
            System.out.print("Identifiant de votre carte (ex. C001) : ");
            String saisie = console.readLine();
            if (saisie == null) {
                System.exit(0);
            }
            if (!IdentifiantCarte.estValide(saisie)) {
                System.out.println("   [SAISIE INVALIDE] format attendu : " + IdentifiantCarte.FORMAT);
                continue;
            }
            String id = IdentifiantCarte.normaliser(saisie);
            try {
                CarteDTO carte = client.consulter(id);
                System.out.println("   Bienvenue ! " + carte.resume());
                return id;
            } catch (CarteInconnueException e) {
                System.out.println("   [REFUS] " + e.getMessage());
            } catch (RemoteException e) {
                System.out.println("   [SERVEUR INDISPONIBLE] " + ClientEtudiant.cause(e));
                client.reconnecter();
            }
        }
    }

    private static void afficherMenu(String idCarte) {
        System.out.println();
        System.out.println("--- Carte " + idCarte + " ---");
        System.out.println("  1. Consulter mon solde");
        System.out.println("  2. Menu du jour");
        System.out.println("  3. Acheter un ticket");
        System.out.println("  4. Rejouer le dernier achat (même requestId)");
        System.out.println("  0. Quitter");
        System.out.print("Votre choix > ");
    }
}