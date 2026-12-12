package tn.fstsbz.restou.serveur.stockage;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import tn.fstsbz.restou.serveur.metier.Carte;

/**
 * Sauvegarde des cartes dans un fichier JSON lisible (exigence A4 : format explicite).
 * Écriture ATOMIQUE : on écrit d'abord dans cartes.json.tmp, puis on le renomme.
 * Si le serveur est coupé pendant l'écriture, l'ancien fichier reste intact.
 */
public class StockageJson {

    private final Path fichier;
    private final ObjectMapper mapper;

    public StockageJson(Path fichier) {
        this.fichier = fichier;
        this.mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())                       // LocalDate -> "2026-12-10"
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(SerializationFeature.INDENT_OUTPUT);                 // JSON indenté, lisible
    }

    public Path chemin() {
        return fichier;
    }

    /** Lit les cartes au démarrage. Fichier absent = premier démarrage = liste vide. */
    public List<Carte> charger() {
        if (!Files.exists(fichier)) {
            return new ArrayList<>();
        }
        try {
            return mapper.readValue(fichier.toFile(), new TypeReference<List<Carte>>() { });
        } catch (IOException e) {
            throw new IllegalStateException("Fichier de cartes illisible : " + fichier
                    + " (" + e.getMessage() + ")", e);
        }
    }

    public void sauvegarder(List<Carte> cartes) throws IOException {
        Path dossier = fichier.toAbsolutePath().getParent();
        if (dossier != null) {
            Files.createDirectories(dossier);
        }
        Path temporaire = fichier.resolveSibling(fichier.getFileName() + ".tmp");
        mapper.writeValue(temporaire.toFile(), cartes);
        try {
            Files.move(temporaire, fichier, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporaire, fichier, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}