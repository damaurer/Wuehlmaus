package io.github.damaurer.wuehlmaus.versand;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Namen;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.versand.Versandkarten.Versandangaben;
import io.github.damaurer.wuehlmaus.versand.Versandkarten.Versandeintrag;
import io.github.damaurer.wuehlmaus.versand.Versandkarten.Versandkarte;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Eigene E-Mails zum Verschicken. Hinaus geht eine nur mit {@link #bestaetige}. */
@RestController
class VersandController {

    record NeueKarte(UUID id) {}

    /** @param pruefwert von der Karte, die die Person vor sich hatte */
    record Versandbestaetigung(@Nullable String pruefwert) {}

    private record Datei(String pfad, long groesse, String betreff) {}

    private final Versandkarten karten;
    private final Bestaetigung bestaetigung;
    private final Zustellung zustellung;
    private final JdbcClient jdbc;
    private final Dateiablage dateiablage;

    VersandController(
            Versandkarten karten,
            Bestaetigung bestaetigung,
            Zustellung zustellung,
            JdbcClient jdbc,
            Dateiablage dateiablage) {
        this.karten = karten;
        this.bestaetigung = bestaetigung;
        this.zustellung = zustellung;
        this.jdbc = jdbc;
        this.dateiablage = dateiablage;
    }

    @GetMapping("/versand")
    List<Versandeintrag> alle(@AuthenticationPrincipal Angemeldet ich) {
        return karten.alle(ich.id());
    }

    /** Nur, was die Person selbst verschickt hat. */
    @GetMapping("/dokumente/{nummer}/versand")
    List<Versandeintrag> zuDokument(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        return karten.zuDokument(ich.id(), nummer);
    }

    /** Legt nur eine Karte an. Verschickt wird dabei nichts. */
    @PostMapping("/versand")
    NeueKarte lege(@AuthenticationPrincipal Angemeldet ich, @RequestBody Versandangaben angaben) {
        return new NeueKarte(karten.lege(ich.id(), angaben));
    }

    @GetMapping("/versand/{id}")
    Versandkarte finde(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        return karten.finde(ich.id(), id);
    }

    @PutMapping("/versand/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void aendere(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Versandangaben angaben) {
        karten.aendere(ich.id(), id, angaben);
    }

    @DeleteMapping("/versand/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verwirf(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id)
            throws IOException, InterruptedException {
        karten.verwirf(ich.id(), id);
    }

    /** Beginnt den Versand und wartet nicht auf ihn. */
    @PostMapping("/versand/{id}/bestaetigung")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void bestaetige(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id, @RequestBody Versandbestaetigung angaben)
            throws IOException {
        bestaetigung.bestaetige(ich.id(), id, angaben.pruefwert());
    }

    /** Sucht sie oder ihre Kopie gleich noch einmal im Postfach und wartet nicht darauf. */
    @PostMapping("/versand/{id}/suche")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void suche(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) {
        karten.finde(ich.id(), id);
        Zugriff.alsDienst(() -> jdbc.sql("""
                        update sendung set nachsehen_am = now()
                         where karte_id = ? and person_id = ?
                           and (zustand = 'unklar' or zustand = 'gesendet' and kopie_am is null)
                        """).params(id, ich.id()).update());
        zustellung.siehNach();
    }

    /** Die verschickte Nachricht zum Speichern. Sie öffnet sich nie im Browser. */
    @GetMapping(path = "/versand/{id}/datei", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<Resource> datei(@AuthenticationPrincipal Angemeldet ich, @PathVariable UUID id) throws IOException {
        Datei datei =
                jdbc.sql("""
                        select s.pfad, s.groesse, k.betreff from sendung s join versandkarte k on k.id = s.karte_id
                         where k.id = ? and k.person_id = ? and s.pfad is not null
                        """).params(id, ich.id()).query(Datei.class).optional().orElseThrow(NichtGefunden::new);
        try {
            var inhalt = dateiablage.ablage().lies(new Ablagepfad(datei.pfad()));
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .contentLength(datei.groesse())
                    .header(
                            HttpHeaders.CONTENT_DISPOSITION,
                            ContentDisposition.attachment()
                                    .filename(Namen.bereinigter(datei.betreff() + ".eml"), StandardCharsets.UTF_8)
                                    .build()
                                    .toString())
                    .body(new InputStreamResource(inhalt));
        } catch (NoSuchFileException e) {
            throw nichtVerfuegbar(Text.von("dokument.fehler.dateiVerschwunden"));
        } catch (AblageNichtErreichbar e) {
            throw nichtVerfuegbar(Text.von("dokument.fehler.ordnerNichtErreichbar"));
        }
    }

    private static Abgelehnt nichtVerfuegbar(Text text) {
        return new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, text);
    }
}
