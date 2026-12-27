package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.ERechnung.Feld;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Eine E-Rechnung, wie sie in den Daten steht, egal in welchem Format. Beträge und Tage sind noch nicht umgeformt.
 * Was fehlt, ist leer.
 *
 * @param art Code aus UNTDID 1001, zum Beispiel {@code 380}
 */
record Rechnungsinhalt(
        String format,
        boolean gutschrift,
        String art,
        String nummer,
        String datum,
        String waehrung,
        List<String> leistungsdaten,
        Zeitraum zeitraum,
        List<Bezug> bezuege,
        Partei aussteller,
        Partei empfaenger,
        List<Beteiligter> weitere,
        List<Position> positionen,
        List<Zuschlag> zuschlaege,
        List<Steuer> steuern,
        Summen summen,
        Zahlung zahlung,
        List<String> hinweise,
        List<Anlage> anlagen) {

    record Zeitraum(String von, String bis) {}

    /** @param feld fehlt, wenn sich niemand diese Nummer merken muss */
    record Bezug(String name, @Nullable Feld feld, String wert) {}

    /**
     * @param kennung unter der Nummer führt der Aussteller den Empfänger, oder umgekehrt
     * @param weitereKennungen zum Beispiel aus dem Handelsregister
     */
    record Partei(
            String name,
            String handelsname,
            List<String> anschrift,
            List<String> kontakt,
            String kennung,
            List<String> weitereKennungen,
            String steuernummer,
            String umsatzsteuerId,
            List<String> beschreibung) {}

    /** @param rolle zum Beispiel {@code Lieferung an} */
    record Beteiligter(String rolle, Partei partei) {}

    record Position(
            String nr,
            String name,
            List<String> einzelheiten,
            String menge,
            String einheit,
            String preis,
            String preisJe,
            String steuersatz,
            Zeitraum zeitraum,
            List<Zuschlag> zuschlaege,
            String betrag) {}

    /** @param nachlass wird abgezogen */
    record Zuschlag(boolean nachlass, String grund, String prozent, String betrag) {}

    record Steuer(String satz, String grundlage, String betrag, String befreiung) {}

    record Summen(
            String positionen,
            String netto,
            String steuer,
            String brutto,
            String gezahlt,
            String rundung,
            String zahlbetrag) {}

    /**
     * @param konten dorthin ist zu zahlen
     * @param karten damit ist gezahlt, die Nummer ist gekürzt
     */
    record Zahlung(
            List<String> arten,
            List<String> faellig,
            List<Konto> konten,
            List<String> karten,
            String verwendungszweck,
            String abbuchungVon,
            String mandat,
            String glaeubigerId,
            List<String> bedingungen) {}

    record Konto(String inhaber, String iban, String bic) {}

    /** @param eingebettet liegt in der Rechnung, statt nur genannt zu sein */
    record Anlage(String name, String adresse, boolean eingebettet) {}
}
