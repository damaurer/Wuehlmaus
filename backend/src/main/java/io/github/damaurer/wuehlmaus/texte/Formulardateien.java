package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart.Abschluss;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Originale;
import io.github.damaurer.wuehlmaus.dokumente.Originale.Original;
import io.github.damaurer.wuehlmaus.texte.Erkennung.Wortlage;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldeintrag;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Formulare als PDF, für Word, als Scan oder Foto. Gelesen und gefüllt werden sie in eigenen Prozessen. */
@Component
public class Formulardateien {

    /** Was mit einem gelesenen Formular geschieht. */
    @FunctionalInterface
    public interface Danach {

        /** @param inhalt fehlt, wenn das Dokument kein Formular ist */
        Abschluss mit(Pruefsumme datei, @Nullable Formularinhalt inhalt);
    }

    /**
     * @param name wie das Original, mit einem Zusatz vor der Endung
     * @param mime fehlt, wenn es das Format des Originals ist
     */
    public record Kopie(String name, @Nullable String mime, byte[] inhalt) {}

    private static final Pattern ENDUNG = Pattern.compile("(\\.\\p{Alnum}{1,5})?$");

    /** Ob auf den Seiten eines Dokuments nach Linien und Kästchen zu suchen ist. */
    private static final String AUF_PAPIER = """
            (not exists (select from seite s where s.dokument_id = :dokument and s.gewinnung is null)
             and exists (select from seite s where s.dokument_id = :dokument and s.nr <= :seiten
                                               and s.text ~* :merkmal))""";

    private final JdbcClient jdbc;
    private final Originale originale;
    private final Arbeitskopien arbeitskopien;
    private final Sofortarbeit sofortarbeit;
    private final Leseprozesse leseprozesse;
    private final JsonMapper json;

    Formulardateien(
            JdbcClient jdbc,
            Originale originale,
            Arbeitskopien arbeitskopien,
            Sofortarbeit sofortarbeit,
            Leseprozesse leseprozesse,
            JsonMapper json) {
        this.jdbc = jdbc;
        this.originale = originale;
        this.arbeitskopien = arbeitskopien;
        this.sofortarbeit = sofortarbeit;
        this.leseprozesse = leseprozesse;
        this.json = json;
    }

    /**
     * Ob ein gelesenes Dokument Felder haben kann. Scans und Fotos zählen erst, wenn ihr Text erkannt ist und nach einem
     * Formular aussieht.
     *
     * @return ändert sich, sobald das Dokument neu gelesen wird. Leer, wenn es keine Felder haben kann
     */
    public Optional<String> moeglich(UUID dokument) {
        return jdbc.sql("""
                        select (extract(epoch from t.gelesen_am) * 1000000)::bigint::text
                               || case when %1$s then ':seiten' else '' end
                          from textstand t
                         where t.dokument_id = :dokument and exists (
                           select from datei f where f.dokument_id = :dokument and f.fassung_am is null
                             and (lower(f.mime) = any (:arten) or lower(f.mime) like 'image/%%' and %1$s))
                        """.formatted(AUF_PAPIER))
                .param("dokument", dokument)
                .param("merkmal", Papierformular.MERKMAL)
                .param("seiten", Papierformular.SEITEN_HOECHSTENS)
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
        List<Formularblatt> blaetter = blaetter(dokument);
        return arbeitskopien.mit(
                dateien,
                spaeter,
                (kopie, name) ->
                        danach.mit(dateien.getFirst().pruefsumme(), leseprozesse.liesFormular(kopie, name, blaetter)));
    }

    /** Leer, wenn sich die Suche darauf nicht lohnt. */
    private List<Formularblatt> blaetter(UUID dokument) {
        return jdbc.sql("""
                        select nr, drehung, unsicher, text, woerter from seite
                         where dokument_id = :dokument and nr <= :seiten and %s
                         order by nr
                        """.formatted(AUF_PAPIER))
                .param("dokument", dokument)
                .param("merkmal", Papierformular.MERKMAL)
                .param("seiten", Papierformular.SEITEN_HOECHSTENS)
                .query((satz, zeile) -> Formularblatt.von(
                        satz.getInt("nr"),
                        satz.getInt("drehung"),
                        satz.getBoolean("unsicher"),
                        satz.getString("text"),
                        woerter(satz.getString("woerter"))))
                .list();
    }

    private List<Wortlage> woerter(@Nullable String gespeichert) {
        return gespeichert == null
                ? List.of()
                : Arrays.stream(json.readValue(gespeichert, int[][].class))
                        .map(w -> new Wortlage(w[0], w[1], w[2], w[3], w[4], w[5], w[6]))
                        .toList();
    }

    private List<Integer> drehungen(UUID dokument) {
        return jdbc.sql("select drehung from seite where dokument_id = ? order by nr")
                .param(dokument)
                .query(Integer.class)
                .list();
    }

    /**
     * Eine gefüllte Kopie. Das Original bleibt, wie es ist.
     *
     * @param datei Prüfsumme der Datei, zu der die Nummern der Felder gehören
     * @param ohneFelder siehe {@link Formularinhalt#ohneFelder}
     * @throws NichtGefunden wenn das Dokument inzwischen eine andere hat
     */
    public Kopie fuelle(UUID dokument, Pruefsumme datei, boolean ohneFelder, List<Feldeintrag> eintraege)
            throws IOException, InterruptedException {
        Text gehtNicht = Text.von("formular.fehler.nichtZuFuellen");
        List<Integer> drehungen = ohneFelder ? drehungen(dokument) : null;
        return sofortarbeit.mit(dokument, gehtNicht, (kopie, original) -> {
            pruefe(original, datei);
            byte[] gefuellt = leseprozesse.fuelleFormular(kopie, original.name(), drehungen, eintraege);
            if (gefuellt.length == 0) {
                throw Sofortarbeit.gehtNicht(gehtNicht);
            }
            String endung = ohneFelder ? ".pdf" : "$1";
            boolean unterschrieben = eintraege.stream().anyMatch(eintrag -> eintrag.bild() != null);
            String zusatz = unterschrieben ? " unterschrieben" : " ausgefüllt";
            return new Kopie(
                    ENDUNG.matcher(original.name()).replaceFirst(zusatz + endung),
                    ohneFelder ? Formularleser.PDF : null,
                    gefuellt);
        });
    }

    /**
     * Eine Seite der gefüllten Kopie als JPEG, genauso gedreht wie beim Original.
     *
     * @param ohneFelder siehe {@link Formularinhalt#ohneFelder}
     * @param nr beginnt bei 1
     * @throws NichtGefunden wenn es die Seite nicht gibt, das Dokument inzwischen eine andere Datei hat oder es zu dem
     *     Format keine Bilder gibt
     */
    public byte[] zeige(UUID dokument, Pruefsumme datei, boolean ohneFelder, List<Feldeintrag> eintraege, int nr)
            throws IOException, InterruptedException {
        int drehung = jdbc.sql("""
                        select drehung from seite s
                         where dokument_id = :dokument and nr = :nr and (:ohneFelder or exists (
                           select from datei f where f.dokument_id = s.dokument_id and f.mime = 'application/pdf'))
                        """)
                .param("ohneFelder", ohneFelder)
                .param("dokument", dokument)
                .param("nr", nr)
                .query(Integer.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
        Text gehtNicht = Text.von("dokument.fehler.seiteNichtZuZeigen");
        List<Integer> drehungen = ohneFelder ? drehungen(dokument) : null;
        return sofortarbeit.mit(dokument, gehtNicht, (kopie, original) -> {
            pruefe(original, datei);
            byte[] jpeg = leseprozesse.zeigeFormular(kopie, original.name(), drehungen, eintraege, nr, drehung);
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
