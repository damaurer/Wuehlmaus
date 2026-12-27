package io.github.damaurer.wuehlmaus.vertraege;

import static java.util.stream.Collectors.toSet;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe;
import io.github.damaurer.wuehlmaus.vertraege.Quelldokument.Stand;
import io.github.damaurer.wuehlmaus.vertraege.Quelldokument.Stelle;
import io.github.damaurer.wuehlmaus.vertraege.Quelldokument.Zuordnung;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class BuendelungTest {

    private static final String KOSTEN = "KOSTEN 39.95 MONAT";

    @Test
    void dieselbeVertragsnummerGehoertZusammen() {
        assertThat(buendle(
                        dokument("Vertrag", "Vertrag", "Netz", "NUMMER A1", KOSTEN),
                        dokument("Rechnung", "Rechnung", "Netz", "NUMMER A1", KOSTEN),
                        dokument("Preiserhöhung", "Brief", null, "NUMMER A1"),
                        dokument("Anderer", "Rechnung", "Netz", "NUMMER B2", KOSTEN)))
                .containsExactlyInAnyOrder(Set.of("Vertrag", "Rechnung", "Preiserhöhung"), Set.of("Anderer"));
    }

    @Test
    void dieKundennummerZaehltNurBeimSelbenAbsender() {
        assertThat(buendle(
                        dokument("Rechnung 1", "Rechnung", "Netz", "KUNDE 77", KOSTEN),
                        dokument("Rechnung 2", "Rechnung", "Netz", "KUNDE 77", KOSTEN),
                        dokument("Strom", "Rechnung", "Strom", "KUNDE 77", KOSTEN)))
                .containsExactlyInAnyOrder(Set.of("Rechnung 1", "Rechnung 2"), Set.of("Strom"));
    }

    @Test
    void beiMehrerenVertraegenMitDerselbenFirmaRaetSieNicht() {
        assertThat(buendle(
                        dokument("Handy", "Vertrag", "Netz", "KUNDE 77", KOSTEN),
                        dokument("Internet", "Vertrag", "Netz", "KUNDE 77", KOSTEN),
                        dokument("Rechnung", "Rechnung", "Netz", "KUNDE 77", KOSTEN)))
                .containsExactlyInAnyOrder(Set.of("Handy"), Set.of("Internet"));
    }

    @Test
    void einBriefMitDerKundennummerKommtZumEinzigenVertrag() {
        assertThat(buendle(
                        dokument("Vertrag", "Vertrag", "Netz", "NUMMER A1", "KUNDE 77", KOSTEN),
                        dokument("Bestätigung", "Brief", "Netz", "KUNDE 77", "ENDE 2026-07-31")))
                .containsExactly(Set.of("Vertrag", "Bestätigung"));
        assertThat(buendle(
                        dokument("Vertrag", "Vertrag", "Netz", "NUMMER A1", "KUNDE 77", KOSTEN),
                        dokument("Zweiter", "Vertrag", "Netz", "NUMMER B2", "KUNDE 77", KOSTEN),
                        dokument("Bestätigung", "Brief", "Netz", "KUNDE 77", "ENDE 2026-07-31")))
                .containsExactlyInAnyOrder(Set.of("Vertrag"), Set.of("Zweiter"));
    }

    @Test
    void nichtAllesIstEinVertrag() {
        assertThat(buendle(
                        dokument("Kaufvertrag Fahrrad", "Vertrag", "Rad"),
                        dokument("Gehalt", "Lohnabrechnung", "Firma", "NUMMER 5", KOSTEN),
                        dokument("Grundsteuer", "Bescheid", "Stadt", "KUNDE 5", KOSTEN),
                        dokument("Einmalige Rechnung", "Rechnung", "Laden", "KUNDE 5"),
                        dokument("Ohne Nummer", "Rechnung", "Laden", KOSTEN),
                        dokument("Kauf mit Raten", "Vertrag", "Bank", KOSTEN)))
                .containsExactly(Set.of("Kauf mit Raten"));
    }

    @Test
    void wasEinMenschFestlegtGehtVor() {
        assertThat(buendle(
                        dokument("Vertrag", "Vertrag", "Netz", "NUMMER A1", KOSTEN),
                        mit(dokument("Werbung", "Brief", "Netz", "NUMMER A1"), Zuordnung.KEINER, null),
                        mit(dokument("Eigener", "Brief", "Netz", "NUMMER A1"), Zuordnung.EIGENER, null),
                        mit(dokument("Anhang vom Anhang", null, null), Zuordnung.MIT, "Anhang"),
                        mit(dokument("Anhang", null, null), Zuordnung.MIT, "Vertrag")))
                .containsExactlyInAnyOrder(Set.of("Vertrag", "Anhang", "Anhang vom Anhang"), Set.of("Eigener"));
    }

    @Test
    void fehltDasAndereDokumentStehtEinVertragWiederFuerSich() {
        assertThat(buendle(
                        mit(dokument("Vertrag", "Vertrag", "Netz", KOSTEN), Zuordnung.MIT, "Unsichtbar"),
                        mit(dokument("Brief", "Brief", "Netz"), Zuordnung.MIT, null)))
                .containsExactly(Set.of("Vertrag"));
    }

    private static Set<Set<String>> buendle(Quelldokument... dokumente) {
        return Buendelung.buendle(Arrays.asList(dokumente)).stream()
                .map(buendel -> buendel.stream().map(Quelldokument::titel).collect(toSet()))
                .collect(toSet());
    }

    private static Quelldokument dokument(
            String titel, @Nullable String art, @Nullable String absender, String... angaben) {
        return new Quelldokument(
                id(titel),
                titel,
                art,
                absender == null ? null : id(absender),
                null,
                Stand.LEER,
                Arrays.stream(angaben)
                        .map(angabe -> new Stelle(Vertragsangabe.aus(angabe), false, 1, 0, 1))
                        .toList());
    }

    private static Quelldokument mit(Quelldokument dokument, Zuordnung zuordnung, @Nullable String anderes) {
        return new Quelldokument(
                dokument.id(),
                dokument.titel(),
                dokument.art(),
                dokument.absender(),
                dokument.datum(),
                new Stand(zuordnung, anderes == null ? null : id(anderes), null, null, false),
                dokument.stellen());
    }

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }
}
