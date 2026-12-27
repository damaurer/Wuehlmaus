package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.ERechnung.Angabe;
import io.github.damaurer.wuehlmaus.texte.ERechnung.Feld;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Anlage;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Beteiligter;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Bezug;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Konto;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Partei;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Position;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Steuer;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Summen;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Zahlung;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Zeitraum;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Zuschlag;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Eine E-Rechnung als Text zum Lesen. Abschnitte beginnen nach einer Leerzeile mit ihrer Überschrift, Angaben stehen
 * als {@code Name: Wert} in einer Zeile. So zeigt sie auch die Oberfläche.
 *
 * <p>Bleibt auf Deutsch wie jeder Text eines Dokuments, denn auch Suche und LLM lesen ihn.
 *
 * @param text schon so aufgeräumt, wie {@link Textsammler} es täte. Die Stellen in {@code angaben} gelten deshalb
 */
record Rechnungsansicht(String text, List<Angabe> angaben) {

    private static final Pattern ZAHL = Pattern.compile("[-+]?\\d{1,18}(?:\\.\\d{1,18})?");

    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.uuuu");

    private static final Pattern IBAN = Pattern.compile("[A-Z]{2}\\d{2}[A-Z0-9]{11,30}");

    /** So schreibt XRechnung Skonto vor, damit Programme es lesen können. */
    private static final Pattern SKONTO =
            Pattern.compile("#SKONTO#TAGE=(\\d{1,4})#PROZENT=(\\d{1,3}\\.\\d{1,2})#(?:BASISBETRAG=(-?[\\d.]{1,20})#)?");

    /** Codes aus UN/ECE Rec. 20 und 21, die auf Rechnungen an Haushalte vorkommen. Andere stehen als Code da. */
    private static final Map<String, String> EINHEITEN = Map.ofEntries(
            Map.entry("C62", "Stück"),
            Map.entry("H87", "Stück"),
            Map.entry("EA", "Stück"),
            Map.entry("XPP", "Stück"),
            Map.entry("PCE", "Stück"),
            Map.entry("LS", "pauschal"),
            Map.entry("MIN", "Min."),
            Map.entry("HUR", "Std."),
            Map.entry("DAY", "Tage"),
            Map.entry("WEE", "Wochen"),
            Map.entry("MON", "Monate"),
            Map.entry("ANN", "Jahre"),
            Map.entry("GRM", "g"),
            Map.entry("KGM", "kg"),
            Map.entry("TNE", "t"),
            Map.entry("MTR", "m"),
            Map.entry("KMT", "km"),
            Map.entry("MTK", "m²"),
            Map.entry("MTQ", "m³"),
            Map.entry("LTR", "l"),
            Map.entry("KWH", "kWh"),
            Map.entry("P1", "%"));

    /** Codes aus UNTDID 4461 */
    private static final Map<String, String> ZAHLUNGSARTEN = Map.ofEntries(
            Map.entry("10", "Bar"),
            Map.entry("20", "Scheck"),
            Map.entry("30", "Überweisung"),
            Map.entry("31", "Überweisung"),
            Map.entry("42", "Überweisung"),
            Map.entry("48", "Karte"),
            Map.entry("49", "Lastschrift"),
            Map.entry("54", "Kreditkarte"),
            Map.entry("55", "Debitkarte"),
            Map.entry("57", "Dauerauftrag"),
            Map.entry("58", "Überweisung"),
            Map.entry("59", "Lastschrift"),
            Map.entry("68", "Online-Zahlung"),
            Map.entry("97", "Verrechnung"));

    static Rechnungsansicht von(Rechnungsinhalt inhalt) {
        Schreiber schreiber = new Schreiber(inhalt.waehrung());
        schreiber.schreibe(inhalt);
        return new Rechnungsansicht(schreiber.text.toString(), List.copyOf(schreiber.angaben));
    }

    private static final class Schreiber {

        private final StringBuilder text = new StringBuilder();
        private final List<Angabe> angaben = new ArrayList<>();
        private final String waehrung;
        /** Erscheint erst mit der ersten Zeile darunter. */
        private @Nullable String ueberschrift;

        Schreiber(String waehrung) {
            this.waehrung = waehrung;
        }

        void schreibe(Rechnungsinhalt inhalt) {
            boolean lastschrift = lastschrift(inhalt.zahlung());
            abschnitt(titel(inhalt));
            angabe("Rechnungsnummer", Feld.RECHNUNGSNUMMER, inhalt.nummer());
            tag("Rechnungsdatum", Feld.RECHNUNGSDATUM, inhalt.datum());
            inhalt.leistungsdaten().stream().distinct().forEach(tag -> tag("Geliefert oder geleistet am", null, tag));
            zeitraum("Zeitraum", inhalt.zeitraum());
            for (Bezug bezug : inhalt.bezuege()) {
                angabe(bezug.name(), bezug.feld(), bezug.wert());
            }

            abschnitt("Zahlung");
            geld(
                    inhalt.gutschrift() ? "Gutschriftsbetrag" : "Zahlbetrag",
                    Feld.ZAHLBETRAG,
                    inhalt.summen().zahlbetrag());
            for (String tag : inhalt.zahlung().faellig()) {
                tag(lastschrift ? "Abbuchung am" : "Zahlbar bis", lastschrift ? Feld.ABBUCHUNG : Feld.FAELLIG, tag);
            }
            zahlung(inhalt.zahlung());

            partei("Aussteller", inhalt.aussteller(), Feld.AUSSTELLER);
            partei("Empfänger", inhalt.empfaenger(), Feld.EMPFAENGER);
            for (Beteiligter beteiligter : inhalt.weitere()) {
                partei(beteiligter.rolle(), beteiligter.partei(), null);
            }

            if (!inhalt.positionen().isEmpty()) {
                abschnitt("Positionen");
                inhalt.positionen().forEach(this::position);
            }
            summen(inhalt);

            abschnitt("Hinweise");
            inhalt.hinweise().forEach(this::zeile);
            abschnitt("Anlagen");
            inhalt.anlagen().forEach(this::anlage);
        }

        private static String titel(Rechnungsinhalt inhalt) {
            return switch (inhalt.art()) {
                case "326" -> "Teilrechnung";
                case "384" -> "Korrigierte Rechnung";
                case "386" -> "Vorauszahlungsrechnung";
                case "389" -> "Gutschrift im Gutschriftsverfahren";
                default -> inhalt.gutschrift() ? "Gutschrift" : "Rechnung";
            };
        }

        private static boolean lastschrift(Zahlung zahlung) {
            return !zahlung.abbuchungVon().isEmpty()
                    || !zahlung.mandat().isEmpty()
                    || zahlung.arten().contains("49")
                    || zahlung.arten().contains("59");
        }

        private void zahlung(Zahlung zahlung) {
            angabe(
                    "Zahlungsart",
                    null,
                    zahlung.arten().stream()
                            .map(code -> ZAHLUNGSARTEN.getOrDefault(code, ""))
                            .filter(name -> !name.isEmpty())
                            .distinct()
                            .collect(Collectors.joining(", ")));
            for (Konto konto : zahlung.konten()) {
                angabe("Kontoinhaber", null, konto.inhaber());
                iban("IBAN", Feld.IBAN, konto.iban());
                angabe("BIC", null, konto.bic());
            }
            zahlung.karten().forEach(karte -> angabe("Karte", null, karte));
            angabe("Verwendungszweck", Feld.VERWENDUNGSZWECK, zahlung.verwendungszweck());
            iban("Abgebucht von IBAN", Feld.IBAN_ABBUCHUNG, zahlung.abbuchungVon());
            angabe("Mandatsreferenz", Feld.MANDATSREFERENZ, zahlung.mandat());
            angabe("Gläubiger-Identifikationsnummer", Feld.GLAEUBIGER_ID, zahlung.glaeubigerId());
            zahlung.bedingungen().stream().map(this::bedingung).forEach(this::zeile);
        }

        private String bedingung(String zeile) {
            Matcher skonto = SKONTO.matcher(zeile);
            return skonto.matches()
                    ? "%s %% Skonto bei Zahlung innerhalb von %s Tagen%s"
                            .formatted(
                                    zahl(skonto.group(2)),
                                    skonto.group(1),
                                    skonto.group(3) == null ? "" : ", auf " + geld(skonto.group(3)))
                    : zeile;
        }

        /** @param feld nur beim Aussteller und Empfänger, dann zählen auch ihre Nummern */
        private void partei(String rolle, Partei partei, @Nullable Feld feld) {
            boolean aussteller = feld == Feld.AUSSTELLER;
            abschnitt(rolle);
            angabe("Name", feld, partei.name());
            angabe("Handelsname", null, partei.handelsname());
            angabe("Anschrift", null, String.join(", ", partei.anschrift()));
            angabe("Kontakt", null, String.join(", ", partei.kontakt()));
            boolean empfaenger = feld == Feld.EMPFAENGER;
            angabe(empfaenger ? "Kundennummer" : "Nummer", empfaenger ? Feld.KUNDENNUMMER : null, partei.kennung());
            angabe("Weitere Kennungen", null, String.join(", ", partei.weitereKennungen()));
            angabe("Steuernummer", aussteller ? Feld.STEUERNUMMER : null, partei.steuernummer());
            angabe(
                    "Umsatzsteuer-Identifikationsnummer",
                    aussteller ? Feld.UMSATZSTEUER_ID : null,
                    partei.umsatzsteuerId());
            partei.beschreibung().forEach(this::zeile);
        }

        private void position(Position position) {
            // Ohne Namen bliebe eine leere Überschrift, und das Aufräumen verschöbe alle Stellen dahinter.
            String name = position.name().isEmpty() ? "Position" : position.name();
            abschnitt(position.nr().isEmpty() ? name : position.nr() + ". " + name);
            position.einzelheiten().forEach(this::zeile);
            zeitraum("Zeitraum", position.zeitraum());
            angabe("Menge", null, verbinde(zahl(position.menge()), einheit(position.einheit())));
            if (!position.preis().isEmpty()) {
                boolean jeEines =
                        position.preisJe().isEmpty() || zahl(position.preisJe()).equals("1");
                angabe(
                        "Einzelpreis",
                        null,
                        geld(position.preis()) + (jeEines ? "" : " je " + zahl(position.preisJe())));
            }
            position.zuschlaege().forEach(this::zuschlag);
            geld("Nettobetrag", null, position.betrag());
            if (!position.steuersatz().isEmpty()) {
                angabe("Steuersatz", null, zahl(position.steuersatz()) + " %");
            }
        }

        private void summen(Rechnungsinhalt inhalt) {
            Summen summen = inhalt.summen();
            abschnitt("Summen");
            geld("Summe der Positionen", null, summen.positionen());
            inhalt.zuschlaege().forEach(this::zuschlag);
            geld("Betrag ohne Umsatzsteuer", Feld.NETTOBETRAG, summen.netto());
            for (Steuer steuer : inhalt.steuern()) {
                geld(
                        "Davon %s %% Umsatzsteuer auf %s"
                                .formatted(
                                        steuer.satz().isEmpty() ? "0" : zahl(steuer.satz()), geld(steuer.grundlage())),
                        null,
                        steuer.betrag());
                angabe("Grund der Steuerbefreiung", null, steuer.befreiung());
            }
            geld("Umsatzsteuer", Feld.UMSATZSTEUER, summen.steuer());
            geld("Rechnungsbetrag", Feld.RECHNUNGSBETRAG, summen.brutto());
            geldAusserNull("Schon gezahlt", summen.gezahlt());
            geldAusserNull("Rundung", summen.rundung());
        }

        private void zuschlag(Zuschlag zuschlag) {
            String name = zuschlag.nachlass() ? "Nachlass" : "Zuschlag";
            String prozent = zuschlag.prozent().isEmpty() ? "" : zahl(zuschlag.prozent()) + " %";
            String dazu = verbinde(prozent, zuschlag.grund());
            geld(dazu.isEmpty() ? name : name + " (" + dazu + ")", null, zuschlag.betrag());
        }

        private void anlage(Anlage anlage) {
            zeile(verbinde(anlage.name(), anlage.adresse())
                    + (anlage.eingebettet() ? " (steckt in der Rechnungsdatei)" : ""));
        }

        private void abschnitt(String titel) {
            if (ueberschrift != null && ueberschrift.equals("Positionen")) {
                // Hat selbst keine Zeilen, die erste Position folgt gleich.
                schreibeUeberschrift();
            }
            ueberschrift = titel;
        }

        private void schreibeUeberschrift() {
            if (ueberschrift != null) {
                text.append(text.isEmpty() ? "" : "\n\n").append(ueberschrift);
                ueberschrift = null;
            }
        }

        private void zeile(String roh) {
            String inhalt = roh.strip();
            if (!inhalt.isEmpty()) {
                schreibeUeberschrift();
                text.append('\n').append(inhalt);
            }
        }

        private void angabe(String name, @Nullable Feld feld, String wert) {
            angabe(name, feld, wert, wert);
        }

        private void angabe(String name, @Nullable Feld feld, String wert, String vergleichswert) {
            if (wert.isEmpty()) {
                return;
            }
            zeile(name + ": " + wert);
            if (feld != null) {
                angaben.add(new Angabe(feld, wert, vergleichswert, text.length() - wert.length(), text.length()));
            }
        }

        /** Gruppen zu vier Zeichen wie auf Papier. */
        private void iban(String name, Feld feld, String wert) {
            String kurz = wert.replace(" ", "").toUpperCase(Locale.ROOT);
            boolean iban = IBAN.matcher(kurz).matches();
            // Außerhalb Europas gibt es auch andere Kontonummern.
            angabe(
                    iban ? name : "Kontonummer",
                    iban ? feld : null,
                    iban ? kurz.replaceAll("(.{4})(?=.)", "$1 ") : wert,
                    kurz);
        }

        private void geld(String name, @Nullable Feld feld, String wert) {
            Optional<BigDecimal> zahl = alsZahl(wert);
            angabe(
                    name,
                    zahl.isPresent() ? feld : null,
                    geld(wert),
                    zahl.map(z -> z.setScale(2, RoundingMode.HALF_UP).toPlainString())
                            .orElse(wert));
        }

        private void geldAusserNull(String name, String wert) {
            if (alsZahl(wert).filter(zahl -> zahl.signum() == 0).isEmpty()) {
                geld(name, null, wert);
            }
        }

        /** Einzelpreise haben manchmal mehr als zwei Stellen hinter dem Komma. */
        private String geld(String wert) {
            return wert.isEmpty()
                    ? ""
                    : verbinde(
                            alsZahl(wert).map(zahl -> format("#,##0.00", zahl)).orElse(wert), waehrung);
        }

        private void tag(String name, @Nullable Feld feld, String wert) {
            Optional<LocalDate> tag = alsTag(wert);
            angabe(
                    name,
                    tag.isPresent() ? feld : null,
                    Rechnungsansicht.tag(wert),
                    tag.map(LocalDate::toString).orElse(wert));
        }

        private void zeitraum(String name, Zeitraum zeitraum) {
            String von = Rechnungsansicht.tag(zeitraum.von());
            String bis = Rechnungsansicht.tag(zeitraum.bis());
            angabe(name, null, von.isEmpty() || bis.isEmpty() ? von + bis : von + " bis " + bis);
        }
    }

    /** Der Tag, wie man ihn hier schreibt, oder unverändert, was kein Tag ist. */
    static String tag(String wert) {
        return alsTag(wert).map(TAG::format).orElse(wert);
    }

    private static String einheit(String code) {
        return EINHEITEN.getOrDefault(code, code);
    }

    private static String verbinde(String erstes, String zweites) {
        return erstes.isEmpty() || zweites.isEmpty() ? erstes + zweites : erstes + " " + zweites;
    }

    private static String zahl(String wert) {
        return alsZahl(wert).map(zahl -> format("#,##0", zahl)).orElse(wert);
    }

    private static String format(String muster, BigDecimal zahl) {
        DecimalFormat format = new DecimalFormat(muster, DecimalFormatSymbols.getInstance(Locale.GERMANY));
        format.setMaximumFractionDigits(18);
        return format.format(zahl);
    }

    private static Optional<BigDecimal> alsZahl(String wert) {
        return ZAHL.matcher(wert).matches() ? Optional.of(new BigDecimal(wert)) : Optional.empty();
    }

    /** {@code 2026-08-09}, auch mit Zeitzone dahinter, oder {@code 20260809} */
    private static Optional<LocalDate> alsTag(String wert) {
        try {
            if (wert.matches("\\d{8}")) {
                return Optional.of(LocalDate.parse(wert, DateTimeFormatter.BASIC_ISO_DATE));
            }
            return wert.matches("\\d{4}-\\d{2}-\\d{2}.{0,20}")
                    ? Optional.of(LocalDate.parse(wert.substring(0, 10)))
                    : Optional.empty();
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
