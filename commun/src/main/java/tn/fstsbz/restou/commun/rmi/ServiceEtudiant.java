package tn.fstsbz.restou.commun.rmi;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.UUID;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.ResultatAchatDTO;
import tn.fstsbz.restou.commun.exception.CarteInconnueException;
import tn.fstsbz.restou.commun.exception.RestoException;

/**
 * Interface RMI de l'étudiant (variante V2, exigence A6).
 * - extends Remote : ses méthodes peuvent être appelées depuis une autre JVM
 * - chaque méthode déclare RemoteException : une panne réseau est toujours possible
 * - les exceptions MÉTIER (RestoException) sont déclarées à part : le client les distingue
 */
public interface ServiceEtudiant extends Remote {

    /** Nom sous lequel le service est enregistré dans le registre RMI. */
    String NOM_REGISTRE = "RestoU/ServiceEtudiant";

    CarteDTO consulterCarte(String idCarte) throws RemoteException, CarteInconnueException;

    String consulterMenu() throws RemoteException;

    /** Protégé "au plus une fois" : le requestId est fourni par le CLIENT (A5). */
    ResultatAchatDTO acheterTicket(String idCarte, UUID requestId) throws RemoteException, RestoException;

    /** Abonnement aux rappels "solde faible" (pour cette carte) et "menu publié" (pour tous). */
    void abonner(String idCarte, ObservateurEtudiant observateur) throws RemoteException, CarteInconnueException;

    void desabonner(ObservateurEtudiant observateur) throws RemoteException;
}