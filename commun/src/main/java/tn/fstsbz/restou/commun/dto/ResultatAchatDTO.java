package tn.fstsbz.restou.commun.dto;

import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import tn.fstsbz.restou.commun.Montant;

/**
 * Réponse d'un achat. Elle est MÉMORISÉE par le serveur avec son requestId (A5) :
 * si le même requestId revient, le serveur renvoie exactement cet objet,
 * avec le même horodatage. C'est la preuve visible qu'il n'y a pas eu de second débit.
 */
public record ResultatAchatDTO(
        UUID requestId,
        String idCarte,
        long nouveauSoldeMillimes,
        int ticketsAchetesAujourdhui,
        int lmax,
        Instant horodatage
) implements Serializable {

    private static final long serialVersionUID = 1L;

    public String resume() {
        return String.format("Ticket acheté (%d/%d aujourd'hui) | nouveau solde %s | requête %s | %s",
                ticketsAchetesAujourdhui, lmax, Montant.format(nouveauSoldeMillimes),
                requestId.toString().substring(0, 8), horodatage);
    }
}