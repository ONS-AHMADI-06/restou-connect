package tn.fstsbz.restou.etudiant;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.util.Map;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.rmi.ObservateurEtudiant;
import tn.fstsbz.restou.commun.web.DiffuseurSse;

/**
 * Observateur RMI d'UNE carte : quand le serveur central le rappelle,
 * il relaie l'événement aux navigateurs ouverts sur cette carte (SSE).
 * Chaîne complète : ServiceCartes -> rappel RMI -> ObservateurWeb -> SSE -> page web.
 */
public class ObservateurWeb extends UnicastRemoteObject implements ObservateurEtudiant {

    private static final long serialVersionUID = 1L;

    private final transient DiffuseurSse diffuseur;
    private final String idCarte;

    public ObservateurWeb(DiffuseurSse diffuseur, String idCarte) throws RemoteException {
        super();   // export sur un port anonyme pour recevoir les rappels
        this.diffuseur = diffuseur;
        this.idCarte = idCarte;
    }

    @Override
    public void soldeFaible(CarteDTO carte, long seuilMillimes) {
        diffuseur.envoyer("solde-faible", Map.of("carte", carte, "seuilMillimes", seuilMillimes), idCarte);
    }

    @Override
    public void menuPublie(String menu) {
        diffuseur.envoyer("menu", Map.of("menu", menu), idCarte);
    }
}