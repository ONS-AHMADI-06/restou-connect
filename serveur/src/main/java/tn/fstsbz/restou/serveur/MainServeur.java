package tn.fstsbz.restou.serveur;

import io.grpc.Server;
import io.grpc.ServerBuilder;
import java.net.BindException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import tn.fstsbz.restou.commun.Config;
import tn.fstsbz.restou.commun.Journal;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.exception.CarteDejaExistanteException;
import tn.fstsbz.restou.commun.exception.RestoException;
import tn.fstsbz.restou.commun.rmi.ServiceEtudiant;
import tn.fstsbz.restou.serveur.grpc.ServiceGestionImpl;
import tn.fstsbz.restou.serveur.metier.ServiceCartes;
import tn.fstsbz.restou.serveur.reseau.AnnonceurUdp;
import tn.fstsbz.restou.serveur.reseau.ServeurTcp;
import tn.fstsbz.restou.serveur.rmi.ServiceEtudiantImpl;

/**
 * Point d'entrée du serveur central (variante V2).
 * Un seul ServiceCartes, quatre "portes" : TCP (tourniquets), UDP (annonce),
 * RMI (étudiants), gRPC (gestionnaire).
 *
 * Lancement : java -jar serveur\target\serveur.jar [--donnees-demo]
 */
public final class MainServeur {

    private static final String TAG = "SERVEUR";

    private MainServeur() {
    }

    public static void main(String[] args) throws Exception {
        Config config = Config.charger();

        // --- Réglages RMI : AVANT toute utilisation de RMI ---
        if (config.adresseAnnoncee() != null) {
            System.setProperty("java.rmi.server.hostname", config.adresseAnnoncee());
        }
        System.setProperty("sun.rmi.transport.tcp.responseTimeout",
                String.valueOf(config.delaiAppelSecondes() * 1000));

        Journal.info(TAG, "=== RestoU Connect - serveur central (variante V2) ===");
        Journal.info(TAG, config.resume());

        ServiceCartes service = ServiceCartes.depuisConfig(config);

        // --- TCP (tourniquets) ---
        ServeurTcp serveurTcp = new ServeurTcp(config.portTcp(), service);
        try {
            serveurTcp.demarrer();
        } catch (BindException e) {
            Journal.erreur(TAG, "Port " + config.portTcp() + " déjà utilisé : un serveur tourne-t-il déjà ?");
            System.exit(1);
        }

        // --- UDP (annonce) ---
        AnnonceurUdp annonceur = new AnnonceurUdp(config);
        annonceur.demarrer();

        // --- RMI (étudiants) ---
        ServiceEtudiantImpl serviceEtudiant = new ServiceEtudiantImpl(service, config.portRmi());
        service.ajouterEcouteur(serviceEtudiant);
        Registry registre = LocateRegistry.createRegistry(config.portRmi());
        registre.rebind(ServiceEtudiant.NOM_REGISTRE, serviceEtudiant);
        Journal.info("RMI", "Service étudiant publié : rmi://localhost:" + config.portRmi() + "/"
                + ServiceEtudiant.NOM_REGISTRE);

        // --- gRPC (gestionnaire) ---
        ServiceGestionImpl serviceGestion = new ServiceGestionImpl(service, serveurTcp::tourniquetsConnectes);
        service.ajouterEcouteur(serviceGestion);
        Server serveurGrpc = ServerBuilder.forPort(config.portGrpc())
                .addService(serviceGestion)
                .build()
                .start();
        Journal.info("GRPC", "Service gestionnaire gRPC en écoute sur le port " + config.portGrpc());

        // Données de démo APRÈS l'enregistrement des écouteurs (le menu est diffusé)
        if (List.of(args).contains("--donnees-demo")) {
            preparerDonneesDemo(service);
        }

        // --- Arrêt propre sur Ctrl+C ---
        CountDownLatch arret = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            Journal.info(TAG, "Arrêt demandé...");
            annonceur.close();
            serveurTcp.close();
            serviceGestion.terminerSuivis();
            serveurGrpc.shutdown();
            serviceEtudiant.arreter();
            try {
                serveurGrpc.awaitTermination(2, TimeUnit.SECONDS);
                UnicastRemoteObject.unexportObject(serviceEtudiant, true);
                UnicastRemoteObject.unexportObject(registre, true);
            } catch (Exception ignoree) {
                // arrêt en cours : rien d'autre à faire
            }
            Journal.info(TAG, "Serveur arrêté. Les cartes sont sauvegardées dans " + config.fichierCartes());
            arret.countDown();
        }, "arret-serveur"));

        Journal.info(TAG, "Serveur prêt. Ctrl+C pour arrêter.");
        arret.await();
    }

    /** Cartes de démonstration (pratique pour tester les tourniquets). */
    private static void preparerDonneesDemo(ServiceCartes service) {
        creerSiAbsente(service, "C001", "Etudiant demo 1", 5000);
        creerSiAbsente(service, "C002", "Etudiant demo 2", 1000);
        try {
            CarteDTO c1 = service.consulter("C001");
            if (c1.ticketsDisponibles() == 0 && c1.ticketsAchetesAujourdhui() < service.lmax()) {
                service.acheterTicket("C001", UUID.randomUUID());
            }
            Journal.info(TAG, "Données de démo : C001 a " + service.consulter("C001").ticketsDisponibles()
                    + " ticket(s) disponible(s)");
        } catch (RestoException e) {
            Journal.alerte(TAG, "Données de démo : " + e.getMessage());
        }
        service.publierMenu("Déjeuner : salade méchouia, couscous au poulet, orange");
    }

    private static void creerSiAbsente(ServiceCartes service, String id, String nom, long soldeMillimes) {
        try {
            service.creerCarte(id, nom, soldeMillimes);
        } catch (CarteDejaExistanteException dejaLa) {
            // la carte existe déjà (fichier rechargé) : rien à faire
        }
    }
}