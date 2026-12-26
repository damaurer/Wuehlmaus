package io.github.damaurer.wuehlmaus.schreiben;

import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Die Vorlagen. Immer auf Deutsch, wie die Dokumente, um die es geht. */
final class Brieftexte {

    private static final String ANREDE = "Sehr geehrte Damen und Herren,\n\n";
    private static final String GRUSS = "\n\nMit freundlichen Grüßen";

    /** Steht dort, wo noch etwas fehlt. So geht das Schreiben nicht hinaus. */
    private static final String LUECKE = "…";

    private Brieftexte() {}

    /** @param worum Name des Vertrags oder Titel des Dokuments */
    static String betreff(Schreibenart art, String worum, Map<Brieffeld, String> werte) {
        return switch (art) {
            case KUENDIGUNG -> "Kündigung: " + worum;
            case REKLAMATION -> "Reklamation: " + worum;
            case AENDERUNG -> {
                boolean anschrift = werte.containsKey(Brieffeld.NEUE_ANSCHRIFT);
                boolean iban = werte.containsKey(Brieffeld.NEUE_IBAN);
                yield anschrift && iban
                        ? "Meine neue Anschrift und Bankverbindung"
                        : iban ? "Meine neue Bankverbindung" : "Meine neue Anschrift";
            }
        };
    }

    /** @param worum wie bei {@link #betreff} */
    static String text(Schreibenart art, String worum, Map<Brieffeld, String> werte) {
        return ANREDE
                + switch (art) {
                    case KUENDIGUNG -> kuendigung(worum, werte);
                    case REKLAMATION -> reklamation(worum, werte);
                    case AENDERUNG -> aenderung(werte);
                }
                + GRUSS;
    }

    private static String kuendigung(String worum, Map<Brieffeld, String> werte) {
        String vertrag = werte.containsKey(Brieffeld.VERTRAGSNUMMER) || werte.containsKey(Brieffeld.KUNDENNUMMER)
                ? "den oben genannten Vertrag"
                : "den Vertrag „" + worum + "“";
        String termin = werte.get(Brieffeld.TERMIN);
        return "hiermit kündige ich " + vertrag
                + (termin == null
                        ? " zum nächstmöglichen Termin."
                        : " fristgerecht zum " + termin + ", hilfsweise zum nächstmöglichen Termin.")
                + "\n\nBitte bestätigen Sie mir die Kündigung und den Tag, an dem der Vertrag endet, schriftlich."
                + "\n\nFalls Sie bisher von meinem Konto abbuchen, gilt das nur noch für Beträge bis zu diesem Tag.";
    }

    private static String reklamation(String worum, Map<Brieffeld, String> werte) {
        return "zu „" + worum + "“ habe ich eine Beanstandung:\n\n"
                + werte.getOrDefault(Brieffeld.ANLIEGEN, LUECKE)
                + "\n\nBitte prüfen Sie das und teilen Sie mir mit, wie Sie den Fehler beheben.";
    }

    private static String aenderung(Map<Brieffeld, String> werte) {
        String anschrift = werte.get(Brieffeld.NEUE_ANSCHRIFT);
        String iban = werte.get(Brieffeld.NEUE_IBAN);
        String ab = werte.get(Brieffeld.GUELTIG_AB);
        List<String> neu = new ArrayList<>();
        if (anschrift != null) {
            neu.add("Meine neue Anschrift:\n" + anschrift);
        }
        if (iban != null) {
            neu.add("Meine neue Bankverbindung:\nIBAN " + iban);
        }
        return "bitte ändern Sie meine Angaben" + (ab == null ? "" : " ab dem " + ab) + "."
                + "\n\n" + (neu.isEmpty() ? LUECKE : String.join("\n\n", neu))
                + "\n\nBitte bestätigen Sie mir die Änderung.";
    }

    /** Was unter dem Betreff steht, damit der Empfänger das Schreiben zuordnen kann. */
    static List<String> bezug(Map<Brieffeld, String> werte) {
        List<String> zeilen = new ArrayList<>();
        ergaenze(zeilen, "Vertragsnummer", werte.get(Brieffeld.VERTRAGSNUMMER));
        ergaenze(zeilen, "Kundennummer", werte.get(Brieffeld.KUNDENNUMMER));
        ergaenze(zeilen, "Rechnungsnummer", werte.get(Brieffeld.RECHNUNGSNUMMER));
        return zeilen;
    }

    private static void ergaenze(List<String> zeilen, String was, @Nullable String wert) {
        if (wert != null) {
            zeilen.add(was + ": " + wert);
        }
    }
}
