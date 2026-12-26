package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart.Abschluss;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Originale;
import io.github.damaurer.wuehlmaus.dokumente.Originale.Original;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldeintrag;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Formulare mit Feldern, als PDF oder für Word. Gelesen und gefüllt werden sie in eigenen Prozessen. */
@Component
public class Formulardateien {

    /** Was mit einem gelesenen Formular geschieht. */
    @FunctionalInterface
    public interface Danach {

        /** @param inhalt fehlt, wenn das Dokument kein Formular ist */
        Abschluss mit(Pruefsumme datei, @Nullable Formularinhalt inhalt);
    }

    /** @param name wie das Original, mit einem Zusatz vor der Endung */
    public record Kopie(String name, byte[] inhalt) {}

    private static final Pattern ENDUNG = Pattern.compile("(\\.\\p{Alnum}{1,5})?$");

    private final JdbcClient jdbc;
    private final Originale originale;
    private final Arbeitskopien arbeitskopien;
    private final Sofortarbeit sofortarbeit;
    private final Leseprozesse leseprozesse;

    Formulardateien(
            JdbcClient jdbc,
            Originale originale,
            Arbeitskopien arbeitskopien,
            Sofortarbeit sofortarbeit,
            Leseprozesse leseprozesse) {
        this.jdbc = jdbc;
        this.originale = originale;
        this.arbeitskopien = arbeitskopien;
        this.sofortarbeit = sofortarbeit;
        this.leseprozesse = leseprozesse;
    }

    /**
     * Ob das Format eines gelesenen Dokuments Felder haben kann.
     *
     * @return ändert sich, sobald das Dokument neu gelesen wird. Leer, wenn es keine Felder haben kann
     */
    public Optional<String> moeglich(UUID dokument) {
        return jdbc.sql("""
                        select (extract(epoch from t.gelesen_am) * 1000000)::bigint::text from textstand t
                         where t.dokument_id = :dokument and exists (
                           select from datei f where f.dokument_id = :dokument and lower(f.mime) = any (:arten))
                        """)
                .param("dokument", dokument)
                .param(
                        "arten",
                        Stream.concat(Stream.of(Formularleser.PDF), Formularleser.WORD.stream())
                                .toArray(String[]::new))
                .query(String.class)
                .optional();
    }

    /**
     * Liest die Felder eines Dokuments. Nur in Hintergrundaufträgen.
     *
     * @param spaeter kommt an die Reihe, wenn die Ablage gerade nicht erreichbar ist
     */
    public Abschluss lies(UUID dokument, NeuerAuftrag spaeter, Danach danach) throws IOException, InterruptedException {
        List<Original> dateien = originale.zu(dokument).stream()
                .filter(datei -> datei.groesse() <= Textgewinnung.BYTES_HOECHSTENS)
                .toList();
        return arbeitskopien.mit(
                dateien,
                spaeter,
                (kopie, name) -> danach.mit(dateien.getFirst().pruefsumme(), leseprozesse.liesFormular(kopie, name)));
    }

    /**
     * Eine gefüllte Kopie. Das Original bleibt, wie es ist.
     *
     * @param datei Prüfsumme der Datei, zu der die Nummern der Felder gehören
     * @throws NichtGefunden wenn das Dokument inzwischen eine andere hat
     */
    public Kopie fuelle(UUID dokument, Pruefsumme datei, List<Feldeintrag> eintraege)
            throws IOException, InterruptedException {
        Text gehtNicht = Text.von("formular.fehler.nichtZuFuellen");
        return sofortarbeit.mit(dokument, gehtNicht, (kopie, original) -> {
            pruefe(original, datei);
            byte[] gefuellt = leseprozesse.fuelleFormular(kopie, original.name(), eintraege);
            if (gefuellt.length == 0) {
                throw Sofortarbeit.gehtNicht(gehtNicht);
            }
            return new Kopie(ENDUNG.matcher(original.name()).replaceFirst(" ausgefüllt$1"), gefuellt);
        });
    }

    /**
     * Eine Seite der gefüllten Kopie als JPEG, genauso gedreht wie beim Original.
     *
     * @param nr beginnt bei 1
     * @throws NichtGefunden wenn es die Seite nicht gibt, das Dokument inzwischen eine andere Datei hat oder es zu dem
     *     Format keine Bilder gibt
     */
    public byte[] zeige(UUID dokument, Pruefsumme datei, List<Feldeintrag> eintraege, int nr)
            throws IOException, InterruptedException {
        int drehung = jdbc.sql("""
                        select drehung from seite s where dokument_id = :dokument and nr = :nr and exists (
                          select from datei f where f.dokument_id = s.dokument_id and f.mime = 'application/pdf')
                        """)
                .param("dokument", dokument)
                .param("nr", nr)
                .query(Integer.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
        Text gehtNicht = Text.von("dokument.fehler.seiteNichtZuZeigen");
        return sofortarbeit.mit(dokument, gehtNicht, (kopie, original) -> {
            pruefe(original, datei);
            byte[] jpeg = leseprozesse.zeigeFormular(kopie, original.name(), eintraege, nr, drehung);
            if (jpeg.length == 0) {
                throw Sofortarbeit.gehtNicht(gehtNicht);
            }
            return jpeg;
        });
    }

    private static void pruefe(Original original, Pruefsumme datei) {
        if (!original.pruefsumme().equals(datei)) {
            throw new NichtGefunden();
        }
    }
}
