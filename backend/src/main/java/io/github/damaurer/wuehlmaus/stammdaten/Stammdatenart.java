package io.github.damaurer.wuehlmaus.stammdaten;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.fakten.Angabenpruefung;
import io.github.damaurer.wuehlmaus.fakten.Faktart;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;

/** Steht kleingeschrieben in der Datenbank. Die Seite zeigt sie in dieser Reihenfolge. */
public enum Stammdatenart {
    ANSCHRIFT(Faktart.ANSCHRIFT, "(?s)(?=.*\\p{L}{2}).*\\d.*"),
    GEBURTSDATUM(Faktart.GEBURTSDATUM, ".*"),
    GEBURTSORT(Faktart.SONSTIGES, ".*\\p{L}{2}.*"),
    TELEFON(Faktart.SONSTIGES, "\\+?[\\d ()/.-]{5,30}"),
    EMAIL(Faktart.SONSTIGES, "[^\\s@]+@[^\\s@]+\\.[^\\s@]+"),
    IBAN(Faktart.IBAN, ".*"),
    STEUER_ID(Faktart.STEUER_ID, ".*"),
    STEUERNUMMER(Faktart.STEUERNUMMER, ".*"),
    SOZIALVERSICHERUNGSNUMMER(
            Faktart.NUMMER,
            "\\d{2} ?\\d{6} ?[A-Za-z] ?\\d{3}",
            "sozialversicherungsnummer",
            "rentenversicherungsnummer",
            "versicherungsnummer"),
    KRANKENVERSICHERTENNUMMER(
            Faktart.NUMMER,
            "[A-Za-z] ?\\d{3} ?\\d{3} ?\\d{3}",
            "krankenversichertennummer",
            "krankenversicherungsnummer",
            "versichertennummer",
            "versicherungsnummer"),
    AUSWEISNUMMER(Faktart.NUMMER, "[A-Za-z0-9]{6,12}", "ausweisnummer", "personalausweisnummer");

    private static final int WERT_HOECHSTENS = 200;

    /** So steht ein Tag auch in den Dokumenten. */
    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final Faktart faktart;
    private final Pattern form;
    private final List<String> bezeichnungen;

    Stammdatenart(Faktart faktart, String form, String... bezeichnungen) {
        this.faktart = faktart;
        this.form = Pattern.compile(form);
        this.bezeichnungen = List.of(bezeichnungen);
    }

    /** Als was sie in Dokumenten gefunden wird. */
    Faktart faktart() {
        return faktart;
    }

    /** Wie das LLM solche Nummern nennt, siehe {@code Faktenauskunft.Gesucht}. */
    List<String> bezeichnungen() {
        return bezeichnungen;
    }

    /**
     * Welche eigene Angabe mit einer Nummer gemeint ist.
     *
     * @param bezeichnung nur für {@link Faktart#NUMMER}. „Versicherungsnummer“ allein kann viele meinen
     */
    public static Optional<Stammdatenart> zu(Faktart faktart, @Nullable String bezeichnung) {
        return Arrays.stream(values())
                .filter(art -> art.faktart == faktart && art.ausDokumenten())
                .filter(art -> faktart != Faktart.NUMMER
                        || !"versicherungsnummer".equals(bezeichnung) && art.bezeichnungen.contains(bezeichnung))
                .findFirst();
    }

    /** Orte, Rufnummern und E-Mail-Adressen erkennt die App in Dokumenten nicht als die einer Person. */
    boolean ausDokumenten() {
        return faktart != Faktart.SONSTIGES;
    }

    /** Solche Angaben gelten von Anfang an. Ein anderer Wert ist eine Berichtigung. */
    public boolean bleibtGleich() {
        return this == GEBURTSDATUM || this == GEBURTSORT || this == STEUER_ID || this == SOZIALVERSICHERUNGSNUMMER;
    }

    /** Was allen Besitzern eines Dokuments zusammen gehören kann. */
    boolean auchGemeinsam() {
        return this == ANSCHRIFT || this == IBAN || this == STEUERNUMMER;
    }

    /** Bringt eine Eingabe in die Form, in der sie gespeichert wird. Wirft {@link Abgelehnt}, wenn sie nicht passt. */
    public String bereinige(String eingabe) {
        String wert = eingabe.strip().replaceAll("\\s*,?\\s*\\R\\s*", ", ").replaceAll("[\\p{Cntrl}\\s]+", " ");
        if (wert.isEmpty() || wert.length() > WERT_HOECHSTENS) {
            throw abgelehnt(Text.von("fakt.fehler.laenge", "hoechstens", WERT_HOECHSTENS));
        }
        if (!form.matcher(wert).matches()) {
            throw abgelehnt(Text.von("stammdaten.fehler.form", "art", text()));
        }
        String vergleichswert = vergleichswert(wert);
        return switch (this) {
            case GEBURTSDATUM -> TAG.format(LocalDate.parse(vergleichswert));
            case IBAN -> vergleichswert.replaceAll("(.{4})(?=.)", "$1 ");
            default -> wert;
        };
    }

    /** Unabhängig von der Schreibweise und vergleichbar mit dem in einem Dokument. */
    String vergleichswert(String wert) {
        // Sonst wären a.b@example.org und ab@example.org dieselbe.
        String ergebnis = this == EMAIL ? wert.toLowerCase(Locale.ROOT) : Angabenpruefung.vergleichswert(faktart, wert);
        if (this == GEBURTSDATUM && ergebnis.length() != 10) {
            throw abgelehnt(Text.von("fakt.fehler.datum"));
        }
        return ergebnis;
    }

    public Text text() {
        return switch (this) {
            case ANSCHRIFT -> Text.von("fakt.art.anschrift");
            case GEBURTSDATUM -> Text.von("fakt.art.geburtsdatum");
            case GEBURTSORT -> Text.von("stammdaten.art.geburtsort");
            case TELEFON -> Text.von("stammdaten.art.telefon");
            case EMAIL -> Text.von("stammdaten.art.email");
            case IBAN -> Text.von("fakt.art.iban");
            case STEUER_ID -> Text.von("fakt.art.steuerId");
            case STEUERNUMMER -> Text.von("fakt.art.steuernummer");
            case SOZIALVERSICHERUNGSNUMMER -> Text.von("stammdaten.art.sozialversicherungsnummer");
            case KRANKENVERSICHERTENNUMMER -> Text.von("stammdaten.art.krankenversichertennummer");
            case AUSWEISNUMMER -> Text.von("stammdaten.art.ausweisnummer");
        };
    }

    String gespeichert() {
        return name().toLowerCase(Locale.ROOT);
    }

    private static Abgelehnt abgelehnt(Text text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, text);
    }
}
