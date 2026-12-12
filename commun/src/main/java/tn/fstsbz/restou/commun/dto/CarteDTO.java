package tn.fstsbz.restou.commun.dto;

import java.io.Serializable;
import tn.fstsbz.restou.commun.Montant;

/**
 * DTO (Data Transfer Object) envoyé par RMI à l'étudiant (exigence A6).
 * - record : objet immuable, juste des données, pas de logique métier
 * - Serializable : indispensable pour traverser le réseau en RMI
 * - Le serveur garde sa propre classe Carte, qui n'est jamais envoyée
 */
public record CarteDTO(
        String id,
        String nom,
        long soldeMillimes,
        int ticketsAchetesAujourdhui,
        int ticketsDisponibles
) implements Serializable {

    private static final long serialVersionUID = 1L;

    public String resume() {
        return String.format("Carte %s (%s) | solde %s | achetés aujourd'hui : %d | disponibles : %d",
                id, nom, Montant.format(soldeMillimes), ticketsAchetesAujourdhui, ticketsDisponibles);
    }
}