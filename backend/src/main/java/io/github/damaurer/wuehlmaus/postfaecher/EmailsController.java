package io.github.damaurer.wuehlmaus.postfaecher;

import static java.util.stream.Collectors.toSet;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Namen;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.postfaecher.Posteingang.Empfangen;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Mit welchen E-Mails ein Dokument kam. */
@RestController
@RequestMapping("/dokumente/{nummer}/emails")
class EmailsController {

    /**
     * @param absender so, wie er in der Nachricht steht. Ob das stimmt, prüft niemand
     * @param ausgelassen Anhänge, deren Format die Wühlmaus nicht liest. Sie stecken noch in der Originalnachricht
     * @param original ob die Person die Originalnachricht herunterladen darf. Das darf nur, wem das Postfach gehört,
     *     denn darin können noch andere Anhänge stecken. Fehlt auch, wenn einer davon gelöscht ist
     * @param postfach das eigene Postfach, solange es verbunden ist
     * @param adresse die des Absenders. Fehlt wie {@code postfach}, wenn die Person dazu keine Regel festlegen kann
     * @param absenderEinlesen welche Regel sie für den Absender festgelegt hat
     * @param beantwortbar ob sie darauf antworten kann, siehe {@link Posteingang}
     */
    record Email(
            UUID id,
            @Nullable String absender,
            @Nullable String betreff,
            @Nullable Instant gesendetAm,
            int ausgelassen,
            boolean original,
            @Nullable UUID postfach,
            @Nullable String adresse,
            @Nullable Boolean absenderEinlesen,
            boolean beantwortbar) {}

    private record Datei(
            String pfad, long groesse, @Nullable String betreff) {}

    private final JdbcClient jdbc;
    private final Posteingang posteingang;
    private final Dokumente dokumente;
    private final Dateiablage dateiablage;

    EmailsController(JdbcClient jdbc, Posteingang posteingang, Dokumente dokumente, Dateiablage dateiablage) {
        this.jdbc = jdbc;
        this.posteingang = posteingang;
        this.dokumente = dokumente;
        this.dateiablage = dateiablage;
    }

    /** Nur die, von denen die Person wissen darf. */
    @GetMapping
    List<Email> alle(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer) {
        UUID dokument = dokumente.finde(ich.id(), nummer).id();
        Set<UUID> beantwortbare = posteingang.zuDokumenten(ich.id(), List.of(dokument)).stream()
                .map(Empfangen::id)
                .collect(toSet());
        return jdbc.sql("""
                        select e.*, e.person_id = :ich and e.pfad is not null as original, q.id as postfach, r.einlesen as regel from email e
                          left join quelle q on q.id = e.postfach_id and q.person_id = :ich and q.getrennt_am is null
                                                and e.adresse is not null
                          left join absenderregel r on r.postfach_id = q.id and r.adresse = e.adresse
                         where (e.person_id = :ich or not e.nur_fuer_mich)
                           and exists (select from email_dokument where email_id = e.id and dokument_id = :dokument)
                         order by e.gesendet_am desc nulls last, e.id
                        """)
                .param("ich", ich.id())
                .param("dokument", dokument)
                .query((satz, zeile) -> {
                    var am = satz.getObject("gesendet_am", OffsetDateTime.class);
                    UUID postfach = satz.getObject("postfach", UUID.class);
                    return new Email(
                            satz.getObject("id", UUID.class),
                            satz.getString("absender"),
                            satz.getString("betreff"),
                            am == null ? null : am.toInstant(),
                            satz.getInt("ausgelassen"),
                            satz.getBoolean("original"),
                            postfach,
                            postfach == null ? null : satz.getString("adresse"),
                            satz.getObject("regel", Boolean.class),
                            beantwortbare.contains(satz.getObject("id", UUID.class)));
                })
                .list();
    }

    /** Die Originalnachricht zum Speichern. Sie öffnet sich nie im Browser. */
    @GetMapping(path = "/{id}/datei", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<Resource> datei(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @PathVariable UUID id)
            throws IOException {
        Datei datei = jdbc.sql("""
                        select pfad, groesse, betreff from email e
                         where id = ? and person_id = ? and pfad is not null
                           and exists (select from email_dokument where email_id = e.id and dokument_id = ?)
                        """)
                .params(id, ich.id(), dokumente.finde(ich.id(), nummer).id())
                .query(Datei.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
        try {
            var inhalt = dateiablage.ablage().lies(new Ablagepfad(datei.pfad()));
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .contentLength(datei.groesse())
                    .header(
                            HttpHeaders.CONTENT_DISPOSITION,
                            ContentDisposition.attachment()
                                    .filename(
                                            Namen.bereinigter(
                                                    (datei.betreff() == null ? "E-Mail" : datei.betreff()) + ".eml"),
                                            StandardCharsets.UTF_8)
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
