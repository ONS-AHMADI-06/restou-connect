package tn.fstsbz.restou.commun.rmi;

import java.rmi.Remote;
import java.rmi.RemoteException;
import tn.fstsbz.restou.commun.dto.CarteDTO;

/**
 * Interface de RAPPEL (callback) : implémentée par le CLIENT, appelée par le SERVEUR.
 * Les rôles s'inversent : l'étudiant exporte un objet distant, le serveur l'appelle
 * quand un événement survient. C'est ce qui donne le "temps réel".
 */
public interface ObservateurEtudiant extends Remote {

    void soldeFaible(CarteDTO carte, long seuilMillimes) throws RemoteException;

    void menuPublie(String menu) throws RemoteException;
}