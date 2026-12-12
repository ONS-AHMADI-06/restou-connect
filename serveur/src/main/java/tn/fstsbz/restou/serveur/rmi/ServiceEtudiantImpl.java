package tn.fstsbz.restou.serveur.rmi;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import tn.fstsbz.restou.commun.Journal;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.ResultatAchatDTO;
import tn.fstsbz.restou.commun.exception.CarteInconnueException;
import tn.fstsbz.restou.commun.exception.RestoException;
import tn.fstsbz.restou.commun.rmi.ObservateurEtudiant;
import tn.fstsbz.restou.commun.rmi.ServiceEtudiant;
import tn.fstsbz.restou.serveur.metier.EcouteurEvenements;
import tn.fstsbz.restou.serveur.metier.ServiceCartes;

/**
 * Implémentation RMI du service étudiant.
 * - extends UnicastRemoteObject : l'objet est EXPORTÉ (il écoute sur le port RMI)
 * - implements EcouteurEvenements : le cœur métier le prévient (solde faible, menu publié)
 *   et il relaie l'information aux étudiants abonnés par RAPPEL RMI.
 * Aucune règle métier ici : tout est délégué à ServiceCartes.
 */
public class ServiceEtudiantImpl extends UnicastRemoteObject implements ServiceEtudiant, EcouteurEvenements {

    private static final long serialVersionUID = 1L;
    private static final String TAG = "RMI";

    private final transient ServiceCartes service;

    /** Abonnés : observateur distant -> identifiant de la carte suivie. */
    private final transient Map<ObservateurEtudiant, String> abonnes = new ConcurrentHashMap<>();

    /**
     * Les rappels partent dans des threads virtuels séparés : un étudiant lent ou
     * déconnecté ne doit pas bloquer l'achat d'un autre étudiant.
     */
    private final transient ExecutorService diffuseur = Executors.newVirtualThreadPerTaskExecutor();

    public ServiceEtudiantImpl(ServiceCartes service, int port) throws RemoteException {
        super(port);   // export sur le port RMI fixé par la configuration (P + 2)
        this.service = service;
    }

    // ===================== Méthodes distantes =====================

    @Override
    public CarteDTO consulterCarte(String idCarte) throws CarteInconnueException {
        Journal.info(TAG, "consulterCarte(" + idCarte + ")");
        return service.consulter(idCarte);
    }

    @Override
    public String consulterMenu() {
        Journal.info(TAG, "consulterMenu()");
        return service.menuDuJour();
    }

    @Override
    public ResultatAchatDTO acheterTicket(String idCarte, UUID requestId) throws RestoException {
        Journal.info(TAG, "acheterTicket(" + idCarte + ", requête " + requestId.toString().substring(0, 8) + ")");
        return service.acheterTicket(idCarte, requestId);
    }

    @Override
    public void abonner(String idCarte, ObservateurEtudiant observateur) throws CarteInconnueException {
        CarteDTO carte = service.consulter(idCarte);   // vérifie le format ET l'existence
        abonnes.put(observateur, carte.id());
        Journal.info(TAG, "Abonnement de " + carte.id() + " | abonnés : " + abonnes.size());
    }

    @Override
    public void desabonner(ObservateurEtudiant observateur) {
        String id = abonnes.remove(observateur);
        Journal.info(TAG, "Désabonnement de " + id + " | abonnés : " + abonnes.size());
    }

    // ===================== Événements du cœur métier -> rappels =====================

    @Override
    public void soldeFaible(CarteDTO carte, long seuilMillimes) {
        abonnes.forEach((observateur, idCarte) -> {
            if (idCarte.equals(carte.id())) {   // seulement le titulaire de la carte
                envoyer(observateur, o -> o.soldeFaible(carte, seuilMillimes), "soldeFaible");
            }
        });
    }

    @Override
    public void menuPublie(String menu) {
        abonnes.keySet().forEach(observateur -> envoyer(observateur, o -> o.menuPublie(menu), "menuPublie"));
    }

    @FunctionalInterface
    private interface Rappel {
        void appeler(ObservateurEtudiant observateur) throws RemoteException;
    }

    /** Envoie un rappel ; si l'étudiant ne répond plus, son observateur MORT est retiré. */
    private void envoyer(ObservateurEtudiant observateur, Rappel rappel, String nom) {
        diffuseur.submit(() -> {
            String idCarte = abonnes.get(observateur);
            try {
                rappel.appeler(observateur);
                Journal.info(TAG, "Rappel " + nom + " envoyé à " + idCarte);
            } catch (RemoteException e) {
                abonnes.remove(observateur);
                Journal.alerte(TAG, "Observateur mort retiré (" + idCarte + ") : "
                        + e.getClass().getSimpleName() + " | abonnés : " + abonnes.size());
            }
        });
    }

    public void arreter() {
        diffuseur.shutdownNow();
    }
}