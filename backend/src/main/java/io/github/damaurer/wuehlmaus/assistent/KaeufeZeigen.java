package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Lesen;
import io.github.damaurer.wuehlmaus.assistent.Sprungziel.Schreibenziel;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Garantie;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Garantiefund;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Kauf;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Unterlage;
import io.github.damaurer.wuehlmaus.kaeufe.Kaeufe.Unterlagenart;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** „Die Waschmaschine ist kaputt“ liefert Beleg, Garantieende, Anleitung und den Weg zur Reklamation. */
@Component
class KaeufeZeigen implements Lesen {

    /** Die übrigen stehen auf der Seite. */
    private static final int GENANNT_HOECHSTENS = 5;

    /** So heißt in den Texten, was fehlt. */
    private static final String LEER = "leer";

    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private static final String WAS = "(?<was>[^,:;?]{2,60}?)";
    private static final String FUELLSEL =
            "(?: (?:leider|jetzt|schon|wieder|plötzlich|heute|auf einmal|seit gestern|noch))*";
    private static final String WAS_NUN =
            "(?:[,.!?]? (?:und )?(?:was (?:nun|jetzt|tun|(?:kann|soll|muss) ich(?: jetzt)? tun|mache ich(?: jetzt)?)"
                    + "|(?:habe ich|haben wir|ist da|gibt es)(?: da)?(?: noch)? garantie(?: drauf| darauf)?))?";
    private static final String GARANTIE = "(?:garantie|gewährleistung|herstellergarantie)";
    private static final String NOCH = "(?: (?:noch|eigentlich|denn|da))*";

    private static final List<Pattern> KAPUTT = Auftrag.muster(
            Auftrag.KEINE_FRAGE + WAS + " (?:ist|sind)" + FUELLSEL
                    + " (?:kaputt|defekt|hinüber|hin|im eimer|ausgefallen|beschädigt|undicht)(?: gegangen)?" + WAS_NUN,
            Auftrag.KEINE_FRAGE + WAS + " (?:geht|gehen|funktioniert|funktionieren|läuft|laufen|startet|starten|tut es)"
                    + FUELLSEL + " nicht(?: mehr)?(?: an| richtig)?" + WAS_NUN,
            Auftrag.KEINE_FRAGE + WAS + " hat" + FUELLSEL + " (?:einen|ein) (?:defekt|schaden|fehler|mangel)" + WAS_NUN,
            Auftrag.KEINE_FRAGE + WAS + " (?:geht|ging) " + "(?:schon )?(?:wieder )?kaputt" + WAS_NUN);

    private static final List<Pattern> GARANTIEFRAGE = Auftrag.muster(
            "(?:habe ich|haben wir|gibt es|ist)" + NOCH + " " + GARANTIE + " (?:auf|für|bei) " + WAS,
            "(?:hat|haben) " + WAS + NOCH + " " + GARANTIE,
            "(?:ist|sind) " + WAS + NOCH + " in der " + GARANTIE,
            "(?:wie lange|bis wann) (?:habe ich|haben wir|gibt es|gilt|läuft|geht)" + NOCH + " (?:die |unsere |meine )?"
                    + GARANTIE + " (?:auf|für|bei|von) " + WAS,
            "(?:wie lange|bis wann) (?:hat|haben) " + WAS + NOCH + " " + GARANTIE,
            "wann (?:läuft|endet|ist)" + NOCH + " (?:die |unsere |meine )?" + GARANTIE + " (?:auf|für|bei|von|der|des) "
                    + WAS + "(?: ab| aus| vorbei| zu ende)?",
            "(?:die )?" + GARANTIE + " (?:auf|für|der|des) " + WAS);

    private static final List<Pattern> LISTE = Auftrag.muster(
            Auftrag.BITTE + "(?:öffne|zeige?)(?: mir| uns)?(?: bitte)? (?:(?:die|meine|unsere|alle) )*"
                    + "(?:käufe|garantien|käufe und garantien)(?: an)?",
            "(?:meine |unsere |die )?(?:käufe und garantien|garantien)",
            "(?:welche|was für) garantien (?:habe ich|haben wir|laufen|gelten|gibt es)" + NOCH,
            "(?:worauf|auf was) (?:habe ich|haben wir|ist)" + NOCH + " " + GARANTIE,
            "(?:welche|was für) (?:geräte|sachen|dinge) (?:habe ich|haben wir) gekauft");

    private final Kaeufe kaeufe;
    private final Kaufbezug bezug;

    KaeufeZeigen(Kaeufe kaeufe, Kaufbezug bezug) {
        this.kaeufe = kaeufe;
        this.bezug = bezug;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Zeig mir meine Käufe und Garantien",
                "Welche Garantien haben wir noch?",
                "Worauf haben wir noch Garantie?");
    }

    @Override
    public @Nullable Auskunft lies(Auftrag auftrag) {
        String was = was(auftrag, KAPUTT);
        boolean kaputt = was != null;
        if (was == null) {
            was = was(auftrag, GARANTIEFRAGE);
        }
        if (was != null) {
            List<Kauf> gemeint = bezug.finde(auftrag, was);
            return switch (gemeint.size()) {
                // Dann hilft vielleicht die Suche in allen Dokumenten.
                case 0 -> null;
                case 1 -> einer(gemeint.getFirst(), kaputt);
                default -> mehrere(gemeint, Text.von("chat.kauf.welcher", "anzahl", gemeint.size()));
            };
        }
        if (!auftrag.passtZu(LISTE)) {
            return null;
        }
        List<Kauf> alle = kaeufe.liste(auftrag.ich(), Vorfilter.von(auftrag.ich()));
        return alle.isEmpty()
                ? new Auskunft(Text.von("chat.kauf.keine"), List.of(), List.of(), Sprungziel.KAEUFE)
                : mehrere(alle, Text.von("chat.kauf.liste", "anzahl", alle.size()));
    }

    private static @Nullable String was(Auftrag auftrag, List<Pattern> alle) {
        return alle.stream()
                .map(muster -> muster.matcher(auftrag.text()))
                .filter(Matcher::matches)
                .map(treffer -> treffer.group("was"))
                .findFirst()
                .orElse(null);
    }

    private static Auskunft einer(Kauf kauf, boolean kaputt) {
        List<Text> zeilen = new ArrayList<>();
        zeilen.add(Text.von(
                "chat.kauf.beleg",
                "titel",
                kauf.beleg().titel(),
                "nummer",
                nummer(kauf.beleg()),
                "tag",
                tag(kauf.gekauftAm()),
                "haendler",
                kauf.beleg().absender() == null ? LEER : kauf.beleg().absender()));
        zeilen.addAll(garantie(kauf.garantie()));
        zeilen.addAll(unterlagen(kauf));
        if (kaputt) {
            zeilen.add(
                    kauf.reklamierbar()
                            ? Text.von("chat.kauf.reklamation")
                            : Text.von("chat.kauf.reklamationOhneHaendler"));
        }
        List<Dokument> gezeigt = new ArrayList<>(List.of(kauf.beleg()));
        kauf.unterlagen().forEach(unterlage -> gezeigt.add(unterlage.dokument()));
        boolean zurReklamation = kaputt && kauf.reklamierbar();
        return new Auskunft(
                Text.von("chat.kauf.einer", "name", kauf.name(), "zeilen", zeilen),
                gezeigt,
                List.of(),
                zurReklamation ? Sprungziel.SCHREIBEN : Sprungziel.KAEUFE,
                zurReklamation ? new Schreibenziel(kauf.beleg().nummer(), Schreibenart.REKLAMATION) : null);
    }

    private static List<Text> garantie(Garantie garantie) {
        List<Text> zeilen = new ArrayList<>();
        if (garantie.eingetragenBis() != null) {
            zeilen.add(Text.von(
                    "chat.kauf.eingetragen",
                    "tag",
                    tag(garantie.eingetragenBis()),
                    "vorbei",
                    String.valueOf(garantie.eingetragenAbgelaufen())));
        }
        for (Garantiefund fund : garantie.funde()) {
            zeilen.add(Text.von(
                    "chat.kauf.garantie",
                    "art",
                    fund.art().name(),
                    "tag",
                    tag(fund.bis()),
                    "monate",
                    fund.monate() == null ? 0 : fund.monate(),
                    "vorbei",
                    String.valueOf(fund.abgelaufen()),
                    "beginn",
                    fund.beginn() == null ? LEER : fund.beginn().name(),
                    "wortlaut",
                    fund.wortlaut(),
                    "nummer",
                    Long.toString(fund.nummer()),
                    "seite",
                    fund.seite()));
        }
        return zeilen.isEmpty() ? List.of(Text.von("chat.kauf.unbekannt")) : zeilen;
    }

    private static List<Text> unterlagen(Kauf kauf) {
        List<Text> zeilen = new ArrayList<>();
        for (Unterlage unterlage : kauf.unterlagen()) {
            zeilen.add(Text.von(
                    "chat.kauf.unterlage",
                    "art",
                    unterlage.art().name(),
                    "titel",
                    unterlage.dokument().titel(),
                    "nummer",
                    nummer(unterlage.dokument())));
        }
        if (kauf.unterlagen().stream().noneMatch(unterlage -> unterlage.art() == Unterlagenart.ANLEITUNG)) {
            zeilen.add(Text.von("chat.kauf.ohneAnleitung"));
        }
        if (!kauf.vorschlaege().isEmpty()) {
            zeilen.add(Text.von(
                    "chat.kauf.vorschlaege", "anzahl", kauf.vorschlaege().size()));
        }
        return zeilen;
    }

    private static Auskunft mehrere(List<Kauf> alle, Text anfang) {
        List<Kauf> genannt = alle.subList(0, Math.min(alle.size(), GENANNT_HOECHSTENS));
        return new Auskunft(
                Text.von(
                        "chat.kauf.mehrere",
                        "anfang",
                        anfang,
                        "zeilen",
                        genannt.stream().map(KaeufeZeigen::zeile).toList(),
                        "weitere",
                        alle.size() - genannt.size()),
                List.of(),
                genannt.stream().map(Kauf::beleg).toList(),
                Sprungziel.KAEUFE);
    }

    private static Text zeile(Kauf kauf) {
        LocalDate bis = kauf.garantie().eingetragenBis();
        boolean vorbei = kauf.garantie().eingetragenAbgelaufen();
        String wie = bis == null ? "UNBEKANNT" : "EINDEUTIG";
        if (bis == null && kauf.garantie().funde().size() == 1) {
            Garantiefund fund = kauf.garantie().funde().getFirst();
            bis = fund.bis();
            vorbei = fund.abgelaufen();
            wie = bis == null ? "MEHRERES" : fund.art().name();
        } else if (bis == null && !kauf.garantie().unbekannt()) {
            wie = "MEHRERES";
        }
        return Text.von(
                "chat.kauf.zeile",
                "name",
                kauf.name(),
                "nummer",
                nummer(kauf.beleg()),
                "wie",
                wie,
                "tag",
                tag(bis),
                "vorbei",
                String.valueOf(vorbei));
    }

    private static String nummer(Dokument dokument) {
        return Long.toString(dokument.nummer());
    }

    private static String tag(@Nullable LocalDate tag) {
        return tag == null ? LEER : TAG.format(tag);
    }
}
