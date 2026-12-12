package tn.fstsbz.restou.etudiant;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import tn.fstsbz.restou.commun.Montant;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.rmi.ObservateurEtudiant;

/**
 * Objet distant CÔTÉ CLIENT : le serveur l'appelle pour notifier l'étudiant.
 * super() l'exporte sur un port choisi par le système (port anonyme).
 */
public class ObservateurImpl extends UnicastRemoteObject implements ObservateurEtudiant {

    private static final long serialVersionUID = 1L;

    public ObservateurImpl() throws RemoteException {
        super();
    }

    @Override
    public void soldeFaible(CarteDTO carte, long seuilMillimes) {
        notifier("SOLDE FAIBLE", "votre solde est de " + Montant.format(carte.soldeMillimes())
                + " (seuil " + Montant.format(seuilMillimes) + "). Rechargez votre carte au guichet.");
    }

    @Override
    public void menuPublie(String menu) {
        notifier("MENU PUBLIÉ", menu);
    }

    private void notifier(String titre, String message) {
        System.out.println();
        System.out.println("  >>> [NOTIFICATION] " + titre + " : " + message);
        System.out.print("Votre choix > ");
    }
}