package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.dokumente.Fassungen;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.Fassungsinhalt;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.formulare.Formularansichten.Formularansicht;
import io.github.damaurer.wuehlmaus.formulare.OffeneFormulare.OffenesFormular;
import io.github.damaurer.wuehlmaus.personen.Angemeldet;
import io.github.damaurer.wuehlmaus.texte.Formulardateien.Kopie;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FormularController {

    /**
     * @param wert leer, damit das Feld leer bleibt. Fehlt, damit wieder der Vorschlag der App gilt. Bei Kästchen und der
     *     Unterschrift setzt jeder andere Wert das Kreuz oder die hinterlegte Unterschrift ein
     */
    record Feldwert(@Nullable String wert) {}

    /**
     * @param seite beginnt bei 1
     * @param lage links, oben, rechts, unten in Zehntausendsteln der Seite, wie sie zu sehen ist
     */
    record Feldstelle(int seite, List<Integer> lage) {}

    /** @param unterschrift die hinterlegte Unterschrift statt Text */
    record Feldergaenzung(int seite, List<Integer> lage, boolean unterschrift) {}

    record NeuesFeld(int nr) {}

    /**
     * @param fassung die ausgefüllte Datei zum Original legen. Nur, wenn es damit erledigt ist
     * @param trotzdem mit den eigenen Angaben, auch wenn das Formular andere betrifft
     */
    record Formularzustand(boolean erledigt, boolean fassung, boolean trotzdem) {}

    private final Formularansichten formulare;
    private final Formularbearbeitung bearbeitung;
    private final OffeneFormulare offene;
    private final Fassungen fassungen;

    FormularController(
            Formularansichten formulare, Formularbearbeitung bearbeitung, OffeneFormulare offene, Fassungen fassungen) {
        this.formulare = formulare;
        this.bearbeitung = bearbeitung;
        this.offene = offene;
        this.fassungen = fassungen;
    }

    /**
     * Alle, die noch jemand prüfen und fertigstellen soll. Ohne Angabe die, die einen selbst betreffen. {@code alle} geht
     * vor {@code verantwortlich} und das vor {@code besitzer}.
     */
    @GetMapping("/formulare")
    List<OffenesFormular> offene(
            @AuthenticationPrincipal Angemeldet ich,
            @RequestParam(defaultValue = "false") boolean alle,
            @RequestParam(defaultValue = "false") boolean verantwortlich,
            @RequestParam(required = false) @Nullable UUID besitzer) {
        return offene.liste(ich.id(), Vorfilter.von(ich.id(), alle, verantwortlich, besitzer));
    }

    /** @param trotzdem mit den eigenen Angaben, auch wenn das Formular andere betrifft */
    @GetMapping("/dokumente/{nummer}/formular")
    Formularansicht formular(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @RequestParam(defaultValue = "false") boolean trotzdem) {
        return formulare.zu(ich.id(), nummer, trotzdem);
    }

    @PutMapping("/dokumente/{nummer}/formular/felder/{nr}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void aendere(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @PathVariable int nr,
            @RequestBody Feldwert feld) {
        bearbeitung.aendere(ich.id(), nummer, nr, feld.wert());
    }

    /** Nur bei Scans und Fotos, sonst nur die selbst ergänzte Unterschrift. Alle anderen Felder liegen, wo die Datei es sagt. */
    @PutMapping("/dokumente/{nummer}/formular/felder/{nr}/lage")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verschiebeFeld(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @PathVariable int nr,
            @RequestBody Feldstelle stelle) {
        bearbeitung.verschiebe(ich.id(), nummer, nr, stelle.seite(), stelle.lage());
    }

    /** Legt ein verschobenes Feld zurück und entfernt ein selbst ergänztes. */
    @DeleteMapping("/dokumente/{nummer}/formular/felder/{nr}/lage")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void legeFeldZurueck(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @PathVariable int nr) {
        bearbeitung.legeZurueck(ich.id(), nummer, nr);
    }

    /** Ergänzt etwas, wo die App kein Feld gefunden hat. Text geht nur auf Scans und Fotos, die Unterschrift auch auf PDF. */
    @PostMapping("/dokumente/{nummer}/formular/felder")
    NeuesFeld ergaenzeFeld(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Feldergaenzung neu) {
        return new NeuesFeld(bearbeitung.ergaenze(ich.id(), nummer, neu.seite(), neu.lage(), neu.unterschrift()));
    }

    @PutMapping("/dokumente/{nummer}/formular")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setze(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @RequestBody Formularzustand zustand)
            throws IOException, InterruptedException {
        if (zustand.erledigt()) {
            bearbeitung.stelleFertig(ich.id(), nummer, zustand.fassung(), zustand.trotzdem());
        } else {
            bearbeitung.oeffneWieder(ich.id(), nummer);
        }
    }

    /** Eine gefüllte Kopie zum Speichern. Wie beim Original öffnet sie sich nie im Browser. */
    @GetMapping(path = "/dokumente/{nummer}/formular/datei", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<Resource> datei(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @RequestParam(defaultValue = "false") boolean trotzdem)
            throws IOException, InterruptedException {
        Kopie kopie = formulare.datei(ich.id(), nummer, trotzdem);
        return anhang(kopie.name(), new ByteArrayResource(kopie.inhalt()), kopie.inhalt().length);
    }

    /**
     * Eine Seite der gefüllten Kopie. Zu Word-Dateien gibt es keine Bilder.
     *
     * @param druck ohne Gelb für ungeprüfte Felder. Mit Unterschrift steht es dann im Protokoll
     */
    @GetMapping(path = "/dokumente/{nummer}/formular/seiten/{nr}/bild", produces = MediaType.IMAGE_JPEG_VALUE)
    byte[] bild(
            @AuthenticationPrincipal Angemeldet ich,
            @PathVariable long nummer,
            @PathVariable int nr,
            @RequestParam(defaultValue = "false") boolean trotzdem,
            @RequestParam(defaultValue = "false") boolean druck)
            throws IOException, InterruptedException {
        return formulare.bild(ich.id(), nummer, nr, trotzdem, druck);
    }

    /** Eine Fassung, die beim Original liegt. */
    @GetMapping(
            path = "/dokumente/{nummer}/formular/fassungen/{id}",
            produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    ResponseEntity<Resource> fassung(
            @AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @PathVariable UUID id)
            throws IOException {
        Fassungsinhalt fassung = fassungen.oeffne(ich.id(), nummer, id);
        return anhang(fassung.name(), new InputStreamResource(fassung.inhalt()), fassung.groesse());
    }

    @DeleteMapping("/dokumente/{nummer}/formular/fassungen/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void loescheFassung(@AuthenticationPrincipal Angemeldet ich, @PathVariable long nummer, @PathVariable UUID id)
            throws IOException, InterruptedException {
        fassungen.loesche(ich.id(), nummer, id);
    }

    private static ResponseEntity<Resource> anhang(String name, Resource inhalt, long groesse) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(groesse)
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(name, StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .body(inhalt);
    }
}
