package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Einheit;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Feld;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Kosten;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Kuendigungsfrist;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Takt;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Termin;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Zeitpunkt;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Findet mit festen Mustern, was ein Dokument über einen Vertrag sagt: Kosten, Beginn, Laufzeit, Kündigungsfrist und
 * die Nummer, unter der auch andere Schreiben dazu laufen. Was mehrdeutig ist, lässt es weg. Ob das Dokument überhaupt
 * zu einem Vertrag gehört, entscheidet das Modul {@code vertraege}.
 */
final class Vertragsmuster {

    // Bausteine der Muster. Groß und klein macht keinen Unterschied.
    private static final String MONATSNAME = "(?:jan|feb|mär|mrz|apr|mai|jun|jul|aug|sep|okt|nov|dez)\\p{L}*";
    private static final String TAG =
            "(?<tag>\\d{1,2}\\.\\s?(?:\\d{1,2}\\.\\s?|" + MONATSNAME + "\\.?\\s)\\d{4})(?!\\d)";

    private static final List<String> ZAHLWOERTER =
            List.of("ein", "zwei", "drei", "vier", "fünf", "sechs", "sieben", "acht", "neun", "zehn", "elf", "zwölf");
    private static final String ZAHL =
            "(?<![\\p{L}\\d])(?<zahl>\\d{1,3}|ein(?:e[mnrs]?)?|vierundzwanzig|" + String.join("|", ZAHLWOERTER) + ")";
    /** Auch {@code 24-monatige} und {@code sechswöchige} */
    private static final String EINHEIT =
            "(?:kalender)?(?<einheit>tag|woche|wöch|monat|jahr)(?:ige[mnrs]?|e[ns]?|n|s)?(?!\\p{L})";

    private static final String DAUER = ZAHL + "[\\s-]{0,3}" + EINHEIT;

    // Sätze

    /** Leere Zeile oder Satzende. „31. Januar“ und „z. B.“ sind keines. */
    private static final Pattern SATZENDE = muster(
            "\\n[ \\t]*\\n|(?<=[.!?])(?<!(?<!\\p{L})\\p{L}\\.)(?<!(?<!\\p{L})(?:nr|ca|bzw|inkl|zzgl|mtl|mind|max)\\.)\\s+(?!"
                    + MONATSNAME + ")");

    // Nummern

    private static final String KENNUNG =
            "\\s?[:|]?\\s{0,10}(?<nummer>(?-i:[A-Z0-9]{1,8}(?:[ ./-]?[A-Z0-9]{1,12}){0,5}))(?![\\p{L}\\d])";
    private static final Pattern NUMMER =
            muster("(?<!\\p{L})(?:(?:vertrags?|versicherungs|policen?|darlehens|mitglieds)"
                    + "-?\\s?(?:nummer|nr\\.?|konto)|versicherungsschein(?:-?\\s?(?:nummer|nr\\.?))?)" + KENNUNG);
    private static final Pattern KUNDE = muster("(?<!\\p{L})kunden-?\\s?(?:nummer|nr\\.?)" + KENNUNG);

    /** Kürzere stehen auch in anderen Dokumenten. */
    private static final int NUMMER_MINDESTENS = 5;

    // Kosten

    private static final Pattern BETRAG = muster(
            "(?<![\\d.,])(?<ganze>\\d{1,3}(?:[.\\u00a0\\u202f]\\d{3})+|\\d{1,6})"
                    + "(?:,(?<cent>\\d{2})(?!\\d|\\s?%)(?:\\s?(?:€|EUR(?!\\p{L})|Euro))?|(?:,-+)?\\s?(?:€|EUR(?!\\p{L})|Euro))");

    /** Nur in diesem Stück vor einem Betrag steht, worum es geht. */
    private static final int SATZ_DAVOR = 120;

    private static final Map<Takt, Pattern> TAKT_DAVOR = takte(wort -> muster("(?<!\\p{L})(?:" + wort + ")"), true);
    private static final Map<Takt, Pattern> TAKT_DANACH = takte(
            wort -> muster(
                    "[ \\t]*(?:(?:brutto|netto|\\([^)\\n]{0,25}\\)|\\*)[ \\t]*)?(?:\\n(?=(?-i:im|pro|je|monatlich|jährlich)))?(?:"
                            + wort + ")(?!\\p{L})"),
            false);

    /** Das ist nicht, was der Vertrag kostet. */
    private static final Pattern KEINE_KOSTEN = muster("rente(?!n)|leistung(?!spreis)|summe|kindergeld|erstatt|zuschuss"
            + "|gutschrift|rabatt|nachlass|beteiligung|bonus|vorjahr|bisher|statt|kaution|vorauszahlung|höchst|maximal"
            + "|einmalig|verbrauch|(?<!\\p{L})bis(?: zu)?\\s*$");

    private static final Pattern EINNAHME = muster("gehalt|lohn|vergütung|arbeitsentgelt|verdienst");
    private static final Pattern GANZES = muster("gesamt|abschlag");
    private static final Pattern TEIL = muster("grundmiete|kaltmiete|nebenkosten|betriebskosten|grundpreis");

    // Zeiten

    private static final List<Pattern> BEGINN = List.of(
            muster("(?<!\\p{L})(?:vertrags|versicherungs|miet|lauf|unterrichts)?beginn(?:t|s)?"
                    + "(?:\\s(?:der|des|ihrer|ihres)\\s\\p{L}+)?[\\s:|]{1,12}(?:(?:am|ab|ist|der|dem|mit|zum)\\s){0,3}"
                    + TAG),
            muster("(?<!\\p{L})(?:wird|werden|erhält|erhalten|gilt|besteht|läuft|sind|ist)\\s(?:ab|seit)(?:\\sdem)?\\s"
                    + TAG),
            muster("(?<!\\p{L})(?:ab|seit)(?:\\sdem)?\\s" + TAG
                    + "\\s(?:sind|ist|besteht|gilt|läuft|beginnt|alle|einmal|zweimal|als)(?!\\p{L})"),
            muster("(?<!\\p{L})wird\\sam\\s" + TAG + ".{0,60}(?:geschaltet|aktiviert|bereitgestellt)"));

    private static final String LAUFZEIT = "(?<!\\p{L})(?:(?:mindest|erst|grund)?(?:vertrags)?-?laufzeit|vertragsdauer"
            + "|versicherungsdauer|mietzeit|mindestmietzeit)";
    private static final List<Pattern> LAUFZEITEN = List.of(
            muster(LAUFZEIT + "(?:[\\s:|]|(?:beträgt|von|ist|zunächst|mindestens|des|vertrags)(?!\\p{L})){1,8}"
                    + DAUER),
            muster(DAUER + "\\s(?:mindest|vertrags|mindestvertrags)?laufzeit"),
            muster("(?:für|auf)(?:\\s(?:die\\sdauer\\svon|mindestens|zunächst))*\\s" + DAUER
                    + "\\s(?:fest\\s)?(?:ab)?geschlossen"));
    private static final Pattern UNBEFRISTET = muster("(?<wert>unbestimmte\\s(?:zeit|dauer)|unbefristet)");
    private static final Pattern VERTRAG = muster("vertrag|verhältnis|laufzeit|mietzeit|mitgliedschaft");

    private static final Pattern VERLAENGERT = muster("verlänger");
    private static final List<Verlaengerung> VERLAENGERUNGEN = List.of(
            new Verlaengerung(
                    muster("um\\s(?:jeweils\\s)?" + DAUER.replace("[\\s-]{0,3}", "\\s(?:weitere[ns]?\\s)?")), null),
            new Verlaengerung(muster("um\\s(?:jeweils\\s)?weitere\\s" + DAUER), null),
            new Verlaengerung(muster("(?<wert>jedes\\sjahr|jährlich|von\\sjahr\\szu\\sjahr)"), 12),
            new Verlaengerung(muster("(?<wert>jeden\\smonat|monatlich|von\\smonat\\szu\\smonat)"), 1));

    // Kündigung

    private static final Pattern KUENDIGUNG = muster("künd(?:ig|bar)|austritt|austreten");
    private static final Pattern NICHT_FUER_UNS =
            muster("fristlos|außerordentlich|wichtige[mnr]\\sgrund|widerruf|verzug"
                    + "|während\\sder\\sprobezeit|(?:in|innerhalb)\\sder\\sprobezeit"
                    + "|(?:bank|anbieter|vermieter(?:in)?|versicherer|arbeitgeber(?:in)?|wir)\\sk(?:a|ö)nn"
                    + "|k(?:ann|önnen)\\s(?:wir|(?:die|der)\\s(?:bank|anbieter|vermieter|versicherer|arbeitgeber))");
    private static final String KEIN_ZEITRAUM = "(?<!(?:innerhalb\\svon|binnen|nach|ablauf\\svon)\\s)";
    private static final List<Pattern> FRISTEN = List.of(
            muster("frist.{0,40}?" + KEIN_ZEITRAUM + DAUER),
            muster(KEIN_ZEITRAUM + DAUER + "\\s(?:vor|zum)(?!\\p{L})"),
            muster("künd.{0,60}?" + KEIN_ZEITRAUM + DAUER));
    private static final Pattern OHNE_FRIST = muster("(?<wert>(?<wann>jederzeit|täglich|monatlich)\\skündbar)");
    private static final Pattern FRIST_IM_NAECHSTEN_SATZ = muster("(?:die|es\\sgilt\\seine)\\s(?:kündigungs)?frist.*");

    private static final Pattern TERMIN = muster("(?:(?<zum>zum)|und|oder|sowie|,)\\s(?:zum\\s)?(?<tag>\\d{1,2})\\.\\s?"
            + "(?:(?<monat>\\d{1,2})\\.|(?<name>" + MONATSNAME + "))(?!\\s?\\d)");
    private static final List<String> MONATE =
            List.of("jan", "feb", "mär", "apr", "mai", "jun", "jul", "aug", "sep", "okt", "nov", "dez");

    private static final String ENDE_DES = "(?:ende|schluss|ablauf)\\s(?:des|eines|jedes|jeden)\\s(?:laufenden\\s)?";
    /** Das Genauere zuerst. */
    private static final Map<Zeitpunkt, Pattern> ZEITPUNKTE = zeitpunkte();

    private static final Pattern KUENDIGUNGSTAG =
            muster("(?:bis|spätestens)(?:\\sspätestens)?(?:\\s(?:zum|am))?\\s" + TAG
                    + ".{0,60}künd|künd.{0,80}(?<!\\p{L})bis(?:\\sspätestens)?(?:\\s(?:zum|am))?\\s"
                    + TAG.replace("<tag>", "<tag2>"));

    private static final List<Pattern> ENDE = List.of(
            muster("bestätig.{0,80}kündigung.{0,120}?(?:zum|per|ablauf\\sdes)\\s" + TAG),
            muster("kündigung.{0,120}?(?:zum|per|ablauf\\sdes)\\s" + TAG + ".{0,60}(?:bestätig|wirksam)"),
            muster(
                    "(?:vertrag|verhältnis|mitgliedschaft|versicherung|versicherungsschutz|abonnement|abo)\\s(?:endet|läuft)"
                            + "\\s(?:somit\\s|damit\\s)?(?:am|zum|bis|mit\\sablauf\\sdes)(?:\\szum)?\\s" + TAG),
            muster("befristet\\sbis(?:\\szum)?\\s" + TAG));

    /** @param monate fehlt, wenn die Dauer im Text steht */
    private record Verlaengerung(Pattern muster, @Nullable Integer monate) {}

    private record Satz(Seite seite, String text, int anfang) {

        Fakt fakt(int von, int bis, Vertragsangabe angabe) {
            return Vertragsmuster.fakt(seite, anfang + von, anfang + bis, angabe);
        }
    }

    private Vertragsmuster() {}

    /** Zu jedem Feld höchstens eine Angabe. */
    static List<Fakt> in(List<Seite> seiten) {
        List<Satz> saetze =
                seiten.stream().flatMap(seite -> saetze(seite).stream()).toList();
        return Stream.of(
                        nummer(seiten, NUMMER, Feld.NUMMER),
                        nummer(seiten, KUNDE, Feld.KUNDE),
                        kosten(seiten),
                        beginn(saetze),
                        laufzeit(saetze),
                        verlaengerung(saetze),
                        frist(saetze),
                        tage(saetze, List.of(KUENDIGUNGSTAG), Feld.KUENDIGUNGSTAG, Vertragsmuster::istBestaetigung),
                        tage(
                                saetze,
                                ENDE,
                                Feld.ENDE,
                                satz -> VERLAENGERT.matcher(satz).find()))
                .flatMap(Optional::stream)
                .toList();
    }

    private static List<Satz> saetze(Seite seite) {
        String text = seite.lesbar();
        List<Satz> saetze = new ArrayList<>();
        Matcher ende = SATZENDE.matcher(text);
        int anfang = 0;
        while (ende.find()) {
            saetze.add(new Satz(seite, text.substring(anfang, ende.start()), anfang));
            anfang = ende.end();
        }
        saetze.add(new Satz(seite, text.substring(anfang), anfang));
        return saetze;
    }

    private static Optional<Fakt> nummer(List<Seite> seiten, Pattern muster, Feld feld) {
        return seiten.stream()
                .flatMap(seite -> muster.matcher(seite.lesbar())
                        .results()
                        .map(treffer -> fakt(
                                seite,
                                treffer.start("nummer"),
                                treffer.end("nummer"),
                                new Vertragsangabe(feld, Werte.zeichen(treffer.group("nummer"))))))
                .filter(fakt -> fakt.wert().matches("(?s).*\\d.*")
                        && Werte.zeichen(fakt.wert()).length() >= NUMMER_MINDESTENS)
                .findFirst();
    }

    /** @param rang 0 für das Ganze, 2 für einen Teil davon */
    private record Kostenstelle(Fakt fakt, int rang) {

        BigDecimal imMonat() {
            Kosten kosten = Vertragsangabe.aus(fakt.vergleichswert()).kosten();
            return kosten.takt().imMonat(kosten.betrag());
        }
    }

    private static Optional<Fakt> kosten(List<Seite> seiten) {
        List<Kostenstelle> stellen = new ArrayList<>();
        for (Seite seite : seiten) {
            String text = seite.lesbar();
            Matcher betrag = BETRAG.matcher(text);
            int frei = 0;
            while (betrag.find()) {
                String satz = text.substring(Math.max(0, betrag.start() - SATZ_DAVOR), betrag.start())
                        .replaceFirst("(?s)^.*\\n[ \\t]*\\n", "")
                        .replaceFirst("(?s)^.*[.!?]\\s+(?=\\p{Lu})", "");
                String davor =
                        beschriftung(text.substring(Math.max(frei, betrag.start() - satz.length()), betrag.start()));
                frei = betrag.end();
                Takt takt = null;
                for (Map.Entry<Takt, Pattern> einer : TAKT_DANACH.entrySet()) {
                    Matcher danach = einer.getValue().matcher(text).region(betrag.end(), text.length());
                    danach.useTransparentBounds(true);
                    if (danach.lookingAt()) {
                        takt = einer.getKey();
                        frei = danach.end();
                        break;
                    }
                }
                if (takt == null) {
                    takt = letzterTakt(davor);
                }
                BigDecimal wert = wert(betrag);
                if (takt != null
                        && wert.signum() > 0
                        && !KEINE_KOSTEN.matcher(davor).find()) {
                    boolean einnahme = EINNAHME.matcher(satz).find();
                    stellen.add(new Kostenstelle(
                            fakt(
                                    seite,
                                    betrag.start(),
                                    betrag.end(),
                                    Vertragsangabe.von(new Kosten(wert, takt), einnahme)),
                            GANZES.matcher(davor).find()
                                    ? 0
                                    : TEIL.matcher(davor).find() ? 2 : 1));
                }
            }
        }
        int rang = stellen.stream().mapToInt(Kostenstelle::rang).min().orElse(0);
        List<Kostenstelle> beste =
                stellen.stream().filter(stelle -> stelle.rang() == rang).toList();
        // „120 € im Jahr, monatlich 10 €“ ist dasselbe. Bei allem anderen steht nicht fest, was gilt.
        return beste.stream()
                .findFirst()
                .map(Kostenstelle::fakt)
                .filter(erste -> beste.stream()
                        .allMatch(stelle -> stelle.imMonat()
                                        .subtract(beste.getFirst().imMonat())
                                        .abs()
                                        .compareTo(new BigDecimal("0.01"))
                                <= 0));
    }

    /** In einer Tabelle zählt nur die eigene Zeile. */
    private static String beschriftung(String davor) {
        String zeile = davor.substring(davor.lastIndexOf('\n') + 1);
        return letzterTakt(zeile) == null ? davor : zeile;
    }

    private static @Nullable Takt letzterTakt(String davor) {
        return TAKT_DAVOR.entrySet().stream()
                .flatMap(einer -> einer.getValue()
                        .matcher(davor)
                        .results()
                        .map(treffer -> Map.entry(treffer.end(), einer.getKey())))
                .max(Map.Entry.comparingByKey())
                .map(Map.Entry::getValue)
                .orElse(null);
    }

    private static BigDecimal wert(Matcher betrag) {
        String cent = betrag.group("cent");
        return new BigDecimal(betrag.group("ganze").replaceAll("\\D", "") + "." + (cent == null ? "00" : cent));
    }

    /** Der sicherste zuerst. Nennt ein Muster mehrere Tage, steht nicht fest, welcher es ist. */
    private static Optional<Fakt> beginn(List<Satz> saetze) {
        return BEGINN.stream()
                .map(muster -> eindeutig(saetze.stream()
                        .flatMap(satz -> muster.matcher(satz.text())
                                .results()
                                .flatMap(treffer -> tag(satz, treffer, "tag", Feld.BEGINN).stream()))
                        .toList()))
                .filter(ergebnis -> !ergebnis.isEmpty())
                .findFirst()
                .filter(tage -> tage.size() == 1)
                .map(tage -> tage.iterator().next());
    }

    private static Optional<Fakt> tage(List<Satz> saetze, List<Pattern> muster, Feld feld, Predicate<String> nicht) {
        Collection<Fakt> tage = eindeutig(saetze.stream()
                .filter(satz -> !nicht.test(satz.text()))
                .flatMap(satz -> muster.stream()
                        .flatMap(eines -> eines.matcher(satz.text()).results())
                        .flatMap(treffer -> tag(satz, treffer, gruppe(treffer), feld).stream()))
                .toList());
        return tage.size() == 1 ? Optional.of(tage.iterator().next()) : Optional.empty();
    }

    private static String gruppe(MatchResult treffer) {
        return treffer.namedGroups().containsKey("tag2") && treffer.start("tag2") >= 0 ? "tag2" : "tag";
    }

    private static Collection<Fakt> eindeutig(List<Fakt> fakten) {
        Map<String, Fakt> jeWert = new LinkedHashMap<>();
        fakten.forEach(fakt -> jeWert.putIfAbsent(fakt.vergleichswert(), fakt));
        return jeWert.values();
    }

    private static boolean istBestaetigung(String satz) {
        return satz.toLowerCase(Locale.GERMAN).contains("bestätig");
    }

    private static Optional<Fakt> laufzeit(List<Satz> saetze) {
        for (Satz satz : saetze) {
            boolean verlaengert = VERLAENGERT.matcher(satz.text()).find();
            for (Pattern muster : LAUFZEITEN) {
                Matcher treffer = muster.matcher(satz.text());
                if (treffer.find()) {
                    Integer monate = monate(treffer);
                    if (monate != null) {
                        return Optional.of(satz.fakt(
                                treffer.start("zahl"),
                                treffer.end("einheit"),
                                new Vertragsangabe(Feld.LAUFZEIT, monate.toString())));
                    }
                }
            }
            Matcher unbefristet = UNBEFRISTET.matcher(satz.text());
            if (!verlaengert && VERTRAG.matcher(satz.text()).find() && unbefristet.find()) {
                return Optional.of(satz.fakt(
                        unbefristet.start("wert"), unbefristet.end("wert"), new Vertragsangabe(Feld.LAUFZEIT, "0")));
            }
        }
        return Optional.empty();
    }

    private static Optional<Fakt> verlaengerung(List<Satz> saetze) {
        for (Satz satz : saetze) {
            if (!VERLAENGERT.matcher(satz.text()).find()) {
                continue;
            }
            Matcher unbefristet = UNBEFRISTET.matcher(satz.text());
            if (unbefristet.find()) {
                return Optional.of(satz.fakt(
                        unbefristet.start("wert"),
                        unbefristet.end("wert"),
                        new Vertragsangabe(Feld.VERLAENGERUNG, "0")));
            }
            for (Verlaengerung art : VERLAENGERUNGEN) {
                Matcher treffer = art.muster().matcher(satz.text());
                if (treffer.find()) {
                    boolean fest = art.monate() != null;
                    Integer monate = fest ? art.monate() : monate(treffer);
                    if (monate != null) {
                        return Optional.of(satz.fakt(
                                treffer.start(fest ? "wert" : "zahl"),
                                treffer.end(fest ? "wert" : "einheit"),
                                new Vertragsangabe(Feld.VERLAENGERUNG, monate.toString())));
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<Fakt> frist(List<Satz> saetze) {
        for (int i = 0; i < saetze.size(); i++) {
            Satz satz = saetze.get(i);
            if (!KUENDIGUNG.matcher(satz.text()).find()
                    || NICHT_FUER_UNS.matcher(satz.text()).find()
                    || istBestaetigung(satz.text())) {
                continue;
            }
            Optional<Fakt> gefunden = frist(satz, satz.text());
            if (gefunden.isEmpty() && i + 1 < saetze.size()) {
                // „Ein Austritt ist zum 30. Juni möglich. Die Frist beträgt sechs Wochen.“
                Satz naechster = saetze.get(i + 1);
                if (FRIST_IM_NAECHSTEN_SATZ.matcher(naechster.text()).matches()) {
                    gefunden = frist(naechster, satz.text() + " " + naechster.text());
                }
            }
            if (gefunden.isPresent()) {
                return gefunden;
            }
        }
        return Optional.empty();
    }

    /** @param umfeld darin steht, zu welchem Zeitpunkt */
    private static Optional<Fakt> frist(Satz satz, String umfeld) {
        for (Pattern muster : FRISTEN) {
            Matcher treffer = muster.matcher(satz.text());
            if (treffer.find()) {
                int zahl = zahl(treffer.group("zahl"));
                String einheit = treffer.group("einheit").toLowerCase(Locale.GERMAN);
                List<Termin> termine = termine(umfeld);
                Zeitpunkt zeitpunkt = termine.isEmpty() ? zeitpunkt(umfeld) : Zeitpunkt.TERMIN;
                Kuendigungsfrist frist = new Kuendigungsfrist(
                        einheit.equals("jahr") ? 12 * zahl : zahl,
                        einheit.equals("tag")
                                ? Einheit.TAGE
                                : einheit.startsWith("w") ? Einheit.WOCHEN : Einheit.MONATE,
                        zeitpunkt,
                        termine);
                return Optional.of(satz.fakt(treffer.start("zahl"), treffer.end("einheit"), Vertragsangabe.von(frist)));
            }
        }
        Matcher ohne = OHNE_FRIST.matcher(satz.text());
        return ohne.find()
                ? Optional.of(satz.fakt(
                        ohne.start("wert"),
                        ohne.end("wert"),
                        Vertragsangabe.von(new Kuendigungsfrist(
                                0,
                                Einheit.TAGE,
                                ohne.group("wann").equalsIgnoreCase("monatlich")
                                        ? Zeitpunkt.MONATSENDE
                                        : Zeitpunkt.JEDERZEIT,
                                List.of()))))
                : Optional.empty();
    }

    private static @Nullable Zeitpunkt zeitpunkt(String text) {
        return ZEITPUNKTE.entrySet().stream()
                .filter(einer -> einer.getValue().matcher(text).find())
                .map(Map.Entry::getKey)
                .findFirst()
                .orElse(null);
    }

    private static List<Termin> termine(String text) {
        List<MatchResult> treffer = TERMIN.matcher(text).results().toList();
        if (treffer.stream().noneMatch(einer -> einer.start("zum") >= 0)) {
            return List.of();
        }
        List<Termin> termine = new ArrayList<>();
        for (MatchResult einer : treffer) {
            int monat = einer.group("monat") != null
                    ? Integer.parseInt(einer.group("monat"))
                    : MONATE.indexOf(einer.group("name")
                                    .toLowerCase(Locale.GERMAN)
                                    .substring(0, 3)
                                    .replace("mrz", "mär"))
                            + 1;
            try {
                MonthDay tag = MonthDay.of(monat, Integer.parseInt(einer.group("tag")));
                termine.add(new Termin(tag.getMonthValue(), tag.getDayOfMonth()));
            } catch (DateTimeException e) {
                return List.of();
            }
        }
        return termine.stream()
                .distinct()
                .sorted(Comparator.comparingInt(Termin::monat).thenComparingInt(Termin::tag))
                .toList();
    }

    /** @return {@code null} bei Tagen und Wochen */
    private static @Nullable Integer monate(MatchResult dauer) {
        int zahl = zahl(dauer.group("zahl"));
        return switch (dauer.group("einheit").toLowerCase(Locale.GERMAN)) {
            case "monat" -> zahl;
            case "jahr" -> 12 * zahl;
            default -> null;
        };
    }

    private static int zahl(String wort) {
        String klein = wort.toLowerCase(Locale.GERMAN);
        return Character.isDigit(klein.charAt(0))
                ? Integer.parseInt(klein)
                : klein.equals("vierundzwanzig") ? 24 : klein.startsWith("ein") ? 1 : ZAHLWOERTER.indexOf(klein) + 1;
    }

    private static Optional<Fakt> tag(Satz satz, MatchResult treffer, String gruppe, Feld feld) {
        return Werte.datum(treffer.group(gruppe))
                .filter(tag -> tag.length() == 10)
                .map(LocalDate::parse)
                .map(tag -> satz.fakt(
                        treffer.start(gruppe), treffer.end(gruppe), new Vertragsangabe(feld, tag.toString())));
    }

    private static Fakt fakt(Seite seite, int anfang, int ende, Vertragsangabe angabe) {
        return new Fakt(
                seite.nr(),
                anfang,
                ende,
                Faktart.VERTRAG,
                null,
                seite.text().substring(anfang, ende),
                angabe.vergleichswert(),
                null,
                null);
    }

    /** @param zusammengesetzte auch {@code Monatsbeitrag} und {@code monatliche}, das steht nur vor einem Betrag */
    private static Map<Takt, Pattern> takte(Function<String, Pattern> muster, boolean zusammengesetzte) {
        String endung = zusammengesetzte ? "(?:e[mnrs]?)?" : "";
        String kosten = "(?:beitr|preis|gebühr|rate|miete|pauschale|betr|entgelt|prämie|gehalt|lohn|abschl)";
        String je = "(?:(?:im|pro|je|in\\sder)\\s|/\\s?)";
        Map<Takt, String> woerter = new EnumMap<>(Takt.class);
        woerter.put(Takt.WOCHE, "wöchentlich" + endung + "|" + je + "woche");
        woerter.put(
                Takt.VIER_WOCHEN,
                "alle\\s(?:vier|4)\\swochen|(?:vier|4)-?wöchentlich" + endung
                        + "|(?:pro|je|für|/)\\s?(?:28\\stage|(?:vier|4)\\swochen)");
        woerter.put(Takt.MONAT, "monatlich" + endung + "|mtl\\.?|" + je + "monat");
        woerter.put(Takt.QUARTAL, "vierteljährlich" + endung + "|" + je + "(?:quartal|vierteljahr)");
        woerter.put(Takt.HALBJAHR, "halbjährlich" + endung + "|" + je + "halbjahr");
        woerter.put(Takt.JAHR, "jährlich" + endung + "|" + je + "(?:versicherungs|kalender)?jahr|p\\.\\s?a\\.");
        if (zusammengesetzte) {
            woerter.merge(Takt.MONAT, "|monats" + kosten, String::concat);
            woerter.merge(Takt.QUARTAL, "|quartals" + kosten, String::concat);
            woerter.merge(Takt.JAHR, "|jahres" + kosten, String::concat);
        }
        Map<Takt, Pattern> ergebnis = new EnumMap<>(Takt.class);
        woerter.forEach((takt, wort) -> ergebnis.put(takt, muster.apply(wort)));
        return ergebnis;
    }

    private static Map<Zeitpunkt, Pattern> zeitpunkte() {
        Map<Zeitpunkt, Pattern> ergebnis = new LinkedHashMap<>();
        ergebnis.put(Zeitpunkt.MONATSENDE, muster("monatsende|monatsletzten|" + ENDE_DES + "(?:kalender)?monats"));
        ergebnis.put(Zeitpunkt.QUARTALSENDE, muster("quartalsende|" + ENDE_DES + "(?:quartals|(?:kalender)?viertelj)"));
        ergebnis.put(Zeitpunkt.HALBJAHRESENDE, muster("halbjahresende|" + ENDE_DES + "(?:kalender)?halbj"));
        ergebnis.put(Zeitpunkt.JAHRESENDE, muster("(?<!\\p{L})jahresende|" + ENDE_DES + "(?:kalender)?jahres"));
        ergebnis.put(Zeitpunkt.JEDERZEIT, muster("jederzeit"));
        ergebnis.put(
                Zeitpunkt.LAUFZEITENDE,
                muster(
                        "vor\\s(?:dem\\s|ihrem\\s)?(?:jeweiligen\\s)?(?:ablauf|ende|vertragsende|laufzeitende|vertragsablauf)"
                                + "|zum\\s(?:ablauf|vertragsende|laufzeitende|vertragsablauf|versicherungsende"
                                + "|ende\\sde[rs]\\s(?:jeweiligen\\s)?(?:mindest|vertrag|lauf|versicherung))"));
        return ergebnis;
    }

    private static Pattern muster(String ausdruck) {
        return Pattern.compile(ausdruck, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);
    }
}
