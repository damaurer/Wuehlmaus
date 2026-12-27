package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.zahlungen.Kontovergleich;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlung;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlung.Hindernis;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlungen;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Sagt, womit eine Rechnung zu bezahlen ist, und wo der GiroCode dazu steht. */
@Component
class ZahlungZeigen implements Lesen {

    private static final String BEISPIEL = "Zeig mir den GiroCode für Dokument 12.";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            Auftrag.BITTE
                    + "(?:zeige?|gib|erstelle?|mache?)(?: mir| uns)?(?: bitte)? (?:den |einen )?(?:giro|qr)[- ]?code"
                    + " (?:für|zu|zum|zur|von) (?<was>.+)",
            "wie (?:bezahle|zahle|überweise|begleiche) ich (?<was>.+)",
            "(?:ich (?:möchte|will|muss)|wir (?:möchten|wollen|müssen))(?: bitte)?(?: jetzt)? (?<was>.+?)"
                    + " (?:bezahlen|überweisen|begleichen)");

    private final Dokumente dokumente;
    private final Zahlungen zahlungen;

    ZahlungZeigen(Dokumente dokumente, Zahlungen zahlungen) {
        this.dokumente = dokumente;
        this.zahlungen = zahlungen;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Ich möchte Dokument 12 bezahlen",
                "Wie überweise ich Dokument 12?",
                "Mach mir einen QR-Code für Dokument 12");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        for (Pattern muster : MUSTER) {
            Matcher treffer = muster.matcher(auftrag.text());
            if (treffer.matches()) {
                return lies(auftrag, Rechnungsbezug.aus(treffer.group("was"), auftrag));
            }
        }
        return null;
    }

    private @Nullable Auskunft lies(Auftrag auftrag, Dokumentbezug bezug) {
        List<Dokument> gemeint = bezug.findeEigeneZuerst(dokumente, auftrag);
        if (bezug.titel() != null) {
            // „Ich muss die Miete bezahlen“ meint nicht die Mieterhöhung, in der kein Konto steht.
            gemeint = gemeint.stream()
                    .filter(dokument -> !zahlungen
                            .zu(auftrag.ich(), dokument.nummer())
                            .iban()
                            .wert()
                            .isEmpty())
                    .toList();
        }
        if (gemeint.isEmpty()) {
            return bezug.titel() == null
                    ? new Auskunft(Dokumentbezug.unbekannt(BEISPIEL), List.of(), List.of(), null)
                    : null;
        }
        if (gemeint.size() > 1) {
            return new Auskunft(
                    Dokumentbezug.welches(gemeint, BEISPIEL), List.of(), Dokumentbezug.genannt(gemeint), null);
        }
        Zahlung zahlung = zahlungen.zu(auftrag.ich(), gemeint.getFirst().nummer());
        return new Auskunft(text(zahlung), gemeint, genannt(zahlung.konto()), null);
    }

    /** Aus ihm stammt das bisherige Konto. */
    private static List<Dokument> genannt(@Nullable Kontovergleich konto) {
        return konto == null || konto.dokument() == null ? List.of() : List.of(konto.dokument());
    }

    private static Text text(Zahlung zahlung) {
        String titel = zahlung.dokument().titel();
        if (zahlung.hindernis() == Hindernis.GUTSCHRIFT) {
            return Text.von("chat.zahlung.gutschrift", "titel", titel);
        }
        if (zahlung.hindernis() == Hindernis.SCHON_BEZAHLT) {
            return Text.von("chat.zahlung.schonBezahlt", "titel", titel);
        }
        if (zahlung.frist() != null && zahlung.frist().erledigt() != null) {
            return Text.von("chat.bezahlt.schon", "titel", titel);
        }
        String iban = zahlung.iban().wert();
        String betrag = zahlung.betrag().wert();
        if (iban.isEmpty()) {
            return Text.von("chat.zahlung.nichts", "titel", titel);
        }
        List<Text> angaben = new ArrayList<>();
        if (!zahlung.empfaenger().wert().isEmpty()) {
            angaben.add(Text.von(
                    "chat.zahlung.empfaenger", "wert", zahlung.empfaenger().wert()));
        }
        angaben.add(Text.von("chat.zahlung.iban", "wert", iban.replaceAll("(.{4})(?=.)", "$1 ")));
        if (!betrag.isEmpty()) {
            angaben.add(Text.von(
                    "chat.zahlung.betrag", "wert", String.format(Locale.GERMANY, "%,.2f €", new BigDecimal(betrag))));
        }
        if (!zahlung.zweck().wert().isEmpty()) {
            angaben.add(Text.von("chat.zahlung.zweck", "wert", zahlung.zweck().wert()));
        }

        Text weiter = zahlung.code() != null
                ? Text.von("chat.zahlung.code")
                : zahlung.hindernis() == Hindernis.LAND
                        ? Text.von("chat.zahlung.land")
                        : Text.von("chat.zahlung.vergleichen");
        Kontovergleich konto = zahlung.konto();
        if (konto != null && konto.art() == Kontovergleich.Art.ABWEICHEND) {
            weiter = Text.von("chat.zahlung.neuesKonto").dann(weiter);
        } else if (konto != null && konto.art() == Kontovergleich.Art.ERSTES) {
            weiter = Text.von("chat.zahlung.erstesKonto").dann(weiter);
        }
        if (zahlung.abbuchung()) {
            weiter = Text.von("chat.zahlung.abbuchung").dann(weiter);
        }
        return Text.von(
                "chat.zahlung.antwort",
                "nummer",
                Long.toString(zahlung.dokument().nummer()),
                "titel",
                titel,
                "angaben",
                angaben,
                "weiter",
                weiter);
    }
}
