package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.stammdaten.Stammdatenart;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Was die App in ein Feld eintragen kann. Steht kleingeschrieben in der Datenbank. */
enum Formularangabe {
    VORNAME,
    NACHNAME,
    NAME,
    ANSCHRIFT(Stammdatenart.ANSCHRIFT),
    /** Mit Hausnummer, außer die hat ein eigenes Feld */
    STRASSE(Stammdatenart.ANSCHRIFT),
    HAUSNUMMER(Stammdatenart.ANSCHRIFT),
    PLZ(Stammdatenart.ANSCHRIFT),
    ORT(Stammdatenart.ANSCHRIFT),
    PLZ_ORT(Stammdatenart.ANSCHRIFT),
    GEBURTSDATUM(Stammdatenart.GEBURTSDATUM),
    GEBURTSORT(Stammdatenart.GEBURTSORT),
    TELEFON(Stammdatenart.TELEFON),
    EMAIL(Stammdatenart.EMAIL),
    IBAN(Stammdatenart.IBAN),
    STEUER_ID(Stammdatenart.STEUER_ID),
    STEUERNUMMER(Stammdatenart.STEUERNUMMER),
    SOZIALVERSICHERUNGSNUMMER(Stammdatenart.SOZIALVERSICHERUNGSNUMMER),
    KRANKENVERSICHERTENNUMMER(Stammdatenart.KRANKENVERSICHERTENNUMMER),
    AUSWEISNUMMER(Stammdatenart.AUSWEISNUMMER),
    /** Diese und die folgende gelten nur bei dem Absender, von dem das Formular kommt. */
    KUNDENNUMMER,
    VERTRAGSNUMMER;

    /** Steht in jedem Formular nur einmal, wenn es um eine Person geht. */
    static final Set<Formularangabe> EINMALIG = Set.of(
            GEBURTSDATUM,
            GEBURTSORT,
            IBAN,
            STEUER_ID,
            SOZIALVERSICHERUNGSNUMMER,
            KRANKENVERSICHERTENNUMMER,
            AUSWEISNUMMER);

    private final @Nullable Stammdatenart art;

    Formularangabe() {
        this(null);
    }

    Formularangabe(@Nullable Stammdatenart art) {
        this.art = art;
    }

    /** Woher der Wert kommt. Fehlt bei Namen und Nummern eines Absenders. */
    @Nullable
    Stammdatenart art() {
        return art;
    }
}
