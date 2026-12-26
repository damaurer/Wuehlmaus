package io.github.damaurer.wuehlmaus.steuern;

import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Beleg;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Belegthema;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Fehlbeleg;
import io.github.damaurer.wuehlmaus.steuern.Steuermappen.Steuermappe;
import io.github.damaurer.wuehlmaus.texte.PdfSchrift;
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
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

/** Das erste Blatt der Steuermappe: alle Belege nach Themen mit Summen. Wie Briefe immer auf Deutsch. */
final class Inhaltsverzeichnis {

    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.GERMAN);

    private static final float MM = 72 / 25.4f;
    private static final float LINKS = 20 * MM;
    private static final float RECHTS = PDRectangle.A4.getWidth() - 20 * MM;
    private static final float OBEN = 20 * MM;
    private static final float UNTEN = 20 * MM;

    private static final float SPALTE_TAG = LINKS + 11 * MM;
    private static final float SPALTE_WAS = LINKS + 33 * MM;
    private static final float SPALTE_BETRAG = 30 * MM;

    private static final float TITEL = 18;
    private static final float UEBERSCHRIFT = 12;
    private static final float GROESSE = 10;
    private static final float KLEIN = 8.5f;

    private final PDDocument pdf;
    private final PdfSchrift schrift;
    private PDPageContentStream stift;
    private float y;

    private Inhaltsverzeichnis(PDDocument pdf, PdfSchrift schrift) throws IOException {
        this.pdf = pdf;
        this.schrift = schrift;
        this.stift = neueSeite();
    }

    /**
     * @param nummern je Dokument die in der Mappe
     * @param ohneDatei Dokumente, deren Datei gerade nicht zu finden ist
     * @param wessen zum Beispiel „Belege von Jonas und gemeinsame“
     */
    static byte[] pdf(
            Steuermappe mappe, Map<UUID, Integer> nummern, List<UUID> ohneDatei, String wessen, LocalDate heute)
            throws IOException {
        try (PDDocument pdf = new PDDocument()) {
            Inhaltsverzeichnis blatt = new Inhaltsverzeichnis(pdf, PdfSchrift.lade(pdf));
            try {
                blatt.setze(mappe, nummern, ohneDatei, wessen, heute);
            } finally {
                blatt.stift.close();
            }
            blatt.zaehleSeiten(mappe.jahr());
            pdf.getDocumentInformation().setTitle("Steuermappe " + mappe.jahr());
            ByteArrayOutputStream fertig = new ByteArrayOutputStream();
            pdf.save(fertig);
            return fertig.toByteArray();
        }
    }

    private void setze(
            Steuermappe mappe, Map<UUID, Integer> nummern, List<UUID> ohneDatei, String wessen, LocalDate heute)
            throws IOException {
        absatz("Steuermappe " + mappe.jahr(), TITEL, true);
        absatz(wessen + ". Zusammengestellt am " + TAG.format(heute) + ".", GROESSE, false);
        absatz(
                "Die Wühlmaus sammelt und sortiert nur. Ob und mit welchem Betrag ein Beleg in die Steuererklärung"
                        + " gehört, sagt dieses Verzeichnis nicht.",
                GROESSE,
                false);
        for (Belegthema thema : mappe.themen()) {
            setze(thema, nummern, ohneDatei);
        }
        if (mappe.themen().isEmpty()) {
            y -= GROESSE;
            absatz("Für dieses Jahr liegen keine Belege in der Mappe.", GROESSE, false);
        }
        if (!mappe.fehlende().isEmpty()) {
            ueberschrift("Vermutlich fehlt noch");
            for (Fehlbeleg fehlt : mappe.fehlende()) {
                absatz(
                        "Von " + fehlt.absender() + " gab es für " + (mappe.jahr() - 1) + " „"
                                + fehlt.dokument().titel() + "“, für " + mappe.jahr() + " noch nichts.",
                        GROESSE,
                        false);
            }
        }
    }

    private void setze(Belegthema thema, Map<UUID, Integer> nummern, List<UUID> ohneDatei) throws IOException {
        ueberschrift(wort(thema.thema()));
        for (Beleg beleg : thema.belege()) {
            zeile(Objects.requireNonNull(nummern.get(beleg.dokument().id())), beleg, hinweise(beleg, ohneDatei));
        }
        String summe = euro(thema.summe());
        platzFuer(GROESSE * 2.4f);
        linie();
        schreibe(
                "Summe" + (thema.ohneBetrag() == 0 ? "" : ", " + thema.ohneBetrag() + " ohne Betrag"),
                SPALTE_WAS,
                true);
        schreibe(summe, RECHTS - schrift.breite(summe, GROESSE), true);
        y -= GROESSE * 0.6f;
    }

    private void zeile(int nummer, Beleg beleg, List<String> hinweise) throws IOException {
        float platz = RECHTS - SPALTE_BETRAG - SPALTE_WAS;
        String absender = beleg.dokument().absender();
        List<String> was = schrift.umbruch(
                sauber((absender == null ? "" : absender + ": ")
                        + beleg.dokument().titel()),
                platz,
                GROESSE);
        List<String> klein = new ArrayList<>();
        for (String hinweis : hinweise) {
            klein.addAll(schrift.umbruch(hinweis, platz, KLEIN));
        }
        platzFuer((was.size() + 1) * GROESSE * 1.35f + klein.size() * KLEIN * 1.35f);
        y -= GROESSE * 1.6f;
        schreibe(Integer.toString(nummer), LINKS, false);
        LocalDate datum = beleg.dokument().datum();
        schreibe(datum == null ? "" : TAG.format(datum), SPALTE_TAG, false);
        String betrag = beleg.betrag() == null ? "ohne Betrag" : euro(beleg.betrag());
        schreibe(betrag, RECHTS - schrift.breite(betrag, GROESSE), false);
        for (int i = 0; i < was.size(); i++) {
            y -= i == 0 ? 0 : GROESSE * 1.35f;
            schreibe(was.get(i), SPALTE_WAS, false);
        }
        for (String hinweis : klein) {
            y -= KLEIN * 1.35f;
            schreibe(hinweis, SPALTE_WAS, KLEIN, false);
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

    private void ueberschrift(String text) throws IOException {
        // Mindestens ein Eintrag soll noch darunter passen.
        platzFuer(UEBERSCHRIFT * 2.4f + GROESSE * 4);
        y -= UEBERSCHRIFT;
        absatz(text, UEBERSCHRIFT, true);
    }

    private void absatz(String text, float groesse, boolean fett) throws IOException {
        for (String zeile : schrift.umbruch(sauber(text), RECHTS - LINKS, groesse)) {
            platzFuer(groesse * 1.4f);
            y -= groesse * 1.4f;
            schreibe(zeile, LINKS, groesse, fett);
        }
        y -= groesse * 0.4f;
    }

    private String sauber(String text) {
        return schrift.darstellbar(text.replaceAll("\\s", " "));
    }

    private void linie() throws IOException {
        y -= GROESSE * 0.6f;
        stift.setLineWidth(0.5f);
        stift.moveTo(SPALTE_WAS, y);
        stift.lineTo(RECHTS, y);
        stift.stroke();
        y -= GROESSE * 1.3f;
    }

    private void schreibe(String text, float x, boolean fett) throws IOException {
        schreibe(text, x, GROESSE, fett);
    }

    private void schreibe(String text, float x, float groesse, boolean fett) throws IOException {
        stift.beginText();
        schrift.waehle(stift, groesse, fett);
        stift.newLineAtOffset(x, y);
        stift.showText(text);
        stift.endText();
    }

    private void platzFuer(float hoehe) throws IOException {
        if (y - hoehe < UNTEN) {
            stift.close();
            stift = neueSeite();
        }
    }

    private PDPageContentStream neueSeite() throws IOException {
        PDPage blatt = new PDPage(PDRectangle.A4);
        pdf.addPage(blatt);
        y = PDRectangle.A4.getHeight() - OBEN;
        return new PDPageContentStream(pdf, blatt);
    }

    private void zaehleSeiten(int jahr) throws IOException {
        int alle = pdf.getNumberOfPages();
        for (int i = 0; i < alle && alle > 1; i++) {
            try (PDPageContentStream fuss =
                    new PDPageContentStream(pdf, pdf.getPage(i), PDPageContentStream.AppendMode.APPEND, true, true)) {
                fuss.beginText();
                schrift.waehle(fuss, KLEIN, false);
                fuss.newLineAtOffset(LINKS, UNTEN / 2);
                fuss.showText("Steuermappe " + jahr + ", Seite " + (i + 1) + " von " + alle);
                fuss.endText();
            }
        }
    }
}
