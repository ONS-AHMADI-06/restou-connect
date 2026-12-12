package tn.fstsbz.restou.etudiant;

import java.rmi.NotBoundException;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.UUID;
import tn.fstsbz.restou.commun.Journal;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.ResultatAchatDTO;
import tn.fstsbz.restou.commun.exception.CarteInconnueException;
import tn.fstsbz.restou.commun.exception.RestoException;
import tn.fstsbz.restou.commun.rmi.ObservateurEtudiant;
import tn.fstsbz.restou.commun.rmi.ServiceEtudiant;

/**
 * Client RMI de l'étudiant.
 * L'achat est protégé "au plus une fois" (A5) : en cas de panne RÉSEAU, on réessaie
 * avec le MÊME requestId et une attente exponentielle (500 ms, 1 s, 2 s).
 * Le serveur reconnaît le requestId : jamais de double débit.
 */
public class ClientEtudiant {

    private static final String TAG = "ETUDIANT";
    private static final int MAX_TENTATIVES = 3;
    private static final long ATTENTE_INITIALE_MS = 500;

    private final String hote;
    private final int port;

    private volatile ServiceEtudiant serveur;   // talon (stub) : représentant local du serveur
    private ObservateurEtudiant observateur;
    private String idCarteAbonnee;

    public ClientEtudiant(String hote, int port) {
        this.hote = hote;
        this.port = port;
    }

    public void connecter() throws RemoteException, NotBoundException {
        Registry registre = LocateRegistry.getRegistry(hote, port);
        serveur = (ServiceEtudiant) registre.lookup(ServiceEtudiant.NOM_REGISTRE);
        Journal.info(TAG, "Connecté au service RMI " + hote + ":" + port);
    }

    public CarteDTO consulter(String idCarte) throws RemoteException, CarteInconnueException {
        return serveur.consulterCarte(idCarte);
    }

    public String menu() throws RemoteException {
        return serveur.consulterMenu();
    }

    public void abonner(String idCarte, ObservateurEtudiant obs) throws RemoteException, CarteInconnueException {
        serveur.abonner(idCarte, obs);
        this.observateur = obs;
        this.idCarteAbonnee = idCarte;
    }

    public void desabonner() {
        if (observateur != null) {
            try {
                serveur.desabonner(observateur);
            } catch (RemoteException e) {
                // serveur déjà arrêté : rien à faire
            }
        }
    }

    /**
     * Achat avec reprise automatique.
     * - Erreur MÉTIER (solde, limite...) : PAS de nouvel essai, on la remonte telle quelle.
     * - Erreur RÉSEAU (RemoteException) : nouvel essai avec le MÊME requestId.
     */
    public ResultatAchatDTO acheter(String idCarte, UUID requestId) throws RestoException, RemoteException {
        RemoteException derniereErreur = null;
        for (int tentative = 1; tentative <= MAX_TENTATIVES; tentative++) {
            try {
                return serveur.acheterTicket(idCarte, requestId);
            } catch (RemoteException e) {
                derniereErreur = e;
                if (tentative < MAX_TENTATIVES) {
                    long attente = ATTENTE_INITIALE_MS * (1L << (tentative - 1));   // 500, 1000, 2000
                    Journal.alerte(TAG, "Tentative " + tentative + "/" + MAX_TENTATIVES + " échouée ("
                            + cause(e) + ") : nouvel essai avec le MÊME requestId dans " + attente + " ms");
                    pause(attente);
                    reconnecter();
                }
            }
        }
        throw derniereErreur;
    }

    /** Nouvelle recherche dans le registre (le serveur a pu redémarrer) + réabonnement. */
    public void reconnecter() {
        try {
            connecter();
            if (observateur != null) {
                serveur.abonner(idCarteAbonnee, observateur);
            }
        } catch (Exception e) {
            Journal.alerte(TAG, "Reconnexion impossible pour l'instant : " + cause(e));
        }
    }

    static String cause(Exception e) {
        Throwable c = (e.getCause() != null) ? e.getCause() : e;
        return c.getClass().getSimpleName();
    }

    private static void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}