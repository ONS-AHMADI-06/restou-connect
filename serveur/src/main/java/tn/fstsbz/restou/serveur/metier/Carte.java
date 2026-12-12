package tn.fstsbz.restou.serveur.metier;

import java.time.LocalDate;
import tn.fstsbz.restou.commun.dto.CarteDTO;

/**
 * Carte étudiante côté SERVEUR (objet métier modifiable).
 * Elle n'est jamais envoyée sur le réseau : on envoie un CarteDTO à la place.
 * Toutes ses modifications se font sous le verrou synchronized(carte) dans ServiceCartes.
 */
public class Carte {

    private String id;
    private String nom;
    private long soldeMillimes;
    private int ticketsAchetes;      // tickets achetés à la date dateTickets
    private int ticketsUtilises;     // tickets déjà passés au tourniquet à cette date
    private LocalDate dateTickets;   // jour auquel se rapportent les deux compteurs

    /** Constructeur vide obligatoire pour Jackson (lecture du fichier JSON). */
    public Carte() {
    }

    public Carte(String id, String nom, long soldeMillimes) {
        this.id = id;
        this.nom = nom;
        this.soldeMillimes = soldeMillimes;
        this.ticketsAchetes = 0;
        this.ticketsUtilises = 0;
        this.dateTickets = LocalDate.now();
    }

    /** Si on a changé de jour, les compteurs de tickets repartent à zéro. */
    public void reinitialiserSiNouveauJour(LocalDate aujourdhui) {
        if (!aujourdhui.equals(dateTickets)) {
            ticketsAchetes = 0;
            ticketsUtilises = 0;
            dateTickets = aujourdhui;
        }
    }

    /** Tickets achetés aujourd'hui mais pas encore utilisés au tourniquet. */
    public int nombreTicketsDisponibles() {
        return ticketsAchetes - ticketsUtilises;
    }

    /** Copie des données à envoyer au client (DTO immuable). */
    public CarteDTO versDTO() {
        return new CarteDTO(id, nom, soldeMillimes, ticketsAchetes, nombreTicketsDisponibles());
    }

    /** Copie indépendante, utilisée pour la sauvegarde (instantané cohérent). */
    public Carte copie() {
        Carte c = new Carte();
        c.id = id;
        c.nom = nom;
        c.soldeMillimes = soldeMillimes;
        c.ticketsAchetes = ticketsAchetes;
        c.ticketsUtilises = ticketsUtilises;
        c.dateTickets = dateTickets;
        return c;
    }

    // ---------- Getters / setters (utilisés par Jackson et ServiceCartes) ----------

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getNom() {
        return nom;
    }

    public void setNom(String nom) {
        this.nom = nom;
    }

    public long getSoldeMillimes() {
        return soldeMillimes;
    }

    public void setSoldeMillimes(long soldeMillimes) {
        this.soldeMillimes = soldeMillimes;
    }

    public int getTicketsAchetes() {
        return ticketsAchetes;
    }

    public void setTicketsAchetes(int ticketsAchetes) {
        this.ticketsAchetes = ticketsAchetes;
    }

    public int getTicketsUtilises() {
        return ticketsUtilises;
    }

    public void setTicketsUtilises(int ticketsUtilises) {
        this.ticketsUtilises = ticketsUtilises;
    }

    public LocalDate getDateTickets() {
        return dateTickets;
    }

    public void setDateTickets(LocalDate dateTickets) {
        this.dateTickets = dateTickets;
    }
}