package io.github.damaurer.wuehlmaus.schreiben;

import io.github.damaurer.wuehlmaus.dokumente.Absendernamen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.einordnung.KiAnweisungen;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Sucht in den Dokumenten eines Absenders seine Anschrift. Sie zählt nur, wenn sein Name direkt davorsteht. Sonst wäre es
 * vielleicht die der Person, an die der Brief ging.
 */
@Component
class Firmenanschriften {

    /** @param anschrift Straße und Ort in zwei Zeilen */
    record Anschriftenfund(String anschrift, Dokument dokument, int seite, int anfang, int ende) {}

    record Stelle(String anschrift, int anfang, int ende) {}

    /** Die neuesten genügen. */
    private static final int DOKUMENTE_HOECHSTENS = 30;

    /** Weiter hinten steht keine Anschrift mehr, die nicht auch vorn steht. */
    private static final int SEITEN_HOECHSTENS = 5;

    /** Jeder Teil hat eine feste Höchstlänge, sonst rechnet es bei langen Texten ewig. */
    private static final Pattern ANSCHRIFT = Pattern.compile(
            "(?<strasse>\\p{Lu}[\\p{L}\\d.' -]{2,50}? \\d{1,4}(?: ?[a-zA-Z])?(?: ?[-/+] ?\\d{1,4}(?: ?[a-zA-Z])?)?"
                    + "|Postfach \\d[\\d ]{1,12}\\d)"
                    + "\\s{0,5}[·•|,;–-]?\\s{0,5}"
                    + "(?:D ?- ?)?(?<ort>\\d{5} \\p{Lu}[\\p{L}./-]{1,40}"
                    + "(?: (?!(?:Tel|Fax|Mobil|E-?Mail|Internet|Web|USt|Deutschland|Seite|Datum|Kunde|Ihr|Unser|Vertrag)[\\p{L}]{0,20})"
                    + "(?:am|an der|an dem|im|in der|ob der|bei|vor der|\\p{Lu}[\\p{L}-]{1,30})(?=[ \\n·•|,;.]|$)){0,3})");

    /** So weit davor kann der Name stehen, auch auf zwei Zeilen. */
    private static final int DAVOR = 160;

    /** Darf zwischen Name und Straße eine eigene Zeile haben. */
    private static final Pattern ABTEILUNG = Pattern.compile(
            "(?iU)[^\\n]{0,60}(?:service|abteilung|betreuung|zentrale|verwaltung|center|buchhaltung)[^\\n]{0,40}");

    private static final Pattern RECHTSFORM = Pattern.compile(
            "(?iU)\\b(?:gmbh|mbh|ggmbh|ag|se|kg|kgaa|ohg|gbr|ug|haftungsbeschränkt|co|eg|ev|e\\. ?v|e\\. ?k|ek)\\b\\.?");

    private static final Pattern TRENNER = Pattern.compile("[\\s·•|,;:–-]{1,20}$");

    private final JdbcClient jdbc;
    private final Dokumente dokumente;

    Firmenanschriften(JdbcClient jdbc, Dokumente dokumente) {
        this.jdbc = jdbc;
        this.dokumente = dokumente;
    }

    /**
     * Aus dem neuesten Dokument, in dem eine steht. Firmen ziehen um. Läuft mit {@code Zugriff.alsPerson}.
     *
     * @param absender wie er am Dokument steht
     */
    Optional<Anschriftenfund> finde(UUID ich, String absender) {
        List<UUID> ids = jdbc.sql("""
                        select d.id from dokument d join absender a on a.id = d.absender_id
                         where %s = %s and %s <> '' and d.geloescht_am is null
                         order by d.datum desc nulls last, d.nummer desc limit :hoechstens
                        """.formatted(
                                Absendernamen.vergleichbar("a.name"),
                                Absendernamen.vergleichbar("cast(:absender as text)"),
                                Absendernamen.vergleichbar("a.name")))
                .param("absender", absender)
                .param("hoechstens", DOKUMENTE_HOECHSTENS)
                .query(UUID.class)
                .list();
        if (ids.isEmpty()) {
            return Optional.empty();
        }
        // Der Zeilenschutz lässt nichts anderes durch. Er soll aber nur das zweite Netz sein.
        Map<UUID, Dokument> sichtbar =
                dokumente.finde(ich, ids).stream().collect(Collectors.toMap(Dokument::id, Function.identity()));
        List<Anschriftenfund> funde = new ArrayList<>();
        jdbc.sql("""
                        select s.dokument_id, s.nr, s.text from seite s
                         where s.dokument_id = any (:ids) and s.nr <= :seiten and s.text ~ '\\d{5}'
                         order by array_position(cast(:ids as uuid[]), s.dokument_id), s.nr
                        """)
                .param("ids", ids.toArray(UUID[]::new))
                .param("seiten", SEITEN_HOECHSTENS)
                .query(satz -> {
                    Dokument dokument = sichtbar.get(satz.getObject("dokument_id", UUID.class));
                    if (dokument != null && funde.isEmpty()) {
                        int seite = satz.getInt("nr");
                        in(KiAnweisungen.ueberdecke(satz.getString("text")), absender)
                                .ifPresent(stelle -> funde.add(new Anschriftenfund(
                                        stelle.anschrift(), dokument, seite, stelle.anfang(), stelle.ende())));
                    }
                });
        return funde.stream().findFirst();
    }

    static Optional<Stelle> in(String text, String absender) {
        String gesucht = vergleichbar(absender);
        if (gesucht.isEmpty()) {
            return Optional.empty();
        }
        Matcher treffer = ANSCHRIFT.matcher(text);
        int ab = 0;
        while (treffer.find(ab)) {
            String strasse = treffer.group("strasse");
            int anfang = treffer.start();
            // „Stadtwerke Musterstadt GmbH Energieweg 1“ steht manchmal ohne Trennung in einer Zeile.
            int name = endeDesNamens(strasse, gesucht);
            if (name > 0 || endetMit(text.substring(Math.max(0, anfang - DAVOR), anfang), gesucht)) {
                String ort = treffer.group("ort").replaceFirst("[.,/-]{1,5}$", "");
                return Optional.of(new Stelle(
                        strasse.substring(name).strip().replaceAll(" {2,}", " ") + "\n" + ort,
                        anfang + name,
                        treffer.start("ort") + ort.length()));
            }
            // Vielleicht beginnt die Straße erst weiter hinten in diesem Treffer.
            ab = anfang + 1;
        }
        return Optional.empty();
    }

    /** @return 0, wenn der Text nicht mit dem Namen beginnt */
    private static int endeDesNamens(String strasse, String gesucht) {
        for (int stelle = strasse.indexOf(' '); stelle > 0; stelle = strasse.indexOf(' ', stelle + 1)) {
            if (vergleichbar(strasse.substring(0, stelle)).equals(gesucht)) {
                Matcher form = RECHTSFORM.matcher(strasse).region(stelle + 1, strasse.length());
                int ende = stelle + 1;
                while (form.lookingAt()) {
                    ende = form.end();
                    while (ende < strasse.length() && strasse.charAt(ende) == ' ') {
                        ende++;
                    }
                    form.region(ende, strasse.length());
                }
                return ende;
            }
        }
        return 0;
    }

    private static boolean endetMit(String davor, String gesucht) {
        String name = ohneTrenner(davor);
        String letzte = name.substring(name.lastIndexOf('\n') + 1);
        if (ABTEILUNG.matcher(letzte).matches() && !vergleichbar(letzte).endsWith(gesucht)) {
            name = ohneTrenner(name.substring(0, name.length() - letzte.length()));
        }
        return vergleichbar(name).endsWith(gesucht);
    }

    private static String ohneTrenner(String text) {
        return TRENNER.matcher(text).replaceFirst("");
    }

    /** Wie {@link Absendernamen#vergleichbar}. */
    private static String vergleichbar(String name) {
        return RECHTSFORM
                .matcher(name)
                .replaceAll("")
                .toLowerCase(Locale.GERMAN)
                .replaceAll("[^\\p{L}\\d]", "");
    }
}
