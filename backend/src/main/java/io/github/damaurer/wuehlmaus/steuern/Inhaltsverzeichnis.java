package io.github.damaurer.wuehlmaus.steuern;

import static io.github.damaurer.wuehlmaus.texte.PdfSatz.LINKS;
import static io.github.damaurer.wuehlmaus.texte.PdfSatz.MM;
import static io.github.damaurer.wuehlmaus.texte.PdfSatz.RECHTS;

import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Beleg;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Belegthema;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Fehlbeleg;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Steuermappe;
import io.github.damaurer.wuehlmaus.texte.PdfSatz;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;

/** Das erste Blatt der Steuermappe: alle Belege nach Themen mit Summen. Wie Briefe immer auf Deutsch. */
final class Inhaltsverzeichnis {

    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.GERMAN);

    private static final float SPALTE_TAG = LINKS + 11 * MM;
    private static final float SPALTE_WAS = LINKS + 33 * MM;
    private static final float SPALTE_BETRAG = 30 * MM;

    private static final float TITEL = 18;
    private static final float GROESSE = 10;
    private static final float KLEIN = 8.5f;

    private final PdfSatz satz;

    private Inhaltsverzeichnis(PdfSatz satz) {
        this.satz = satz;
    }

    /**
     * @param nummern je Dokument die in der Mappe
     * @param ohneDatei Dokumente, deren Datei gerade nicht zu finden ist
     * @param wessen zum Beispiel „Belege von Jonas und gemeinsame“
     */
    static byte[] pdf(
            Steuermappe mappe, Map<UUID, Integer> nummern, List<UUID> ohneDatei, String wessen, LocalDate heute)
            throws IOException {
        try (PDDocument pdf = new PDDocument();
                PdfSatz satz = new PdfSatz(pdf)) {
            new Inhaltsverzeichnis(satz).setze(mappe, nummern, ohneDatei, wessen, heute);
            satz.zaehleSeiten("Steuermappe " + mappe.jahr());
            pdf.getDocumentInformation().setTitle("Steuermappe " + mappe.jahr());
            ByteArrayOutputStream fertig = new ByteArrayOutputStream();
            pdf.save(fertig);
            return fertig.toByteArray();
        }
    }

    private void setze(
            Steuermappe mappe, Map<UUID, Integer> nummern, List<UUID> ohneDatei, String wessen, LocalDate heute)
            throws IOException {
        satz.absatz("Steuermappe " + mappe.jahr(), TITEL, true);
        satz.absatz(wessen + ". Zusammengestellt am " + TAG.format(heute) + ".", GROESSE, false);
        satz.absatz(
                "Die Wühlmaus sammelt und sortiert nur. Ob und mit welchem Betrag ein Beleg in die Steuererklärung"
                        + " gehört, sagt dieses Verzeichnis nicht.",
                GROESSE,
                false);
        for (Belegthema thema : mappe.themen()) {
            setze(thema, nummern, ohneDatei);
        }
        if (mappe.themen().isEmpty()) {
            satz.rueckeVor(GROESSE);
            satz.absatz("Für dieses Jahr liegen keine Belege in der Mappe.", GROESSE, false);
        }
        if (!mappe.fehlende().isEmpty()) {
            satz.ueberschrift("Vermutlich fehlt noch");
            for (Fehlbeleg fehlt : mappe.fehlende()) {
                satz.absatz(
                        "Von " + fehlt.absender() + " gab es für " + (mappe.jahr() - 1) + " „"
                                + fehlt.dokument().titel() + "“, für " + mappe.jahr() + " noch nichts.",
                        GROESSE,
                        false);
            }
        }
    }

    private void setze(Belegthema thema, Map<UUID, Integer> nummern, List<UUID> ohneDatei) throws IOException {
        satz.ueberschrift(wort(thema.thema()));
        for (Beleg beleg : thema.belege()) {
            zeile(Objects.requireNonNull(nummern.get(beleg.dokument().id())), beleg, hinweise(beleg, ohneDatei));
        }
        String summe = euro(thema.summe());
        satz.platzFuer(GROESSE * 2.4f);
        satz.rueckeVor(GROESSE * 0.6f);
        satz.linie(SPALTE_WAS);
        satz.rueckeVor(GROESSE * 1.3f);
        satz.schreibe(
                "Summe" + (thema.ohneBetrag() == 0 ? "" : ", " + thema.ohneBetrag() + " ohne Betrag"),
                SPALTE_WAS,
                GROESSE,
                true);
        satz.schreibeRechts(summe, GROESSE, true);
        satz.rueckeVor(GROESSE * 0.6f);
    }

    private void zeile(int nummer, Beleg beleg, List<String> hinweise) throws IOException {
        float platz = RECHTS - SPALTE_BETRAG - SPALTE_WAS;
        String absender = beleg.dokument().absender();
        List<String> was = satz.umbruch(
                (absender == null ? "" : absender + ": ") + beleg.dokument().titel(), platz, GROESSE);
        List<String> klein = new ArrayList<>();
        for (String hinweis : hinweise) {
            klein.addAll(satz.umbruch(hinweis, platz, KLEIN));
        }
        satz.platzFuer((was.size() + 1) * GROESSE * 1.35f + klein.size() * KLEIN * 1.35f);
        satz.rueckeVor(GROESSE * 1.6f);
        satz.schreibe(Integer.toString(nummer), LINKS, GROESSE, false);
        LocalDate datum = beleg.dokument().datum();
        satz.schreibe(datum == null ? "" : TAG.format(datum), SPALTE_TAG, GROESSE, false);
        String betrag = beleg.betrag() == null ? "ohne Betrag" : euro(beleg.betrag());
        satz.schreibeRechts(betrag, GROESSE, false);
        for (int i = 0; i < was.size(); i++) {
            satz.rueckeVor(i == 0 ? 0 : GROESSE * 1.35f);
            satz.schreibe(was.get(i), SPALTE_WAS, GROESSE, false);
        }
        for (String hinweis : klein) {
            satz.rueckeVor(KLEIN * 1.35f);
            satz.schreibe(hinweis, SPALTE_WAS, KLEIN, false);
        }
    }

    private static List<String> hinweise(Beleg beleg, List<UUID> ohneDatei) {
        List<String> hinweise = new ArrayList<>();
        if (beleg.abgelesen()) {
            hinweise.add("Betrag von einem Bild abgelesen und nicht geprüft");
        }
        if (beleg.doppelt() != null) {
            hinweise.add("Vielleicht doppelt: gleicher Absender, Tag und Betrag wie ein anderer Beleg");
        }
        if (ohneDatei.contains(beleg.dokument().id())) {
            hinweise.add("Die Datei fehlt in diesem Paket, sie war nicht zu finden");
        }
        return hinweise;
    }

    /** So heißt auch der Ordner im Paket. */
    static String wort(Steuerthema thema) {
        return switch (thema) {
            case EINKOMMEN -> "Lohn, Rente und Ersatzleistungen";
            case KAPITAL -> "Kapitalerträge";
            case ARBEIT -> "Arbeit und Beruf";
            case SPENDEN -> "Spenden";
            case HANDWERKER -> "Handwerker und Hilfen im Haushalt";
            case VERSICHERUNGEN -> "Versicherungen";
            case GESUNDHEIT -> "Gesundheit";
            case KINDER -> "Kinderbetreuung und Schule";
            case SONSTIGES -> "Sonstiges";
        };
    }

    private static String euro(BigDecimal betrag) {
        return new DecimalFormat("#,##0.00 €", DecimalFormatSymbols.getInstance(Locale.GERMANY)).format(betrag);
    }
}
