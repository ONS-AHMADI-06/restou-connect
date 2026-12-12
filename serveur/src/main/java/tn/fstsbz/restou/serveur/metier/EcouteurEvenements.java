package tn.fstsbz.restou.serveur.metier;

import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.ResultatAchatDTO;

/**
 * Patron Observateur : le cœur métier prévient les couches réseau
 * (rappels RMI vers l'étudiant, flux gRPC vers le gestionnaire)
 * SANS les connaître. Le métier ne dépend ainsi d'aucune technologie réseau.
 * Méthodes "default" vides : chaque écouteur ne redéfinit que ce qui l'intéresse.
 */
public interface EcouteurEvenements {

    default void venteEffectuee(CarteDTO carte, ResultatAchatDTO resultat) {
    }

    default void soldeFaible(CarteDTO carte, long seuilMillimes) {
    }

    default void menuPublie(String menu) {
    }

    default void alerte(String message) {
    }
}