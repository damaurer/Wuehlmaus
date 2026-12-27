package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.einordnung.Haushalt;
import io.github.damaurer.wuehlmaus.einordnung.Haushalt.Person;
import io.github.damaurer.wuehlmaus.fakten.Fakt.Zugehoerigkeit;
import io.github.damaurer.wuehlmaus.fakten.Pruefung.Ergebnis;
import io.github.damaurer.wuehlmaus.texte.ERechnung;
import io.github.damaurer.wuehlmaus.texte.ERechnung.Angabe;
import io.github.damaurer.wuehlmaus.texte.ERechnung.Feld;
import io.github.damaurer.wuehlmaus.texte.ERechnungen;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Macht aus den Daten einer E-Rechnung Fakten, ohne Muster und ohne LLM. Nur mit {@code Zugriff.alsDienst}. */
@Component
class Rechnungsfakten {

    /** Länger ist keine Nummer. Ein Fremder könnte aber alles hineinschreiben. */
    private static final int ZEICHEN_HOECHSTENS = 80;

    /** @param bezeichnung fehlt, wenn die Art schon alles sagt */
    private record Bedeutung(Faktart art, @Nullable String bezeichnung) {}

    private final ERechnungen rechnungen;
    private final JdbcClient jdbc;

    Rechnungsfakten(ERechnungen rechnungen, JdbcClient jdbc) {
        this.rechnungen = rechnungen;
        this.jdbc = jdbc;
    }

    /** Ohne Fakten, wenn das Dokument keine E-Rechnung ist. */
    Ergebnis zu(UUID dokument) {
        ERechnung rechnung = rechnungen.zu(dokument).orElse(null);
        if (rechnung == null) {
            return new Ergebnis(List.of(), Map.of());
        }
        Haushalt haushalt = new Haushalt(jdbc.sql("select id, name from person order by id")
                .query(Person.class)
                .list());
        return aus(rechnung, haushalt);
    }

    static Ergebnis aus(ERechnung rechnung, Haushalt haushalt) {
        List<Fakt> fakten = new ArrayList<>();
        Map<Fakt, Zugehoerigkeit> zugehoerigkeit = new LinkedHashMap<>();
        for (Angabe angabe : rechnung.angaben()) {
            Bedeutung bedeutung = bedeutung(angabe.feld(), rechnung.gutschrift());
            if (bedeutung == null || angabe.wert().length() > ZEICHEN_HOECHSTENS) {
                continue;
            }
            boolean nummer = bedeutung.art().istNummer();
            String vergleichswert = nummer ? Werte.zeichen(angabe.wert()) : angabe.vergleichswert();
            if (vergleichswert.isEmpty()) {
                continue;
            }
            Fakt fakt = new Fakt(
                    rechnung.seite(),
                    angabe.anfang(),
                    angabe.ende(),
                    bedeutung.art(),
                    bedeutung.bezeichnung(),
                    angabe.wert(),
                    vergleichswert,
                    null,
                    null);
            fakten.add(fakt);
            if (nummer) {
                inhaber(angabe.feld())
                        .map(feld -> rechnung.erste(feld).map(Angabe::wert).orElse(""))
                        .flatMap(name -> zugehoerigkeit(name, angabe.feld(), haushalt))
                        .ifPresent(wem -> zugehoerigkeit.put(fakt, wem));
            }
        }
        return new Ergebnis(fakten, zugehoerigkeit);
    }

    /** Die lesbare Ansicht braucht kein LLM, ihre Angaben stehen schon fest. */
    List<Seite> ohneAnsicht(UUID dokument, List<Seite> seiten) {
        int ansicht = rechnungen.zu(dokument).map(ERechnung::seite).orElse(0);
        return seiten.stream().filter(seite -> seite.nr() != ansicht).toList();
    }

    /** Steht ein Wert schon in den Daten, ist er dort richtig benannt. Das LLM nennt ihn oft etwas anders. */
    Ergebnis ohneBekanntes(UUID dokument, Ergebnis gelesen) {
        List<Fakt> bekannte = zu(dokument).fakten();
        return new Ergebnis(
                gelesen.fakten().stream()
                        .filter(fakt -> bekannte.stream()
                                .noneMatch(bekannt -> bekannt.vergleichswert().equals(fakt.vergleichswert())))
                        .toList(),
                gelesen.zugehoerigkeit());
    }

    private static @Nullable Bedeutung bedeutung(Feld feld, boolean gutschrift) {
        return switch (feld) {
            case AUSSTELLER, EMPFAENGER -> null;
            case RECHNUNGSNUMMER -> new Bedeutung(Faktart.NUMMER, "Rechnungsnummer");
            case RECHNUNGSDATUM -> new Bedeutung(Faktart.DATUM, "Rechnungsdatum");
            case ZAHLBETRAG -> new Bedeutung(Faktart.BETRAG, gutschrift ? "Gutschriftsbetrag" : "Zahlbetrag");
            case RECHNUNGSBETRAG -> new Bedeutung(Faktart.BETRAG, "Rechnungsbetrag");
            case NETTOBETRAG -> new Bedeutung(Faktart.BETRAG, "Betrag ohne Umsatzsteuer");
            case UMSATZSTEUER -> new Bedeutung(Faktart.BETRAG, "Umsatzsteuer");
            // Bei einer Gutschrift ist nichts zu tun.
            case FAELLIG -> new Bedeutung(gutschrift ? Faktart.DATUM : Faktart.FRIST, "Zahlbar bis");
            case ABBUCHUNG -> new Bedeutung(Faktart.DATUM, "Abbuchung am");
            case IBAN, IBAN_ABBUCHUNG -> new Bedeutung(Faktart.IBAN, null);
            case STEUERNUMMER -> new Bedeutung(Faktart.STEUERNUMMER, null);
            case VERWENDUNGSZWECK -> new Bedeutung(Faktart.NUMMER, "Verwendungszweck");
            case MANDATSREFERENZ -> new Bedeutung(Faktart.NUMMER, "Mandatsreferenz");
            case GLAEUBIGER_ID -> new Bedeutung(Faktart.NUMMER, "Gläubiger-Identifikationsnummer");
            case UMSATZSTEUER_ID -> new Bedeutung(Faktart.NUMMER, "Umsatzsteuer-Identifikationsnummer");
            case KUNDENNUMMER -> new Bedeutung(Faktart.NUMMER, "Kundennummer");
            case VERTRAGSNUMMER -> new Bedeutung(Faktart.NUMMER, "Vertragsnummer");
            case BESTELLNUMMER -> new Bedeutung(Faktart.NUMMER, "Bestellnummer");
            case ABRECHNUNGSOBJEKT -> new Bedeutung(Faktart.NUMMER, "Abrechnungsobjekt");
        };
    }

    /** Wessen Nummer es ist. Leer bei denen, die für die Besitzer des Dokuments gelten. */
    private static Optional<Feld> inhaber(Feld feld) {
        return switch (feld) {
            case IBAN, STEUERNUMMER, UMSATZSTEUER_ID, GLAEUBIGER_ID -> Optional.of(Feld.AUSSTELLER);
            case IBAN_ABBUCHUNG -> Optional.of(Feld.EMPFAENGER);
            default -> Optional.empty();
        };
    }

    /**
     * Wer selbst Rechnungen schreibt, ist der Aussteller. Dafür muss der ganze Name dastehen, denn Firmen tragen oft
     * Nachnamen. Vom Konto, das belastet wird, ist nur sicher, dass es der Person gehört, wenn sie allein der
     * Empfänger ist. In allen anderen Fällen bleibt es offen.
     */
    private static Optional<Zugehoerigkeit> zugehoerigkeit(String name, Feld feld, Haushalt haushalt) {
        List<Person> personen = haushalt.genannte(name);
        if (personen.isEmpty()) {
            return feld == Feld.IBAN_ABBUCHUNG ? Optional.empty() : Optional.of(new Zugehoerigkeit(true, null));
        }
        Person person = personen.getFirst();
        return personen.size() == 1 && (feld == Feld.IBAN_ABBUCHUNG || stehtGanzIn(name, person))
                ? Optional.of(new Zugehoerigkeit(false, person.id()))
                : Optional.empty();
    }

    private static boolean stehtGanzIn(String name, Person person) {
        List<String> teile = woerter(person.name());
        return teile.size() > 1 && woerter(name).containsAll(teile);
    }

    private static List<String> woerter(String text) {
        return List.of(text.toLowerCase(Locale.GERMAN).split("[^\\p{L}]+"));
    }
}
