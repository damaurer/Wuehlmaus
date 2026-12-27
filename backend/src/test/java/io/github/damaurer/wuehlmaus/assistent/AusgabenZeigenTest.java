package io.github.damaurer.wuehlmaus.assistent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Auskunft;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Kontosumme;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Kontouebersicht;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobuchung;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

class AusgabenZeigenTest {

    private static final UUID ICH = UUID.randomUUID();
    private static final Kontouebersicht NICHTS = new Kontouebersicht(null, null, List.of(), List.of(), 0, List.of());

    private final Kontobewegungen kontobewegungen = mock();
    private final AusgabenZeigen funktion = new AusgabenZeigen(
            kontobewegungen, Clock.fixed(Instant.parse("2026-03-15T12:00:00Z"), ZoneId.of("Europe/Berlin")));

    @ParameterizedTest
    @CsvSource(nullValues = "-", textBlock = """
            Was habe ich 2025 an die Stadtwerke gezahlt?,                       Stadtwerke,      2025-01-01, 2025-12-31
            Wieviel hab ich bei Muster & Söhne bezahlt,                         Muster & Söhne,  -,          -
            Wie viel Geld habe ich an unsere Hausverwaltung dieses Jahr überwiesen?, Hausverwaltung, 2026-01-01, 2026-12-31
            Was habe ich letztes Jahr insgesamt an den Verein ausgegeben?,      Verein,          2025-01-01, 2025-12-31
            Was habe ich im Februar an die Stadtwerke gezahlt?,                 Stadtwerke,      2026-02-01, 2026-02-28
            Was habe ich im November an die Stadtwerke gezahlt?,                Stadtwerke,      2025-11-01, 2025-11-30
            Was habe ich im März 2024 an die Stadtwerke gezahlt?,               Stadtwerke,      2024-03-01, 2024-03-31
            Was habe ich letzten Monat bei der Bahn ausgegeben?,                Bahn,            2026-02-01, 2026-02-28
            """)
    void verstehtWerUndWann(String frage, String wer, LocalDate von, LocalDate bis) {
        when(kontobewegungen.uebersicht(any(), any(), any(), any(), any())).thenReturn(NICHTS);

        assertThat(funktion.lies(auftrag(frage))).isNull();

        ArgumentCaptor<String> gesucht = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<LocalDate> tage = ArgumentCaptor.forClass(LocalDate.class);
        Mockito.verify(kontobewegungen).uebersicht(any(), any(), gesucht.capture(), tage.capture(), tage.capture());
        assertThat(gesucht.getValue()).isEqualTo(wer);
        assertThat(tage.getAllValues()).containsExactly(von, bis);
    }

    @Test
    void nenntSummeNamenUndWieWeitDieExporteReichen() {
        when(kontobewegungen.uebersicht(any(), any(), any(), any(), any()))
                .thenReturn(new Kontouebersicht(
                        LocalDate.of(2025, 1, 2),
                        LocalDate.of(2025, 12, 30),
                        List.of(),
                        List.of(new Kontosumme("EUR", new BigDecimal("1020.00"), 12, new BigDecimal("35.50"), 1)),
                        13,
                        List.of(buchung("-85.00", "Stadtwerke Musterstadt"), buchung("35.50", "Stadtwerke Kasse"))));

        Auskunft auskunft = funktion.lies(auftrag("Was habe ich 2025 an die Stadtwerke gezahlt?"));

        assertThat(Deutsch.von(auskunft.text())).isEqualTo("""
                        1.020,00 € in 12 Zahlungen vom 01.01.2025 bis zum 31.12.2025, laut deinen Kontoexporten. Gezahlt an:

                        Stadtwerke Musterstadt

                        Von dort kamen auch 35,50 € zurück. Das ist nicht abgezogen.

                        Die Kontoexporte reichen vom 02.01.2025 bis zum 30.12.2025.""");
        assertThat(auskunft.sprung()).isEqualTo(Sprungziel.KONTOBEWEGUNGEN);
    }

    @Test
    void werWirSchreibtMeintAlleKonten() {
        ArgumentCaptor<Vorfilter> vorfilter = ArgumentCaptor.forClass(Vorfilter.class);
        when(kontobewegungen.uebersicht(any(), vorfilter.capture(), any(), any(), any()))
                .thenReturn(NICHTS);

        funktion.lies(auftrag("Was haben wir an die Stadtwerke gezahlt?"));
        funktion.lies(auftrag("Was habe ich an die Stadtwerke gezahlt?"));

        assertThat(vorfilter.getAllValues()).containsExactly(Vorfilter.ALLE, Vorfilter.von(ICH));
    }

    private static Kontobuchung buchung(String betrag, String name) {
        return new Kontobuchung(
                UUID.randomUUID(), LocalDate.of(2025, 5, 1), new BigDecimal(betrag), "EUR", name, "", "");
    }

    private static Auftrag auftrag(String frage) {
        return Auftrag.aus(ICH, frage, null, List.of());
    }
}
