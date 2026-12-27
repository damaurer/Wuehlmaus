package io.github.damaurer.wuehlmaus.hochladen;

import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.ablage.Zwischenlager;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.dokumente.Anlagenaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Anlagenaufnahme.Abgelegt;
import io.github.damaurer.wuehlmaus.dokumente.Anlagenaufnahme.Anlage;
import io.github.damaurer.wuehlmaus.dokumente.Anlagenaufnahme.Aufgenommen;
import io.github.damaurer.wuehlmaus.dokumente.AusgegebeneMappen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.hochladen.Archivleser.Grenzen;
import io.github.damaurer.wuehlmaus.hochladen.Archivleser.Umfang;
import io.github.damaurer.wuehlmaus.hochladen.Archivleser.Unbrauchbar;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;

/**
 * Macht aus einer vollständig übertragenen Datei ein Dokument, aus einem ZIP-Archiv eines je Datei darin.
 *
 * <p>Was aus jeder Datei wurde, steht zusammen mit ihrem Dokument fest. Nach einem Abbruch geht es deshalb mit der
 * nächsten weiter.
 */
@Component
class Hochladungsaufnahme implements Auftragsart {

    static final String NAME = "hochladung_aufnehmen";
    static final String HOCHLADUNG = "hochladung";

    private static final Logger LOG = LoggerFactory.getLogger(Hochladungsaufnahme.class);

    private record Hochladung(UUID id, UUID personId, String name, boolean fertig) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Zwischenlager lager;
    private final Dokumentaufnahme aufnahme;
    private final Anlagenaufnahme anlagen;
    private final AusgegebeneMappen mappen;
    private final Grenzen grenzen;
    private final long freiLassen;

    /** Zwei gleiche Dateien auf einmal lägen sonst beide in der Ablage. */
    private final ReentrantLock einzeln = new ReentrantLock();

    Hochladungsaufnahme(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Zwischenlager lager,
            Dokumentaufnahme aufnahme,
            Anlagenaufnahme anlagen,
            AusgegebeneMappen mappen,
            @Value("${wuehlmaus.hochladen.entpackt-hoechstens}") DataSize entpacktHoechstens,
            @Value("${wuehlmaus.hochladen.archiv-eintraege}") int archivEintraege,
            @Value("${wuehlmaus.hochladen.frei-lassen}") DataSize freiLassen) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.lager = lager;
        this.aufnahme = aufnahme;
        this.anlagen = anlagen;
        this.mappen = mappen;
        this.grenzen = new Grenzen(entpacktHoechstens.toBytes(), archivEintraege);
        this.freiLassen = freiLassen.toBytes();
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.hochladungAufnehmen");
    }

    /** Ein großes Archiv mit Tausenden Dateien dauert. */
    @Override
    public Duration hoechstdauer() {
        return Duration.ofHours(3);
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws IOException, InterruptedException {
        Optional<Hochladung> gefunden = jdbc.sql(
                        "select id, person_id, name, zustand = 'fertig' as fertig from hochladung where id = ?")
                .param(UUID.fromString(auftrag.angaben().get(HOCHLADUNG)))
                .query(Hochladung.class)
                .optional();
        if (gefunden.isEmpty()) {
            return Abschluss.NICHTS;
        }
        Hochladung hochladung = gefunden.get();
        if (!hochladung.fertig()) {
            try {
                nimmAufOderSagWarumNicht(hochladung);
            } catch (IOException | RuntimeException e) {
                if (!(e instanceof NoSuchFileException) && !auftrag.letzterVersuch()) {
                    throw e;
                }
                LOG.error("Aus einer hochgeladenen Datei wird kein Dokument", e);
                scheitere(hochladung, Ergebnis.GESTOERT);
            }
        }
        raeumeAuf(hochladung);
        return Abschluss.NICHTS;
    }

    private void nimmAufOderSagWarumNicht(Hochladung hochladung) throws IOException, InterruptedException {
        try {
            nimmAuf(hochladung);
        } catch (Unbrauchbar e) {
            // Ist nur die Ablage weg, liegt es nicht am Archiv.
            lager.datei(hochladung.id().toString());
            scheitere(hochladung, e.ergebnis());
        }
    }

    private void nimmAuf(Hochladung hochladung) throws IOException, InterruptedException {
        Path datei = lager.datei(hochladung.id().toString());
        UUID quelle = aufnahme.hochladequelle();
        if (Pfadname.istArchiv(hochladung.name())) {
            entpacke(hochladung, quelle, datei);
            schliesseAb(hochladung);
            return;
        }
        Pruefsumme inhalt;
        try (InputStream strom = Files.newInputStream(datei)) {
            inhalt = Pruefsumme.uebertrage(strom, OutputStream.nullOutputStream());
        }
        legeAb(hochladung, quelle, 0, hochladung.name(), datei, inhalt);
        schliesseAb(hochladung);
    }

    private void entpacke(Hochladung hochladung, UUID quelle, Path archiv) throws IOException, InterruptedException {
        // Aus einem beschädigten oder zu großen Archiv soll kein halber Bestand entstehen.
        Umfang umfang = Archivleser.pruefe(archiv, grenzen);
        if (lager.frei() - umfang.entpackt() - umfang.groesste() < freiLassen) {
            throw new Unbrauchbar(Ergebnis.KEIN_PLATZ);
        }
        String zwischen = zwischen(hochladung);
        Archivleser.lies(archiv, grenzen, (nr, pfad, strom) -> {
            String name = Pfadname.zumAnzeigen(pfad);
            if (erledigt(hochladung, nr)) {
                return;
            }
            if (Pfadname.istHilfsdatei(name)) {
                vermerke(hochladung, nr, name, null, Ergebnis.HILFSDATEI);
                return;
            }
            if (Pfadname.istArchiv(name)) {
                vermerke(hochladung, nr, name, null, Ergebnis.ARCHIV_IM_ARCHIV);
                return;
            }
            if (lager.frei() < freiLassen) {
                throw new Unbrauchbar(Ergebnis.KEIN_PLATZ); // Inzwischen kam von woanders etwas dazu.
            }
            Pruefsumme inhalt = lager.schreibe(zwischen, strom);
            if (lager.groesse(zwischen) == 0) {
                vermerke(hochladung, nr, name, null, Ergebnis.LEER);
                return;
            }
            legeAb(hochladung, quelle, nr, name, lager.datei(zwischen), inhalt);
        });
    }

    private void legeAb(Hochladung hochladung, UUID quelle, int nr, String name, Path datei, Pruefsumme inhalt)
            throws IOException, InterruptedException {
        if (mappen.enthalten(inhalt)) {
            vermerke(hochladung, nr, name, null, Ergebnis.NOTFALLMAPPE);
            return;
        }
        einzeln.lockInterruptibly();
        try {
            Abgelegt abgelegt = anlagen.lege(Pfadname.datei(name), datei, inhalt);
            transaktion.executeWithoutResult(status -> nimmAuf(hochladung, quelle, nr, name, abgelegt));
        } finally {
            einzeln.unlock();
        }
    }

    private void nimmAuf(Hochladung hochladung, UUID quelle, int nr, String name, Abgelegt abgelegt) {
        Aufgenommen aufgenommen = anlagen.nimmAuf(new Anlage(
                quelle,
                hochladung.id() + ":" + nr,
                abgelegt,
                Pfadname.titel(abgelegt.name()),
                hochladung.personId(),
                false,
                false));
        vermerke(hochladung, nr, name, aufgenommen.dokument(), aufgenommen.neu() ? Ergebnis.NEU : Ergebnis.SCHON_DA);
    }

    private boolean erledigt(Hochladung hochladung, int nr) {
        return jdbc.sql("select exists (select from hochladung_datei where hochladung_id = ? and nr = ?)")
                .params(hochladung.id(), nr)
                .query(Boolean.class)
                .single();
    }

    private void vermerke(Hochladung hochladung, int nr, String name, @Nullable UUID dokument, Ergebnis ergebnis) {
        jdbc.sql("""
                        insert into hochladung_datei (hochladung_id, nr, name, dokument_id, ergebnis)
                        values (:hochladung, :nr, :name, cast(:dokument as uuid), :ergebnis)
                        on conflict (hochladung_id, nr) do nothing
                        """)
                .param("hochladung", hochladung.id())
                .param("nr", nr)
                .param("name", name)
                .param("dokument", dokument)
                .param("ergebnis", ergebnis.gespeichert())
                .update();
    }

    private void scheitere(Hochladung hochladung, Ergebnis ergebnis) {
        transaktion.executeWithoutResult(status -> {
            vermerke(hochladung, 0, hochladung.name(), null, ergebnis);
            schliesseAb(hochladung);
        });
    }

    private void schliesseAb(Hochladung hochladung) {
        jdbc.sql("update hochladung set zustand = 'fertig', geaendert_am = now() where id = ?")
                .param(hochladung.id())
                .update();
    }

    /** Ab hier ist alles gespeichert. Was jetzt liegen bleibt, entfernt das tägliche Aufräumen. */
    private void raeumeAuf(Hochladung hochladung) {
        try {
            lager.entferne(hochladung.id().toString());
            lager.entferne(zwischen(hochladung));
        } catch (IOException e) {
            LOG.warn("Eine fertige Datei bleibt bis zum nächsten Aufräumen im Zwischenlager", e);
        }
    }

    private static String zwischen(Hochladung hochladung) {
        return hochladung.id() + "-entpackt";
    }
}
