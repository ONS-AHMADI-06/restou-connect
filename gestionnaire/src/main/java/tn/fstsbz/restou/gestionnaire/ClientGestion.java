package tn.fstsbz.restou.gestionnaire;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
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

/**
 * Client gRPC du gestionnaire.
 * - talon BLOQUANT pour les appels unaires (avec withDeadlineAfter sur CHAQUE appel, A7)
 * - talon ASYNCHRONE pour les flux (SuivreVentes, ImporterCartes)
 */
public class ClientGestion implements AutoCloseable {

    private static final int DELAI_IMPORT_SECONDES = 30;

    private final ManagedChannel canal;
    private final ServiceGestionGrpc.ServiceGestionBlockingStub talonBloquant;
    private final ServiceGestionGrpc.ServiceGestionStub talonAsynchrone;
    private final int delaiSecondes;

    public ClientGestion(String hote, int port, int delaiSecondes) {
        this.canal = ManagedChannelBuilder.forAddress(hote, port)
                .usePlaintext()   // pas de TLS (D3 non choisi)
                .build();
        this.talonBloquant = ServiceGestionGrpc.newBlockingStub(canal);
        this.talonAsynchrone = ServiceGestionGrpc.newStub(canal);
        this.delaiSecondes = delaiSecondes;
    }

    /** Un NOUVEAU délai pour chaque appel : la date limite est calculée au moment de l'appel. */
    private ServiceGestionGrpc.ServiceGestionBlockingStub appel() {
        return talonBloquant.withDeadlineAfter(delaiSecondes, TimeUnit.SECONDS);
    }

    public CarteReponse creerCarte(String id, String nom, long soldeInitialMillimes) {
        return appel().creerCarte(CreerCarteRequete.newBuilder()
                .setId(id).setNom(nom).setSoldeInitialMillimes(soldeInitialMillimes).build());
    }

    public CarteReponse recharger(String id, long montantMillimes) {
        return appel().recharger(RechargerRequete.newBuilder()
                .setId(id).setMontantMillimes(montantMillimes).build());
    }

    public Accuse publierMenu(String menu) {
        return appel().publierMenu(MenuRequete.newBuilder().setMenu(menu).build());
    }

    public Accuse modifierLmax(int lmax) {
        return appel().modifierLmax(LmaxRequete.newBuilder().setLmax(lmax).build());
    }

    public StatistiquesReponse statistiques() {
        return appel().statistiques(StatistiquesRequete.getDefaultInstance());
    }

    /** Flux serveur : PAS de délai, il doit rester ouvert tant que le gestionnaire est connecté. */
    public void suivreVentes(StreamObserver<Evenement> recepteur) {
        talonAsynchrone.suivreVentes(SuiviRequete.getDefaultInstance(), recepteur);
    }

    /** Flux client : on envoie toutes les cartes, puis on attend le bilan unique du serveur. */
    public BilanImport importerCartes(List<CreerCarteRequete> cartes) throws InterruptedException {
        CountDownLatch fin = new CountDownLatch(1);
        AtomicReference<BilanImport> bilan = new AtomicReference<>();
        AtomicReference<Throwable> erreur = new AtomicReference<>();

        StreamObserver<CreerCarteRequete> envoi = talonAsynchrone
                .withDeadlineAfter(DELAI_IMPORT_SECONDES, TimeUnit.SECONDS)
                .importerCartes(new StreamObserver<>() {
                    @Override
                    public void onNext(BilanImport valeur) {
                        bilan.set(valeur);
                    }

                    @Override
                    public void onError(Throwable t) {
                        erreur.set(t);
                        fin.countDown();
                    }

                    @Override
                    public void onCompleted() {
                        fin.countDown();
                    }
                });

        for (CreerCarteRequete carte : cartes) {
            envoi.onNext(carte);   // chaque carte part dans le MÊME flux
        }
        envoi.onCompleted();       // "j'ai fini d'envoyer"

        if (!fin.await(DELAI_IMPORT_SECONDES + 5L, TimeUnit.SECONDS)) {
            throw Status.DEADLINE_EXCEEDED.withDescription("Pas de bilan reçu").asRuntimeException();
        }
        if (erreur.get() != null) {
            throw Status.fromThrowable(erreur.get()).asRuntimeException();
        }
        return bilan.get();
    }

    @Override
    public void close() throws InterruptedException {
        canal.shutdownNow().awaitTermination(2, TimeUnit.SECONDS);
    }

    /** Message lisible pour toute erreur gRPC. */
    public static String decrire(StatusRuntimeException e) {
        Status.Code code = e.getStatus().getCode();
        String detail = switch (code) {
            case UNAVAILABLE -> "serveur indisponible";
            case DEADLINE_EXCEEDED -> "pas de réponse dans le délai imparti";
            default -> e.getStatus().getDescription();
        };
        return code + " : " + detail;
    }
}