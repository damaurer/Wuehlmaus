package io.github.damaurer.wuehlmaus.mitteilungen;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Geldbewegung;
import io.github.damaurer.wuehlmaus.mitteilungen.Zahlungsreihen.Reihe;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ZahlungsreihenTest {

    private static final LocalDate HEUTE = LocalDate.of(2026, 12, 27);
    private static final String KONTO = "DE89370400440532013000";
    private static final String SPARKONTO = "DE02120300000000202051";

    private final List<Geldbewegung> bewegungen = new ArrayList<>();

    @BeforeEach
    void bisGestern() {
        zahle("Frischemarkt", "-31.17", "Einkauf", HEUTE.minusDays(1));
    }

    @Test
    void findetMonatlicheVierteljaehrlicheUndJaehrliche() {
        monatlich("Buschfunk", "-39.95", 3);
        for (int i = 0; i < 2; i++) {
            zahle("Rundfunk", "-55.08", "", HEUTE.minusMonths(3L * i + 1));
            zahle("Verein", "-60.00", "", HEUTE.minusMonths(12L * i + 2));
        }
        monatlich("Grabowerk", "3172.29", 3);
        assertThat(sichere()).containsExactlyInAnyOrder("Buschfunk", "Rundfunk", "Verein", "Grabowerk");
        assertThat(finde()).filteredOn(Reihe::eingang).extracting(Reihe::name).containsExactly("Grabowerk");
    }

    @Test
    void derBetragDarfSchwanken() {
        for (int i = 0; i < 3; i++) {
            zahle("Mobilfunk", "-" + (20 + i) + ".10", "", HEUTE.minusMonths(i).minusDays(3));
        }
        assertThat(sichere()).containsExactly("Mobilfunk");
    }

    /** Ein Export über zwölf Monate zeigt einen Jahresbeitrag nur einmal. */
    @Test
    void einEinzelnerBeitragIstEineVermutung() {
        zahle("Kegelclub", "-42.00", "Mitgliedsbeitrag 2026", HEUTE.minusMonths(7));
        zahle("Möbelhaus", "-420.00", "Rechnung 17", HEUTE.minusMonths(7));
        assertThat(finde()).singleElement().satisfies(reihe -> {
            assertThat(reihe.name()).isEqualTo("Kegelclub");
            assertThat(reihe.sicher()).isFalse();
        });
    }

    @Test
    void eigeneKontenBargeldUndEinkaeufeZaehlenNicht() {
        for (int i = 0; i < 4; i++) {
            LocalDate tag = HEUTE.minusMonths(i).minusDays(2);
            bewegungen.add(new Geldbewegung(KONTO, tag, new BigDecimal("-100"), "EUR", "Sparen", SPARKONTO, ""));
            zahle("Erika Beispiel", "-50.00", "Taschengeld", tag);
            zahle("Geldautomat Markt", "-200.00", "", tag);
        }
        bewegungen.add(new Geldbewegung(SPARKONTO, HEUTE, new BigDecimal("100"), "EUR", "Erika Beispiel", KONTO, ""));
        for (int tag : new int[] {4, 9, 23, 31, 52, 71}) {
            zahle("Frischemarkt", "-" + tag + ".20", "Einkauf", HEUTE.minusDays(tag));
        }
        assertThat(sichere()).isEmpty();
    }

    @Test
    void wasLaengerAusbleibtLaeuftNichtMehr() {
        for (int i = 5; i < 10; i++) {
            zahle("Altes Studio", "-29.90", "", HEUTE.minusMonths(i));
        }
        assertThat(finde()).isEmpty();
    }

    @Test
    void ohneNamenZaehltDerVerwendungszweck() {
        for (int i = 0; i < 3; i++) {
            zahle(
                    "",
                    "-12.00",
                    "Lastschrift Hamsterfit 00" + i,
                    HEUTE.minusMonths(i).minusDays(1));
        }
        assertThat(finde()).extracting(Reihe::name).containsExactly("Lastschrift Hamsterfit");
    }

    private List<Reihe> finde() {
        return Zahlungsreihen.finde(bewegungen, Set.of("erikabeispiel"), HEUTE);
    }

    private List<String> sichere() {
        return finde().stream().filter(Reihe::sicher).map(Reihe::name).toList();
    }

    private void monatlich(String name, String betrag, int anzahl) {
        for (int i = 0; i < anzahl; i++) {
            zahle(name, betrag, "", HEUTE.minusMonths(i).minusDays(5));
        }
    }

    private void zahle(String name, String betrag, String zweck, LocalDate tag) {
        bewegungen.add(new Geldbewegung(KONTO, tag, new BigDecimal(betrag), "EUR", name, "", zweck));
    }
}
