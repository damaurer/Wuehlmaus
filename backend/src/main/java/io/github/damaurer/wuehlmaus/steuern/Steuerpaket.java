package io.github.damaurer.wuehlmaus.steuern;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Originale;
import io.github.damaurer.wuehlmaus.dokumente.Originale.Original;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.personen.Konten;
import io.github.damaurer.wuehlmaus.personen.Konten.Mitglied;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Beleg;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Belegthema;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Steuermappe;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Die Steuermappe zum Weitergeben: ein ZIP mit den Originalen, nach Themen sortiert, und einem Inhaltsverzeichnis. */
@Component
class Steuerpaket {

    /** @param original fehlt bei Notizen */
    private record Beilage(
            String pfad, Dokument dokument, @Nullable Original original) {}

    /** Zusammengestellt, aber noch nicht geschrieben. */
    static final class Paket {

        private final byte[] verzeichnis;
        private final List<Beilage> beilagen;

        private Paket(byte[] verzeichnis, List<Beilage> beilagen) {
            this.verzeichnis = verzeichnis;
            this.beilagen = beilagen;
        }
    }

    private static final int NAME_HOECHSTENS = 80;

    private final Steuermappen mappen;
    private final Originale originale;
    private final Konten konten;
    private final Clock uhr;

    Steuerpaket(Steuermappen mappen, Originale originale, Konten konten, Clock uhr) {
        this.mappen = mappen;
        this.originale = originale;
        this.konten = konten;
        this.uhr = uhr;
    }

    /**
     * Sieht vorher nach, ob alle Dateien da sind. Sobald die Antwort läuft, ließe sich nichts mehr melden.
     */
    Paket stelleZusammen(UUID ich, Vorfilter vorfilter, int jahr) throws IOException {
        Steuermappe mappe = mappen.zeige(ich, vorfilter, jahr);
        Map<UUID, Integer> nummern = new HashMap<>();
        List<Beilage> beilagen = new ArrayList<>();
        List<UUID> ohneDatei = new ArrayList<>();
        for (Belegthema thema : mappe.themen()) {
            for (Beleg beleg : thema.belege()) {
                Dokument dokument = beleg.dokument();
                int nummer = nummern.size() + 1;
                nummern.put(dokument.id(), nummer);
                Original original = dokument.notiz() == null ? original(dokument) : null;
                if (dokument.notiz() == null && original == null) {
                    ohneDatei.add(dokument.id());
                } else {
                    beilagen.add(new Beilage(pfad(beleg, nummer, original), dokument, original));
                }
            }
        }
        return new Paket(
                Inhaltsverzeichnis.pdf(mappe, nummern, ohneDatei, wessen(ich, vorfilter), LocalDate.now(uhr)),
                beilagen);
    }

    void schreibe(Paket paket, OutputStream ziel) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(ziel, StandardCharsets.UTF_8)) {
            // Fotos und PDFs sind schon gepackt.
            zip.setLevel(Deflater.BEST_SPEED);
            zip.putNextEntry(new ZipEntry("Inhaltsverzeichnis.pdf"));
            zip.write(paket.verzeichnis);
            for (Beilage beilage : paket.beilagen) {
                zip.putNextEntry(new ZipEntry(beilage.pfad()));
                if (beilage.original() == null) {
                    zip.write(String.valueOf(beilage.dokument().notiz()).getBytes(StandardCharsets.UTF_8));
                } else {
                    try (InputStream datei = originale.oeffne(beilage.original())) {
                        datei.transferTo(zip);
                    }
                }
            }
        }
    }

    private @Nullable Original original(Dokument dokument) throws IOException {
        for (Original original : originale.zu(dokument.id())) {
            try (InputStream datei = originale.oeffne(original)) {
                return original;
            } catch (NoSuchFileException e) {
                // Vielleicht liegt derselbe Inhalt noch woanders.
            } catch (AblageNichtErreichbar e) {
                throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Text.von("dokument.fehler.ordnerNichtErreichbar"));
            }
        }
        return null;
    }

    /** Vorn die Nummer aus dem Verzeichnis, so findet man den Beleg auch ausgedruckt wieder. */
    private static String pfad(Beleg beleg, int nummer, @Nullable Original original) {
        String datei = original == null ? "notiz.txt" : original.name();
        int punkt = datei.lastIndexOf('.');
        LocalDate datum = beleg.dokument().datum();
        return "%d %s/%03d %s%s%s"
                .formatted(
                        beleg.thema().ordinal() + 1,
                        Inhaltsverzeichnis.wort(beleg.thema()),
                        nummer,
                        datum == null ? "" : datum + " ",
                        dateiname(beleg.dokument().titel()),
                        punkt < 0 ? "" : datei.substring(punkt));
    }

    /** Ohne Zeichen, die Windows in Dateinamen nicht erlaubt. */
    private static String dateiname(String titel) {
        String sauber = titel.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ")
                .replaceAll("\\s+", " ")
                .strip();
        return sauber.codePointCount(0, sauber.length()) <= NAME_HOECHSTENS
                ? sauber
                : sauber.substring(0, sauber.offsetByCodePoints(0, NAME_HOECHSTENS))
                        .strip();
    }

    private String wessen(UUID ich, Vorfilter vorfilter) {
        if (vorfilter.verantwortlich()) {
            return "Belege, um die sich " + name(ich) + " kümmert";
        }
        UUID besitzer = vorfilter.besitzer();
        return besitzer == null ? "Belege aller Personen" : "Belege von " + name(besitzer) + " und gemeinsame Belege";
    }

    private String name(UUID person) {
        return konten.mitglieder().stream()
                .filter(mitglied -> mitglied.id().equals(person))
                .map(Mitglied::name)
                .findFirst()
                .orElse("?");
    }
}
