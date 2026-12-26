package io.github.damaurer.wuehlmaus.stammdaten;

import static java.util.Comparator.comparing;
import static java.util.Comparator.nullsLast;
import static java.util.Comparator.reverseOrder;
import static java.util.stream.Collectors.toSet;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.fakten.Faktart;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Auskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Faktangabe;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Gesucht;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Pruefstand;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten.Eintrag;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten.Herkunft;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten.Neu;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten.Reihe;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Vergleicht die eigenen Angaben mit denen aus Dokumenten. Gespeichert ist davon nichts, nur was die Person abgelehnt
 * hat. Übernommen wird ein Wert erst, wenn sie zustimmt.
 */
@Component
class Angabenvorschlaege {

    /** So viele Buchstaben darf die Texterkennung in einer Anschrift verlesen haben. */
    private static final int VERLESEN_HOECHSTENS = 2;

    /**
     * @param bisher was die Person bisher angegeben hat, fehlt beim ersten Mal
     * @param fakt daran erkennt das Backend, ob es noch derselbe Vorschlag ist
     * @param ungeprueft von einem Bild abgelesen
     * @param seite dort steht der Wert, von {@code anfang} bis {@code ende}
     */
    record Angabenvorschlag(
            Stammdatenart art,
            String wert,
            @Nullable String bisher,
            @Nullable LocalDate gueltigAb,
            @Nullable LocalDate gueltigBis,
            boolean ungeprueft,
            UUID fakt,
            Dokument dokument,
            int seite,
            int anfang,
            int ende) {}

    private record Abgelehntes(Stammdatenart art, String vergleichswert) {}

    private final Stammdaten stammdaten;
    private final Faktenauskunft fakten;
    private final JdbcClient jdbc;
    private final Clock uhr;

    Angabenvorschlaege(Stammdaten stammdaten, Faktenauskunft fakten, JdbcClient jdbc, Clock uhr) {
        this.stammdaten = stammdaten;
        this.fakten = fakten;
        this.jdbc = jdbc;
        this.uhr = uhr;
    }

    /** Je Art höchstens einer. */
    List<Angabenvorschlag> liste(UUID ich) {
        Map<Stammdatenart, Reihe> reihen = stammdaten.reihen(ich);
        Set<Abgelehntes> abgelehnt = Set.copyOf(
                jdbc.sql("select upper(art) as art, vergleichswert from stammdatum_abgelehnt where person_id = ?")
                        .param(ich)
                        .query(Abgelehntes.class)
                        .list());
        return Arrays.stream(Stammdatenart.values())
                .filter(Stammdatenart::ausDokumenten)
                .flatMap(art -> vorschlag(ich, art, reihen.getOrDefault(art, Reihe.LEER), abgelehnt).stream())
                .toList();
    }

    /**
     * Übernimmt den Vorschlag oder lehnt ihn ab. Abgelehntes schlägt die App nicht noch einmal vor.
     *
     * @param fakt aus dem Vorschlag, den die Person gerade sieht
     */
    @Transactional
    void entscheide(UUID ich, Stammdatenart art, UUID fakt, boolean uebernehmen) {
        Angabenvorschlag vorschlag = liste(ich).stream()
                .filter(einer -> einer.art() == art && einer.fakt().equals(fakt))
                .findFirst()
                .orElseThrow(() -> new Abgelehnt(HttpStatus.CONFLICT, Text.von("stammdaten.fehler.veraltet")));
        if (uebernehmen) {
            stammdaten.speichere(
                    ich,
                    new Neu(
                            UUID.randomUUID(),
                            art,
                            vorschlag.wert(),
                            vorschlag.gueltigAb(),
                            vorschlag.gueltigBis(),
                            Herkunft.DOKUMENT,
                            vorschlag.dokument().id()));
        } else {
            jdbc.sql("""
                            insert into stammdatum_abgelehnt (person_id, art, vergleichswert, dokument_id)
                            values (?, ?, ?, ?) on conflict do nothing
                            """)
                    .params(
                            ich,
                            art.gespeichert(),
                            art.vergleichswert(vorschlag.wert()),
                            vorschlag.dokument().id())
                    .update();
        }
    }

    /** Der neueste Wert aus den Dokumenten, wenn er neuer ist als der, den die Person angegeben hat. */
    private Optional<Angabenvorschlag> vorschlag(UUID ich, Stammdatenart art, Reihe reihe, Set<Abgelehntes> abgelehnt) {
        Eintrag aktuell = reihe.aktuell();
        // Manche schreiben noch lange an die alte Anschrift. Das macht sie nicht wieder zur neuen.
        Set<String> fruehere =
                reihe.fruehere().stream().map(Eintrag::vergleichswert).collect(toSet());
        for (Fund fund : funde(ich, art)) {
            Faktangabe angabe = fund.angabe();
            String wert;
            String vergleichswert;
            try {
                wert = art.bereinige(angabe.wert());
                vergleichswert = art.vergleichswert(wert);
            } catch (Abgelehnt e) {
                // Sieht nicht so aus, wie eine solche Angabe aussehen muss.
                continue;
            }
            if (Stream.concat(Stream.ofNullable(aktuell), reihe.kuenftige().stream())
                    .anyMatch(eintrag -> istDerselbe(eintrag.vergleichswert(), vergleichswert, angabe))) {
                return Optional.empty();
            }
            if (abgelehnt.contains(new Abgelehntes(art, vergleichswert)) || fruehere.contains(vergleichswert)) {
                continue;
            }
            if (aktuell != null && (angabe.giltAb() == null || !angabe.giltAb().isAfter(aktuell.stand()))) {
                return Optional.empty();
            }
            return Optional.of(new Angabenvorschlag(
                    art,
                    wert,
                    aktuell == null ? null : aktuell.wert(),
                    art.bleibtGleich() ? null : angabe.giltAb(),
                    art.bleibtGleich() ? null : angabe.gueltigBis(),
                    angabe.pruefung() == Pruefstand.OFFEN,
                    angabe.id(),
                    fund.dokument(),
                    angabe.seite(),
                    angabe.anfang(),
                    angabe.ende()));
        }
        return Optional.empty();
    }

    /** Was heute gelten könnte, das neueste zuerst. */
    private List<Fund> funde(UUID ich, Stammdatenart art) {
        List<@Nullable String> bezeichnungen = new ArrayList<>(art.bezeichnungen());
        if (bezeichnungen.isEmpty()) {
            bezeichnungen.add(null);
        }
        LocalDate heute = LocalDate.now(uhr);
        Set<UUID> schonDa = new HashSet<>();
        return bezeichnungen.stream()
                .map(bezeichnung -> fakten.schlageNach(
                        ich, new Gesucht(art.faktart(), bezeichnung, Set.of(ich), art.auchGemeinsam())))
                .flatMap(
                        (Auskunft auskunft) -> Stream.concat(auskunft.aktuelle().stream(), auskunft.weitere().stream()))
                .filter(fund -> schonDa.add(fund.angabe().id()))
                .filter(fund -> {
                    Faktangabe angabe = fund.angabe();
                    return (angabe.giltAb() == null || !angabe.giltAb().isAfter(heute))
                            && (angabe.gueltigBis() == null
                                    || !angabe.gueltigBis().isBefore(heute));
                })
                .sorted(comparing(fund -> fund.angabe().giltAb(), nullsLast(reverseOrder())))
                .toList();
    }

    /** Auf Scans steht dieselbe Anschrift jedes Mal ein wenig anders. */
    private static boolean istDerselbe(String bekannt, String gelesen, Faktangabe angabe) {
        return bekannt.equals(gelesen)
                || angabe.art() == Faktart.ANSCHRIFT
                        && angabe.pruefung() == Pruefstand.OFFEN
                        && Objects.equals(bekannt.replaceAll("\\D+", " "), gelesen.replaceAll("\\D+", " "))
                        && abstand(bekannt, gelesen) <= VERLESEN_HOECHSTENS;
    }

    /** Wie viele Buchstaben sich unterscheiden (Levenshtein). */
    private static int abstand(String a, String b) {
        int[] vorige = new int[b.length() + 1];
        Arrays.setAll(vorige, i -> i);
        for (int i = 1; i <= a.length(); i++) {
            int[] zeile = new int[b.length() + 1];
            zeile[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int ersetzt = vorige[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1);
                zeile[j] = Math.min(ersetzt, Math.min(vorige[j], zeile[j - 1]) + 1);
            }
            vorige = zeile;
        }
        return vorige[b.length()];
    }
}
