package io.github.damaurer.wuehlmaus.notfall;

import static io.github.damaurer.wuehlmaus.texte.PdfSatz.LINKS;
import static io.github.damaurer.wuehlmaus.texte.PdfSatz.MM;

import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Papieroriginal;
import io.github.damaurer.wuehlmaus.notfall.Mappenteile.Kopie;
import io.github.damaurer.wuehlmaus.notfall.Mappenteile.Kopieseite;
import io.github.damaurer.wuehlmaus.notfall.Mappenteile.Teil;
import io.github.damaurer.wuehlmaus.notfall.Notfallmappen.Notfalleintrag;
import io.github.damaurer.wuehlmaus.notfall.Notfallmappen.Notfallmappe;
import io.github.damaurer.wuehlmaus.notfall.Notfallmappen.Personenangabe;
import io.github.damaurer.wuehlmaus.notfall.Notfallmappen.Themenliste;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdatenart;
import io.github.damaurer.wuehlmaus.texte.PdfSatz;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.jspecify.annotations.Nullable;

/**
 * Setzt die Mappe als PDF. Angehörige sollen sie verstehen, ohne die Wühlmaus je gesehen zu haben: Nichts darin verweist nur
 * auf die App. Wie Briefe immer auf Deutsch.
 */
final class Mappendruck {

    private static final DateTimeFormatter LANG = DateTimeFormatter.ofPattern("d. MMMM yyyy", Locale.GERMAN);
    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.GERMAN);

    private static final float EINGERUECKT = LINKS + 6 * MM;

    private static final float TITEL = 28;
    private static final float STAND = 22;
    private static final float KAPITEL = 17;
    private static final float GROESSE = 11;
    private static final float KLEIN = 9.5f;
    /** So viel Platz soll noch sein, damit ein Eintrag nicht gleich nach seinem Namen abreißt. */
    private static final float EINTRAG = GROESSE * 1.4f * 6;

    private static final Pattern IBAN = Pattern.compile("^[A-Z]{2}[0-9]{2} ?[0-9A-Z]{4}");

    private static final String NICHT_BESTAETIGT = "NICHT BESTÄTIGT";

    private final PdfSatz satz;
    /** Unter welcher Nummer die Kopie eines Dokuments hinten in der Mappe liegt. */
    private final Map<UUID, Integer> anhaenge = new HashMap<>();

    private final List<Kopie> kopien = new ArrayList<>();

    private Mappendruck(PdfSatz satz) {
        this.satz = satz;
    }

    /** @param teile mindestens einer. Was gemeinsam ist, steht bei mehreren nur einmal */
    static byte[] pdf(List<Teil> teile, boolean haushalt, LocalDate heute) throws IOException {
        try (PDDocument pdf = new PDDocument();
                PdfSatz satz = new PdfSatz(pdf)) {
            new Mappendruck(satz).setze(teile, haushalt, heute);
            satz.zaehleSeiten("Notfallmappe, Stand " + LANG.format(heute));
            pdf.getDocumentInformation().setTitle("Notfallmappe");
            ByteArrayOutputStream fertig = new ByteArrayOutputStream();
            pdf.save(fertig);
            return fertig.toByteArray();
        }
    }

    private void setze(List<Teil> teile, boolean haushalt, LocalDate heute) throws IOException {
        for (Teil teil : teile) {
            for (Kopie kopie : teil.kopien()) {
                if (anhaenge.putIfAbsent(kopie.dokument().id(), kopien.size() + 1) == null) {
                    kopien.add(kopie);
                }
            }
        }
        satz.absatz("Notfallmappe", TITEL, true);
        satz.absatz(
                haushalt
                        ? "für den Haushalt von "
                                + teile.stream().map(Teil::name).collect(Collectors.joining(", "))
                        : "von " + teile.getFirst().name(),
                KAPITEL,
                false);
        satz.rueckeVor(GROESSE);
        satz.absatz("Stand: " + LANG.format(heute), STAND, true);
        satz.rueckeVor(GROESSE);
        satz.absatz(
                "Diese Mappe ist für Angehörige. Sie nennt Konten, Versicherungen, Vollmachten und Verträge und sagt,"
                        + " wo die Originale liegen. Alles darin galt am Tag oben, danach kann sich etwas geändert haben.",
                GROESSE,
                false);
        satz.absatz(
                "Steht bei einem Original " + NICHT_BESTAETIGT + ", ist der Ort nur vermutet. Niemand hat nachgesehen,"
                        + " ob das Papier wirklich dort liegt.",
                GROESSE,
                false);
        satz.absatz(
                "„Datei“ nennt den Platz im Dokumentenordner des Haushalts auf dem Computer oder Netzwerkspeicher."
                        + " Das Papier geht vor, wo es eines gibt.",
                GROESSE,
                false);
        satz.absatz("Passwörter stehen nicht in dieser Mappe, auch keine PIN.", GROESSE, true);
        if (!kopien.isEmpty()) {
            satz.absatz(
                    kopien.size() == 1
                            ? "Hinten liegt eine Kopie als Anhang."
                            : "Hinten liegen " + kopien.size() + " Kopien als Anhänge.",
                    GROESSE,
                    false);
        }

        if (haushalt) {
            for (Teil teil : teile) {
                satz.neuesBlatt();
                satz.ueberschrift(teil.name(), KAPITEL);
                setzeAngaben(teil.mappe());
                setzeThemen(nur(teil.mappe().themen(), false), false);
            }
            Map<Notfallthema, List<Notfalleintrag>> gemeinsame = gemeinsame(teile);
            if (!gemeinsame.isEmpty()) {
                satz.neuesBlatt();
                satz.ueberschrift("Gemeinsames", KAPITEL);
                setzeThemen(gemeinsame, false);
            }
        } else {
            setzeAngaben(teile.getFirst().mappe());
            setzeThemen(jeThema(teile.getFirst().mappe().themen()), true);
        }
        for (Kopie kopie : kopien) {
            setze(kopie);
        }
    }

    private void setzeAngaben(Notfallmappe mappe) throws IOException {
        satz.ueberschrift("Zugangsdaten");
        absaetze(
                mappe.zugangsdaten() == null
                        ? "Hier ist nicht eingetragen, wo die Zugangsdaten zu Geräten und Konten im Internet liegen."
                        : mappe.zugangsdaten());
        if (mappe.hinweise() != null) {
            satz.ueberschrift("Persönliche Hinweise");
            absaetze(mappe.hinweise());
        }
        if (!mappe.angaben().isEmpty()) {
            satz.ueberschrift("Angaben zur Person");
            for (Personenangabe angabe : mappe.angaben()) {
                satz.absatz(
                        name(angabe.art()) + ": " + angabe.wert()
                                + (angabe.ungeprueft()
                                        ? " (von einem Scan abgelesen, vielleicht mit Lesefehlern)"
                                        : ""),
                        GROESSE,
                        false);
            }
        }
    }

    private void setzeThemen(Map<Notfallthema, List<Notfalleintrag>> themen, boolean auchLeere) throws IOException {
        for (Notfallthema thema : Notfallthema.values()) {
            List<Notfalleintrag> eintraege = themen.getOrDefault(thema, List.of());
            if (eintraege.isEmpty()
                    && !(auchLeere && thema != Notfallthema.VERTRAEGE && thema != Notfallthema.WICHTIGES)) {
                continue;
            }
            satz.platzFuer(EINTRAG + GROESSE * 3);
            satz.ueberschrift(wort(thema));
            if (eintraege.isEmpty()) {
                satz.absatz("Dazu steht nichts in der Mappe. Vielleicht gibt es trotzdem etwas.", GROESSE, false);
            }
            for (Notfalleintrag eintrag : eintraege) {
                setze(eintrag);
            }
        }
    }

    private void setze(Notfalleintrag eintrag) throws IOException {
        Dokument dokument = eintrag.dokument();
        List<String> zeilen = new ArrayList<>();
        String wer = mitBezeichnung("Bei", dokument.absender());
        String nummer = mitBezeichnung(
                eintrag.nummer() != null && IBAN.matcher(eintrag.nummer()).find() ? "IBAN" : "Vertragsnummer",
                eintrag.nummer());
        String kosten = eintrag.imMonat() == null ? null : "Kostet rund " + euro(eintrag.imMonat()) + " im Monat";
        zeilen.add(wer);
        zeilen.add(nummer);
        zeilen.add(kosten);
        if (!eintrag.name().equals(dokument.titel()) || dokument.datum() != null) {
            zeilen.add("Dokument: „" + dokument.titel() + "“"
                    + (dokument.datum() == null ? "" : " vom " + TAG.format(dokument.datum())));
        }
        String original = original(dokument.original());
        boolean unbestaetigt = original.contains(NICHT_BESTAETIGT);
        List<String> danach = new ArrayList<>();
        danach.add(mitBezeichnung("Datei", dokument.pfad()));
        Integer anhang = anhaenge.get(dokument.id());
        danach.add(eintrag.kopie() && anhang != null ? "Kopie: Anhang " + anhang + " in dieser Mappe" : null);
        if (dokument.notiz() != null && !eintrag.kopie()) {
            danach.add("Das ist eine Notiz. Darin steht: " + dokument.notiz());
        }

        satz.platzFuer(EINTRAG);
        satz.rueckeVor(GROESSE * 0.5f);
        satz.absatz(eintrag.name(), LINKS, GROESSE, true);
        for (String zeile : zeilen) {
            if (zeile != null) {
                satz.absatz(zeile, EINGERUECKT, KLEIN, false);
            }
        }
        satz.absatz(original, EINGERUECKT, KLEIN, unbestaetigt);
        for (String zeile : danach) {
            if (zeile != null) {
                satz.absatz(zeile, EINGERUECKT, KLEIN, false);
            }
        }
    }

    private void setze(Kopie kopie) throws IOException {
        String titel = "Anhang " + anhaenge.get(kopie.dokument().id()) + ": "
                + kopie.dokument().titel();
        if (kopie.seiten().isEmpty()) {
            satz.neuesBlatt();
            satz.absatz(titel, GROESSE, true);
        }
        for (int i = 0; i < kopie.seiten().size(); i++) {
            Kopieseite seite = kopie.seiten().get(i);
            String zeile =
                    titel + ", Blatt " + (i + 1) + " von " + kopie.seiten().size();
            if (seite.jpeg() != null) {
                satz.bild(zeile, seite.jpeg());
                continue;
            }
            satz.neuesBlatt();
            satz.absatz(zeile, GROESSE, true);
            if (kopie.dokument().notiz() == null) {
                satz.absatz("Hier steht nur der Text, nicht das Aussehen des Dokuments.", KLEIN, false);
            }
            absaetze(seite.text());
        }
        if (!kopie.vollstaendig()) {
            satz.neuesBlatt();
            satz.absatz(titel, GROESSE, true);
            satz.absatz("Diese Kopie ist nicht vollständig. Es gilt das Original.", GROESSE, true);
        }
    }

    private void absaetze(String text) throws IOException {
        for (String absatz : text.split("\\R")) {
            if (!absatz.isBlank()) {
                satz.absatz(absatz, GROESSE, false);
            }
        }
    }

    /** Was nicht bestätigt ist, soll niemand für sicher halten. */
    static String original(Papieroriginal original) {
        String ort = String.join(", ", original.ort());
        return switch (original.zustand()) {
            case BESTAETIGT ->
                original.ortEntfernt() || ort.isEmpty()
                        ? "Original: " + NICHT_BESTAETIGT + ". Den Platz, an dem es lag, gibt es nicht mehr."
                        : "Original: " + ort
                                + (original.bestaetigtAm() == null
                                        ? ""
                                        : " (bestätigt am "
                                                + TAG.format(
                                                        original.bestaetigtAm().atZone(ZoneId.systemDefault()))
                                                + (original.bestaetigtVon() == null
                                                        ? ""
                                                        : " von " + original.bestaetigtVon())
                                                + ")");
            case VORGESCHLAGEN, ZUGEWIESEN ->
                ort.isEmpty()
                        ? "Original: " + NICHT_BESTAETIGT + ". Wo das Papier liegt, ist nicht bekannt."
                        : "Original: vermutlich " + ort + ", " + NICHT_BESTAETIGT;
            case UNBEKANNT ->
                "Original: " + NICHT_BESTAETIGT + ". Ob es ein Papier gibt und wo es liegt, ist nicht bekannt.";
            case NUR_DIGITAL -> "Original: Es gibt kein Papier, nur die Datei.";
            case ENTLIEHEN ->
                "Original: verliehen an " + original.entliehenAn()
                        + (original.entliehenSeit() == null ? "" : " seit " + TAG.format(original.entliehenSeit()))
                        + (ort.isEmpty() ? "" : ". Es gehört nach: " + ort);
            case VERNICHTET -> "Original: Das Papier gibt es nicht mehr, nur noch die Datei.";
        };
    }

    private static Map<Notfallthema, List<Notfalleintrag>> jeThema(List<Themenliste> themen) {
        return themen.stream()
                .collect(Collectors.toMap(
                        Themenliste::thema,
                        Themenliste::eintraege,
                        (a, b) -> a,
                        () -> new EnumMap<>(Notfallthema.class)));
    }

    private static Map<Notfallthema, List<Notfalleintrag>> nur(List<Themenliste> themen, boolean gemeinsam) {
        Map<Notfallthema, List<Notfalleintrag>> ergebnis = new EnumMap<>(Notfallthema.class);
        for (Themenliste liste : themen) {
            List<Notfalleintrag> passende = liste.eintraege().stream()
                    .filter(eintrag -> eintrag.dokument().gemeinsam() == gemeinsam)
                    .toList();
            if (!passende.isEmpty()) {
                ergebnis.put(liste.thema(), passende);
            }
        }
        return ergebnis;
    }

    /** Dasselbe Dokument steht oft bei mehreren. Eine Kopie geht dabei nicht verloren. */
    private static Map<Notfallthema, List<Notfalleintrag>> gemeinsame(List<Teil> teile) {
        Map<UUID, Notfalleintrag> jeDokument = new LinkedHashMap<>();
        for (Teil teil : teile) {
            nur(teil.mappe().themen(), true)
                    .values()
                    .forEach(liste -> liste.forEach(eintrag -> jeDokument.merge(
                            eintrag.dokument().id(), eintrag, (alt, neu) -> neu.kopie() && !alt.kopie() ? neu : alt)));
        }
        return jeDokument.values().stream()
                .collect(Collectors.groupingBy(
                        Notfalleintrag::thema, () -> new EnumMap<>(Notfallthema.class), Collectors.toList()));
    }

    private static @Nullable String mitBezeichnung(String bezeichnung, @Nullable String wert) {
        return wert == null ? null : bezeichnung + ": " + wert;
    }

    private static String wort(Notfallthema thema) {
        return switch (thema) {
            case KONTEN -> "Konten und Geldanlagen";
            case VERSICHERUNGEN -> "Versicherungen";
            case VOLLMACHTEN -> "Vollmachten und Verfügungen";
            case VERTRAEGE -> "Laufende Verträge";
            case WICHTIGES -> "Weitere wichtige Dokumente";
        };
    }

    private static String name(Stammdatenart art) {
        return switch (art) {
            case ANSCHRIFT -> "Anschrift";
            case GEBURTSDATUM -> "Geburtsdatum";
            case GEBURTSORT -> "Geburtsort";
            case TELEFON -> "Telefon";
            case EMAIL -> "E-Mail";
            case IBAN -> "Bankverbindung (IBAN)";
            case STEUER_ID -> "Steuer-ID";
            case STEUERNUMMER -> "Steuernummer";
            case SOZIALVERSICHERUNGSNUMMER -> "Rentenversicherungsnummer";
            case KRANKENVERSICHERTENNUMMER -> "Krankenversichertennummer";
            case AUSWEISNUMMER -> "Ausweisnummer";
        };
    }

    private static String euro(BigDecimal betrag) {
        return new DecimalFormat("#,##0.00 €", DecimalFormatSymbols.getInstance(Locale.GERMANY)).format(betrag);
    }
}
