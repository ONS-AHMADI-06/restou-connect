package tn.fstsbz.restou.serveur.grpc;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import tn.fstsbz.restou.commun.Journal;
import tn.fstsbz.restou.commun.Montant;
import tn.fstsbz.restou.commun.dto.CarteDTO;
import tn.fstsbz.restou.commun.dto.ResultatAchatDTO;
import tn.fstsbz.restou.commun.exception.CarteDejaExistanteException;
import tn.fstsbz.restou.commun.exception.CarteInconnueException;
import tn.fstsbz.restou.commun.grpc.Accuse;
import tn.fstsbz.restou.commun.grpc.BilanImport;
import tn.fstsbz.restou.commun.grpc.CarteReponse;
import tn.fstsbz.restou.commun.grpc.CreerCarteRequete;
import tn.fstsbz.restou.commun.grpc.Evenement;
import tn.fstsbz.restou.commun.grpc.LmaxRequete;
import tn.fstsbz.restou.commun.grpc.MenuRequete;
import tn.fstsbz.restou.commun.grpc.RechargerRequete;
import tn.fstsbz.restou.commun.grpc.ServiceGestionGrpc;
import tn.fstsbz.restou.commun.grpc.StatistiquesReponse;
import tn.fstsbz.restou.commun.grpc.StatistiquesRequete;
import tn.fstsbz.restou.commun.grpc.SuiviRequete;
import tn.fstsbz.restou.serveur.metier.EcouteurEvenements;
import tn.fstsbz.restou.serveur.metier.ServiceCartes;

/**
 * Implémentation gRPC du service gestionnaire (variante V2, exigence A7).
 * - Unaires : CreerCarte, Recharger, PublierMenu, ModifierLmax, Statistiques
 * - Flux serveur : SuivreVentes (ventes et alertes en direct)
 * - Flux client : ImporterCartes
 * Les exceptions métier sont traduites en codes gRPC : NOT_FOUND, INVALID_ARGUMENT, FAILED_PRECONDITION.
 */
public class ServiceGestionImpl extends ServiceGestionGrpc.ServiceGestionImplBase implements EcouteurEvenements {

    private static final String TAG = "GRPC";

    private final ServiceCartes service;
    private final Supplier<Set<String>> tourniquetsConnectes;

    /** Gestionnaires abonnés au flux SuivreVentes. */
    private final Set<StreamObserver<Evenement>> suiveurs = ConcurrentHashMap.newKeySet();

    public ServiceGestionImpl(ServiceCartes service, Supplier<Set<String>> tourniquetsConnectes) {
        this.service = service;
        this.tourniquetsConnectes = tourniquetsConnectes;
    }

    // =========================== Unaires ===========================

    @Override
    public void creerCarte(CreerCarteRequete requete, StreamObserver<CarteReponse> reponse) {
        Journal.info(TAG, "CreerCarte(" + requete.getId() + ")");
        try {
            CarteDTO carte = service.creerCarte(requete.getId(), requete.getNom(), requete.getSoldeInitialMillimes());
            reponse.onNext(versReponse(carte));
            reponse.onCompleted();
        } catch (Exception e) {
            reponse.onError(traduire(e));
        }
    }

    @Override
    public void recharger(RechargerRequete requete, StreamObserver<CarteReponse> reponse) {
        Journal.info(TAG, "Recharger(" + requete.getId() + ", " + Montant.format(requete.getMontantMillimes()) + ")");
        try {
            CarteDTO carte = service.recharger(requete.getId(), requete.getMontantMillimes());
            reponse.onNext(versReponse(carte));
            reponse.onCompleted();
        } catch (Exception e) {
            reponse.onError(traduire(e));
        }
    }

    @Override
    public void publierMenu(MenuRequete requete, StreamObserver<Accuse> reponse) {
        Journal.info(TAG, "PublierMenu()");
        try {
            service.publierMenu(requete.getMenu());
            reponse.onNext(Accuse.newBuilder().setMessage("Menu publié et diffusé aux étudiants").build());
            reponse.onCompleted();
        } catch (Exception e) {
            reponse.onError(traduire(e));
        }
    }

    @Override
    public void modifierLmax(LmaxRequete requete, StreamObserver<Accuse> reponse) {
        Journal.info(TAG, "ModifierLmax(" + requete.getLmax() + ")");
        try {
            service.modifierLmax(requete.getLmax());
            reponse.onNext(Accuse.newBuilder().setMessage("Lmax = " + requete.getLmax()).build());
            reponse.onCompleted();
        } catch (Exception e) {
            reponse.onError(traduire(e));
        }
    }

    @Override
    public void statistiques(StatistiquesRequete requete, StreamObserver<StatistiquesReponse> reponse) {
        Journal.info(TAG, "Statistiques()");
        reponse.onNext(StatistiquesReponse.newBuilder()
                .setVentesDuJour(service.ventesDuJour())
                .setRecetteMillimes(service.recetteDuJourMillimes())
                .setNombreCartes(service.nombreCartes())
                .setLmax(service.lmax())
                .setSeuilAlerteMillimes(service.seuilAlerteMillimes())
                .addAllTourniquetsConnectes(tourniquetsConnectes.get())
                .build());
        reponse.onCompleted();
    }

    // =========================== Flux serveur ===========================

    @Override
    public void suivreVentes(SuiviRequete requete, StreamObserver<Evenement> reponse) {
        ServerCallStreamObserver<Evenement> flux = (ServerCallStreamObserver<Evenement>) reponse;
        // Si le gestionnaire se déconnecte, gRPC nous prévient : on le retire
        flux.setOnCancelHandler(() -> {
            suiveurs.remove(flux);
            Journal.info(TAG, "Suivi annulé par un gestionnaire | suiveurs : " + suiveurs.size());
        });
        suiveurs.add(flux);
        Journal.info(TAG, "Nouveau suivi des ventes | suiveurs : " + suiveurs.size());
        envoyer(flux, evenement(Evenement.Type.ALERTE, "", 0, "Suivi en direct activé"));
        // On NE termine PAS le flux : il reste ouvert pour pousser les événements futurs
    }

    // =========================== Flux client ===========================

    @Override
    public StreamObserver<CreerCarteRequete> importerCartes(StreamObserver<BilanImport> reponse) {
        Journal.info(TAG, "ImporterCartes : début du flux client");
        return new StreamObserver<>() {
            private int crees = 0;
            private final List<String> erreurs = new ArrayList<>();

            @Override
            public void onNext(CreerCarteRequete carte) {   // appelé pour CHAQUE carte reçue
                try {
                    service.creerCarte(carte.getId(), carte.getNom(), carte.getSoldeInitialMillimes());
                    crees++;
                } catch (Exception e) {
                    erreurs.add(carte.getId() + " : " + e.getMessage());
                }
            }

            @Override
            public void onError(Throwable t) {
                Journal.alerte(TAG, "Import interrompu par le client : " + Status.fromThrowable(t).getCode());
            }

            @Override
            public void onCompleted() {   // le client a fini d'envoyer : on répond UNE fois
                Journal.info(TAG, "ImporterCartes terminé : " + crees + " créée(s), " + erreurs.size() + " refusée(s)");
                reponse.onNext(BilanImport.newBuilder()
                        .setCrees(crees)
                        .setRefuses(erreurs.size())
                        .addAllErreurs(erreurs)
                        .build());
                reponse.onCompleted();
            }
        };
    }

    // =========================== Événements métier -> flux ===========================

    @Override
    public void venteEffectuee(CarteDTO carte, ResultatAchatDTO resultat) {
        diffuser(evenement(Evenement.Type.VENTE, carte.id(), carte.soldeMillimes(),
                "Ticket " + resultat.ticketsAchetesAujourdhui() + "/" + resultat.lmax()));
    }

    @Override
    public void soldeFaible(CarteDTO carte, long seuilMillimes) {
        diffuser(evenement(Evenement.Type.SOLDE_FAIBLE, carte.id(), carte.soldeMillimes(),
                "Solde sous le seuil de " + Montant.format(seuilMillimes)));
    }

    @Override
    public void menuPublie(String menu) {
        diffuser(evenement(Evenement.Type.MENU_PUBLIE, "", 0, menu));
    }

    @Override
    public void alerte(String message) {
        diffuser(evenement(Evenement.Type.ALERTE, "", 0, message));
    }

    private void diffuser(Evenement evenement) {
        for (StreamObserver<Evenement> flux : suiveurs) {
            envoyer(flux, evenement);
        }
    }

    /** onNext n'est PAS thread-safe : un seul thread à la fois écrit dans un même flux. */
    private void envoyer(StreamObserver<Evenement> flux, Evenement evenement) {
        try {
            synchronized (flux) {
                flux.onNext(evenement);
            }
        } catch (RuntimeException e) {
            suiveurs.remove(flux);   // flux fermé côté client : on le retire
            Journal.alerte(TAG, "Suiveur retiré : " + e.getMessage());
        }
    }

    /** À l'arrêt du serveur : on termine proprement les flux ouverts. */
    public void terminerSuivis() {
        for (StreamObserver<Evenement> flux : suiveurs) {
            try {
                synchronized (flux) {
                    flux.onCompleted();
                }
            } catch (RuntimeException ignoree) {
                // déjà fermé
            }
        }
        suiveurs.clear();
    }

    // =========================== Outils ===========================

    /** Exception Java -> code d'erreur gRPC standard. */
    private static StatusRuntimeException traduire(Exception e) {
        Status status;
        if (e instanceof IllegalArgumentException) {
            status = Status.INVALID_ARGUMENT;        // donnée mal formée (format, montant négatif...)
        } else if (e instanceof CarteInconnueException) {
            status = Status.NOT_FOUND;               // la carte n'existe pas
        } else if (e instanceof CarteDejaExistanteException) {
            status = Status.FAILED_PRECONDITION;     // l'état actuel interdit l'opération
        } else {
            status = Status.INTERNAL;
            Journal.erreur(TAG, "Erreur inattendue : " + e);
        }
        Journal.info(TAG, "Refus " + status.getCode() + " : " + e.getMessage());
        return status.withDescription(e.getMessage()).asRuntimeException();
    }

    private static CarteReponse versReponse(CarteDTO carte) {
        return CarteReponse.newBuilder()
                .setId(carte.id())
                .setNom(carte.nom())
                .setSoldeMillimes(carte.soldeMillimes())
                .setTicketsAchetesAujourdhui(carte.ticketsAchetesAujourdhui())
                .setTicketsDisponibles(carte.ticketsDisponibles())
                .build();
    }

    private static Evenement evenement(Evenement.Type type, String idCarte, long soldeMillimes, String message) {
        return Evenement.newBuilder()
                .setType(type)
                .setIdCarte(idCarte)
                .setSoldeMillimes(soldeMillimes)
                .setMessage(message)
                .setHorodatageMs(System.currentTimeMillis())
                .build();
    }
}