package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.stammdaten.Stammdatenart;
import java.util.Arrays;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Wie Personen ihre eigenen Angaben nennen. */
enum Angabenwort {
    ANSCHRIFT(Stammdatenart.ANSCHRIFT, "(?:post|wohn|privat|heim)?(?:anschrift|adresse)"),
    GEBURTSDATUM(Stammdatenart.GEBURTSDATUM, "geburtsdatum|geburtstag"),
    GEBURTSORT(Stammdatenart.GEBURTSORT, "geburtsort"),
    TELEFON(Stammdatenart.TELEFON, "(?:telefon|handy|mobil|mobilfunk|ruf|festnetz)-?(?:nummer|nr\\.?)"),
    EMAIL(Stammdatenart.EMAIL, "(?:e-?)?mail(?:-?adresse)?"),
    IBAN(Stammdatenart.IBAN, "iban|kontonummer|bankverbindung"),
    STEUER_ID(
            Stammdatenart.STEUER_ID,
            "(?:steuerliche )?(?:steuer-? ?)?identifikationsnummer|steuer-? ?id(?:entnummer|-?nummer|-?nr\\.?)?"),
    STEUERNUMMER(Stammdatenart.STEUERNUMMER, "steuernummer|steuer-?nr\\.?"),
    SOZIALVERSICHERUNGSNUMMER(
            Stammdatenart.SOZIALVERSICHERUNGSNUMMER, "(?:sozialversicherungs|rentenversicherungs|sv-?)nummer"),
    KRANKENVERSICHERTENNUMMER(
            Stammdatenart.KRANKENVERSICHERTENNUMMER,
            "(?:krankenversicherten|krankenversicherungs|krankenkassen|versicherten)nummer"),
    AUSWEISNUMMER(Stammdatenart.AUSWEISNUMMER, "(?:personal)?ausweisnummer");

    /** Alle Wörter als Gruppe {@code sache}. */
    static final String SACHE = "(?<sache>"
            + Arrays.stream(values()).map(wort -> wort.muster.pattern()).collect(Collectors.joining("|")) + ")";

    private final Stammdatenart art;
    private final Pattern muster;

    Angabenwort(Stammdatenart art, String muster) {
        this.art = art;
        this.muster = Pattern.compile(muster, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** @param sache was {@link #SACHE} gefunden hat */
    static Stammdatenart art(String sache) {
        return Arrays.stream(values())
                .filter(wort -> wort.muster.matcher(sache).matches())
                .map(wort -> wort.art)
                .findFirst()
                .orElseThrow();
    }
}
