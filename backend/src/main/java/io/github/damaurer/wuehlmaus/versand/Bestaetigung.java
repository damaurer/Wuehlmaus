package io.github.damaurer.wuehlmaus.versand;

import io.github.damaurer.wuehlmaus.ablage.Ablage;
import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Ordnerschema;
import io.github.damaurer.wuehlmaus.dokumente.Originale;
import io.github.damaurer.wuehlmaus.postfaecher.Posteingang;
import io.github.damaurer.wuehlmaus.versand.Nachrichtenbau.Datei;
import io.github.damaurer.wuehlmaus.versand.Nachrichtenbau.Verlauf;
import io.github.damaurer.wuehlmaus.versand.Versandkarten.Beilage;
import io.github.damaurer.wuehlmaus.versand.Versandkarten.Fassung;
import io.github.damaurer.wuehlmaus.versand.Versandkarten.Versandkarte;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.FileSystemUtils;

/**
 * Macht aus einer Karte eine Sendung, wenn die Person genau diese Karte bestätigt.
 *
 * <p>Speichern kann das nur die Funktion {@code bestaetige_versand} der Datenbank. Sie prüft selbst, wer fragt, ob das
 * Postfach dieser Person gehört und senden darf und ob der Prüfwert zur Karte passt. Ein Fehler hier genügt also nicht,
 * damit etwas ungefragt hinausgeht.
 */
@Component
class Bestaetigung {

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Versandkarten karten;
    private final Posteingang posteingang;
    private final Originale originale;
    private final Dateiablage dateiablage;
    private final Zustellung zustellung;

    Bestaetigung(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Versandkarten karten,
            Posteingang posteingang,
            Originale originale,
            Dateiablage dateiablage,
            Zustellung zustellung) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.karten = karten;
        this.posteingang = posteingang;
        this.originale = originale;
        this.dateiablage = dateiablage;
        this.zustellung = zustellung;
    }

    /** @param pruefwert von der Karte, die die Person vor sich hatte */
    void bestaetige(UUID ich, UUID id, @Nullable String pruefwert) throws IOException {
        Versandkarte karte = karten.finde(ich, id);
        Versandkarten.pruefeOffen(karte);
        if (!karte.pruefwert().equals(pruefwert)) {
            throw Versandkarten.veraendert();
        }
        Fassung fassung = karten.fassung(ich, karte);
        if (karten.frischeAuf(ich, karte, fassung)) {
            throw Versandkarten.veraendert();
        }
        UUID sendung = UUID.randomUUID();
        String nachrichtId =
                "<" + sendung + karte.absender().substring(karte.absender().lastIndexOf('@')) + ">";
        Path ordner = Files.createTempDirectory("wuehlmaus-versand");
        try {
            Path nachricht = ordner.resolve("nachricht");
            Nachrichtenbau.schreibe(
                    nachricht,
                    nachrichtId,
                    verlauf(ich, fassung),
                    Instant.now(),
                    karte.absender(),
                    fassung.empfaenger(),
                    fassung.betreff(),
                    fassung.text(),
                    anhaenge(fassung.anhaenge(), ordner));
            speichere(id, karte.pruefwert(), sendung, nachrichtId, nachricht);
        } finally {
            FileSystemUtils.deleteRecursively(ordner);
        }
        zustellung.siehNach();
    }

    private @Nullable Verlauf verlauf(UUID ich, Fassung fassung) {
        return fassung.antwortAuf() == null
                ? null
                : posteingang
                        .finde(ich, fassung.antwortAuf())
                        .filter(email -> email.nachrichtId() != null)
                        .map(email -> new Verlauf(email.nachrichtId(), email.verweise()))
                        .orElse(null);
    }

    /** Erst alles in einen eigenen Ordner, damit genau der geprüfte Inhalt hinausgeht. */
    private List<Datei> anhaenge(List<Beilage> beilagen, Path ordner) throws IOException {
        List<Datei> dateien = new ArrayList<>();
        for (Beilage beilage : beilagen) {
            String name = beilage.original().name();
            Path kopie = ordner.resolve(String.valueOf(dateien.size()));
            Pruefsumme gelesen;
            try (InputStream inhalt = originale.oeffne(beilage.original());
                    OutputStream ziel = Files.newOutputStream(kopie)) {
                gelesen = Pruefsumme.uebertrage(inhalt, ziel);
            } catch (NoSuchFileException e) {
                throw Versandkarten.anhangFehlt(name);
            } catch (AblageNichtErreichbar e) {
                throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Text.von("dokument.fehler.ordnerNichtErreichbar"));
            }
            if (!gelesen.equals(beilage.original().pruefsumme())) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("versand.fehler.anhangGeaendert", "name", name));
            }
            dateien.add(new Datei(name, kopie));
        }
        return dateien;
    }

    /** Läuft im Namen der Person, der Dienst dürfte es nicht. */
    private void speichere(UUID karte, String pruefwert, UUID sendung, String nachrichtId, Path nachricht)
            throws IOException {
        Pruefsumme inhalt;
        try (InputStream daten = Files.newInputStream(nachricht)) {
            inhalt = Pruefsumme.uebertrage(daten, OutputStream.nullOutputStream());
        }
        long groesse = Files.size(nachricht);
        Ablagepfad ziel = Ordnerschema.VERSCHICKT.mit(sendung + ".eml");
        Ablage ablage = dateiablage.ablage();
        try {
            transaktion.executeWithoutResult(status -> {
                boolean gueltig = jdbc.sql("select bestaetige_versand(?, ?, ?, ?, ?, decode(?, 'hex'), ?)")
                        .params(karte, pruefwert, sendung, nachrichtId, ziel.wert(), inhalt.sha256(), groesse)
                        .query(Boolean.class)
                        .single();
                if (!gueltig) {
                    throw Versandkarten.veraendert();
                }
                // Erst jetzt, sonst bliebe nach einer Absage eine Datei liegen, die niemand kennt.
                try (InputStream daten = Files.newInputStream(nachricht)) {
                    ablage.schreibe(ziel, daten);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
    }
}
