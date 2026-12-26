package io.github.damaurer.wuehlmaus.zahlungen;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.zahlungen.Kontovergleich.Art;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Vergleicht das Konto auf einer Rechnung mit denen aus anderen Dokumenten desselben Absenders. Betrüger ändern gern nur
 * die IBAN. Was früher war, entscheidet die Nummer des Dokuments: Ein Datum kann ein Fälscher selbst wählen.
 */
@Component
class Kontenvergleich {

    /** „Stadtwerke Musterstadt“ und „Stadtwerke Musterstadt GmbH“ sind derselbe Absender. */
    private static final String NAME = """
            regexp_replace(regexp_replace(lower(%s),
              '\\m(gmbh|mbh|ggmbh|ag|se|kg|kgaa|ohg|gbr|ug|haftungsbeschränkt|co|eg|ev|e\\. ?v|e\\. ?k|ek)\\M\\.?', '', 'g'),
              '[^[:alnum:]]', '', 'g')
            """;

    private record Zeile(UUID dokument, String iban, boolean bestaetigt) {}

    private record Bekannt(Dokument dokument, String iban, boolean bestaetigt) {}

    private final JdbcClient jdbc;
    private final Dokumente dokumente;

    Kontenvergleich(JdbcClient jdbc, Dokumente dokumente) {
        this.jdbc = jdbc;
        this.dokumente = dokumente;
    }

    /**
     * Nur anhand von Dokumenten, die die Person sehen darf.
     *
     * @param empfaenger leer, wenn er nicht feststeht
     */
    Kontovergleich vergleiche(UUID ich, Dokument dokument, String empfaenger, String iban) {
        if (dokument.absender() == null && empfaenger.isEmpty()) {
            return new Kontovergleich(Art.OHNE_ABSENDER, null, null);
        }
        List<Bekannt> andere = andere(ich, dokument, empfaenger);
        List<Bekannt> gleiche =
                andere.stream().filter(eines -> eines.iban().equals(iban)).toList();
        if (gleiche.stream().anyMatch(Bekannt::bestaetigt)) {
            return new Kontovergleich(Art.BEKANNT, null, null);
        }
        long zuerst = gleiche.stream()
                .mapToLong(eines -> eines.dokument().nummer())
                .min()
                .orElse(Long.MAX_VALUE);
        // Tauchte das Konto erst nach einem anderen auf, bleibt es verdächtig, bis es jemand bestätigt. Sonst genügte
        // einem Betrüger eine zweite Rechnung. Was erst später kam, macht dieses Konto nur verdächtig, wenn dort jemand
        // nachgefragt hat und es hier das einzige Dokument damit ist.
        Bekannt frueher = andere.stream()
                .filter(eines -> !eines.iban().equals(iban))
                .filter(eines -> eines.dokument().nummer() < Math.min(zuerst, dokument.nummer())
                        || gleiche.isEmpty() && eines.bestaetigt())
                .max(Comparator.comparing(Bekannt::bestaetigt)
                        .thenComparing(eines -> eines.dokument().nummer()))
                .orElse(null);
        return frueher != null
                ? new Kontovergleich(Art.ABWEICHEND, frueher.iban(), frueher.dokument())
                : new Kontovergleich(gleiche.isEmpty() ? Art.ERSTES : Art.BEKANNT, null, null);
    }

    /**
     * Den Absender kennt die App oft erst durch das LLM. Bei E-Rechnungen und bestätigten Zahlungen steht schon vorher
     * fest, wer das Geld bekommt.
     */
    private List<Bekannt> andere(UUID ich, Dokument dokument, String empfaenger) {
        List<Zeile> zeilen = jdbc.sql("""
                        with beteiligt as (
                          select d.id as dokument, %s as name from dokument d join absender a on a.id = d.absender_id
                          union
                          select e.dokument_id, %s from erechnung e, jsonb_array_elements(e.angaben) angabe
                           where angabe ->> 'feld' = 'AUSSTELLER'
                          union
                          select dokument_id, %s from zahlungsangabe),
                        gesucht as (
                          select name from beteiligt where dokument = :dokument union select %s),
                        weiteres as (
                          select dokument from beteiligt
                           where dokument <> :dokument and name in (select name from gesucht where name <> ''))
                        select dokument_id as dokument, vergleichswert as iban, false as bestaetigt from fakt_geltung
                         where dokument_id in (select dokument from weiteres)
                           and art = 'iban' and pruefung <> 'offen' and fremd is distinct from false
                        union
                        select dokument_id, iban, true from zahlungsangabe
                         where dokument_id in (select dokument from weiteres)
                        """.formatted(
                                NAME.formatted("a.name"),
                                NAME.formatted("angabe ->> 'wert'"),
                                NAME.formatted("empfaenger"),
                                NAME.formatted("cast(:empfaenger as text)")))
                .param("empfaenger", empfaenger)
                .param("dokument", dokument.id())
                .query(Zeile.class)
                .list();
        // Der Zeilenschutz lässt nichts anderes durch. Er soll aber nur das zweite Netz sein.
        Map<UUID, Dokument> sichtbar =
                dokumente
                        .finde(
                                ich,
                                zeilen.stream().map(Zeile::dokument).distinct().toList())
                        .stream()
                        .collect(Collectors.toMap(Dokument::id, Function.identity()));
        return zeilen.stream()
                .filter(zeile -> sichtbar.containsKey(zeile.dokument()))
                .map(zeile -> new Bekannt(sichtbar.get(zeile.dokument()), zeile.iban(), zeile.bestaetigt()))
                .toList();
    }
}
