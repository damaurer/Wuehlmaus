package io.github.damaurer.wuehlmaus.schreiben;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.Fassung;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.NeueFassung;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.fakten.Faktart;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Faktangabe;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Pruefstand;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Feld;
import io.github.damaurer.wuehlmaus.formulare.OffeneFormulare;
import io.github.damaurer.wuehlmaus.formulare.Unterschriften;
import io.github.damaurer.wuehlmaus.formulare.Unterschriften.Unterschriftslage;
import io.github.damaurer.wuehlmaus.formulare.Unterschriftsverwendung;
import io.github.damaurer.wuehlmaus.formulare.Unterschriftsverwendung.Zweck;
import io.github.damaurer.wuehlmaus.mitteilungen.Angabenwechsel;
import io.github.damaurer.wuehlmaus.mitteilungen.Angabenwechsel.Wechsel;
import io.github.damaurer.wuehlmaus.schreiben.Briefbogen.Brief;
import io.github.damaurer.wuehlmaus.schreiben.Briefherkunft.Art;
import io.github.damaurer.wuehlmaus.schreiben.Formvorgaben.Formvorgabe;
import io.github.damaurer.wuehlmaus.schreiben.Schreibenanlaesse.Anlass;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben.AktuelleAngabe;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben.Angabenwert;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdatenart;
import io.github.damaurer.wuehlmaus.versand.Fassungsversand;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Kuendigung;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertrag;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertragseinzelheiten;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Zustand;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Ein Schreiben mit den Angaben der Person, die es gerade ansieht. Was die App einsetzt, speichert sie nirgends. So steht
 * dort immer der neueste Stand, und niemand sieht die Angaben eines anderen. Was die Person selbst einträgt, geht vor, siehe
 * {@link Schreibeneintraege}.
 */
@Component
class Schreibenansichten {

    /**
     * @param moeglich welche Schreiben zu diesem Dokument passen
     * @param vertrag Nummer, unter der es seinen Vertrag gibt. Fehlt, wenn es zu keinem gehört
     * @param abgelegte die schon beim Dokument liegen, das neueste zuerst
     */
    record Schreibenauswahl(
            List<Schreibenart> moeglich, @Nullable Long vertrag, List<Fassung> abgelegte) {}

    /**
     * @param dokument an ihm hängt das Schreiben. Bei einer Kündigung das wichtigste des Vertrags
     * @param worum Name des Vertrags oder Titel des Dokuments
     * @param fehlt so lange geht es nicht hinaus
     * @param hinweise was die Person vorher wissen soll, das wichtigste zuerst
     * @param form was das Dokument über die Form sagt. Fehlt, wenn nichts dazu dasteht
     * @param unterschreiben ob die Person hier unterschreiben kann
     * @param seiten so viele hat der Brief
     * @param stand ändert sich mit jedem Wert. Damit lädt die Oberfläche die Bilder neu
     * @param email mit ihr will die Person es gerade verschicken. Bis dahin ändert sie nichts mehr daran
     */
    record Schreibenansicht(
            Schreibenart art,
            Dokument dokument,
            String worum,
            List<Briefangabe> angaben,
            List<Brieffeld> fehlt,
            List<Text> hinweise,
            @Nullable Formvorgabe form,
            Unterschriftslage unterschrift,
            boolean unterschreiben,
            int seiten,
            String stand,
            List<Fassung> abgelegte,
            @Nullable UUID email) {

        @Nullable
        String wert(Brieffeld feld) {
            return angaben.stream()
                    .filter(angabe -> angabe.feld() == feld)
                    .findFirst()
                    .map(Briefangabe::wert)
                    .orElse(null);
        }
    }

    record Datei(String name, byte[] inhalt) {}

    private record Entwurf(
            Anlass anlass,
            List<Briefangabe> angaben,
            List<Brieffeld> fehlt,
            @Nullable Formvorgabe form,
            boolean unterschreiben,
            Unterschriftslage unterschrift) {

        Map<Brieffeld, String> werte() {
            return werteAus(angaben);
        }

        boolean unterschrieben() {
            return werte().containsKey(Brieffeld.UNTERSCHRIFT);
        }
    }

    private static final int BILDSCHIRM_DPI = 110;
    private static final int DRUCK_DPI = 220;

    private final JdbcClient jdbc;
    private final Dokumente dokumente;
    private final Schreibenanlaesse anlaesse;
    private final Vertraege vertraege;
    private final Faktenauskunft fakten;
    private final AktuelleAngaben aktuelle;
    private final Firmenanschriften anschriften;
    private final Formvorgaben formvorgaben;
    private final Schreibeneintraege eintraege;
    private final Unterschriften unterschriften;
    private final Unterschriftsverwendung verwendung;
    private final Angabenwechsel wechsel;
    private final Fassungen fassungen;
    private final Fassungsversand versand;
    private final Clock uhr;

    Schreibenansichten(
            JdbcClient jdbc,
            Dokumente dokumente,
            Schreibenanlaesse anlaesse,
            Vertraege vertraege,
            Faktenauskunft fakten,
            AktuelleAngaben aktuelle,
            Firmenanschriften anschriften,
            Formvorgaben formvorgaben,
            Schreibeneintraege eintraege,
            Unterschriften unterschriften,
            Unterschriftsverwendung verwendung,
            Angabenwechsel wechsel,
            Fassungen fassungen,
            Fassungsversand versand,
            Clock uhr) {
        this.jdbc = jdbc;
        this.dokumente = dokumente;
        this.anlaesse = anlaesse;
        this.vertraege = vertraege;
        this.fakten = fakten;
        this.aktuelle = aktuelle;
        this.anschriften = anschriften;
        this.formvorgaben = formvorgaben;
        this.eintraege = eintraege;
        this.unterschriften = unterschriften;
        this.verwendung = verwendung;
        this.wechsel = wechsel;
        this.fassungen = fassungen;
        this.versand = versand;
        this.uhr = uhr;
    }

    /** Läuft mit {@code Zugriff.alsPerson}, wie alles hier. */
    Schreibenauswahl auswahl(UUID ich, long nummer) {
        Dokument dokument = dokumente.finde(ich, nummer);
        Vertrag vertrag =
                vertraege.finde(ich, nummer).map(Vertragseinzelheiten::vertrag).orElse(null);
        List<Schreibenart> moeglich = new ArrayList<>();
        if (vertrag != null && vertrag.laeuft()) {
            moeglich.add(Schreibenart.KUENDIGUNG);
        }
        // Eine Reklamation oder neue Anschrift braucht jemanden, an den sie geht.
        if (vertrag != null || dokument.absender() != null) {
            moeglich.add(Schreibenart.REKLAMATION);
            moeglich.add(Schreibenart.AENDERUNG);
        }
        return new Schreibenauswahl(
                moeglich, vertrag == null ? null : vertrag.dokument().nummer(), fassungen.zu(ich, dokument.id(), true));
    }

    Schreibenansicht zu(UUID ich, long nummer, Schreibenart art) {
        Entwurf entwurf = entwirf(ich, anlaesse.zu(ich, nummer, art), art);
        Dokument dokument = entwurf.anlass().dokument();
        return new Schreibenansicht(
                art,
                dokument,
                entwurf.anlass().worum(),
                entwurf.angaben(),
                entwurf.fehlt(),
                hinweise(ich, entwurf.anlass(), art),
                entwurf.form(),
                entwurf.unterschrift(),
                entwurf.unterschreiben(),
                Briefbogen.seiten(pdf(ich, entwurf, false)),
                stand(entwurf),
                fassungen.zu(ich, dokument.id(), true).stream()
                        .filter(fassung -> fassung.schreiben() == art)
                        .toList(),
                versand.offene(ich, dokument.id(), art).orElse(null));
    }

    private static String stand(Entwurf entwurf) {
        return HexFormat.of().toHexDigits(entwurf.werte().hashCode());
    }

    /** Das Dokument, an dem das Schreiben hängt. Wirft {@link NichtGefunden}, wenn es dieses dazu nicht gibt. */
    Dokument dokument(UUID ich, long nummer, Schreibenart art) {
        return anlaesse.zu(ich, nummer, art).dokument();
    }

    /** Zum Speichern. Mit Unterschrift steht es danach im Protokoll. */
    Datei datei(UUID ich, long nummer, Schreibenart art) {
        Entwurf entwurf = fertiger(ich, nummer, art);
        byte[] pdf = pdf(ich, entwurf, entwurf.unterschrieben());
        vermerke(ich, entwurf, Zweck.GESPEICHERT);
        String name = entwurf.anlass().worum().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ");
        return new Datei(art.wort() + " " + name + ".pdf", pdf);
    }

    /**
     * Eine Seite als PNG.
     *
     * @param druck fein genug für Papier. Nur, wenn nichts mehr fehlt. Mit Unterschrift steht es danach im Protokoll
     */
    byte[] bild(UUID ich, long nummer, Schreibenart art, int nr, boolean druck) {
        Entwurf entwurf = druck ? fertiger(ich, nummer, art) : entwirf(ich, anlaesse.zu(ich, nummer, art), art);
        byte[] pdf = pdf(ich, entwurf, entwurf.unterschrieben());
        int seiten = Briefbogen.seiten(pdf);
        if (nr < 1 || nr > seiten) {
            throw new NichtGefunden();
        }
        // Die Unterschrift steht auf der letzten.
        if (druck && nr == seiten) {
            vermerke(ich, entwurf, Zweck.GEDRUCKT);
        }
        return Briefbogen.bild(pdf, nr, druck ? DRUCK_DPI : BILDSCHIRM_DPI);
    }

    private void vermerke(UUID ich, Entwurf entwurf, Zweck zweck) {
        if (entwurf.unterschrieben()) {
            verwendung.vermerke(ich, entwurf.anlass().dokument().id(), zweck);
        }
    }

    /** Was zum Dokument kommt. Mit Unterschrift gibt es das Schreiben noch einmal ohne, für alle anderen. */
    List<NeueFassung> zumAblegen(UUID ich, long nummer, Schreibenart art) {
        Entwurf entwurf = fertiger(ich, nummer, art);
        List<NeueFassung> neue = new ArrayList<>();
        if (entwurf.unterschrieben()) {
            neue.add(fassung(pdf(ich, entwurf, true), true, art));
        }
        neue.add(fassung(pdf(ich, entwurf, false), false, art));
        return neue;
    }

    private static NeueFassung fassung(byte[] pdf, boolean unterschrieben, Schreibenart art) {
        return new NeueFassung(art.wort() + ".pdf", "application/pdf", pdf, unterschrieben, art);
    }

    private Entwurf fertiger(UUID ich, long nummer, Schreibenart art) {
        Entwurf entwurf = entwirf(ich, anlaesse.zu(ich, nummer, art), art);
        if (!entwurf.fehlt().isEmpty()) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("schreiben.fehler.fehlt"));
        }
        return entwurf;
    }

    private byte[] pdf(UUID ich, Entwurf entwurf, boolean unterschrieben) {
        Map<Brieffeld, String> werte = entwurf.werte();
        String name = werte.getOrDefault(Brieffeld.NAME, "");
        List<String> absender = new ArrayList<>(List.of(name));
        absender.addAll(zeilen(werte.get(Brieffeld.ANSCHRIFT)));
        return Briefbogen.pdf(new Brief(
                absender,
                zeilen(werte.get(Brieffeld.EMPFAENGER)),
                werte.getOrDefault(Brieffeld.DATUM, ""),
                werte.getOrDefault(Brieffeld.BETREFF, ""),
                Brieftexte.bezug(werte),
                werte.getOrDefault(Brieffeld.TEXT, ""),
                name,
                unterschrieben ? unterschriften.bild(ich) : null));
    }

    private static List<String> zeilen(@Nullable String text) {
        return text == null ? List.of() : text.lines().toList();
    }

    private static Map<Brieffeld, String> werteAus(List<Briefangabe> angaben) {
        Map<Brieffeld, String> werte = new EnumMap<>(Brieffeld.class);
        for (Briefangabe angabe : angaben) {
            if (angabe.wert() != null) {
                werte.put(angabe.feld(), angabe.wert());
            }
        }
        return werte;
    }

    private Entwurf entwirf(UUID ich, Anlass anlass, Schreibenart art) {
        Dokument dokument = anlass.dokument();
        Formvorgabe form = formvorgaben.zu(art, anlass.dokumente()).orElse(null);
        Unterschriftslage unterschrift = unterschriften.stand(ich).lage();
        boolean unterschreiben =
                unterschrift == Unterschriftslage.BEREIT && OffeneFormulare.betrifft(dokumente, ich, dokument.id());
        // Lieber keine als eine falsche: Muss es auf Papier oder gehört es mehreren, unterschreibt niemand von selbst.
        boolean vonSelbst = unterschreiben
                && dokument.besitzer().size() == 1
                && (form == null || !form.vorgabe().verlangtPapier());

        Map<Brieffeld, String> eigene = eintraege.zu(ich, dokument.id(), art);
        Set<Brieffeld> felder = Brieffeld.fuer(art);
        List<Fund> vertragsangaben = vertragsangaben(ich, anlass.dokumente());
        AktuelleAngabe anschrift = aktuelle.zu(ich, Stammdatenart.ANSCHRIFT);
        // Zieht die Person gerade um, stehen die neuen Werte dort und erst ab dem Stichtag in „Meine Angaben“.
        Wechsel neu = art == Schreibenart.AENDERUNG ? wechsel.zu(ich).orElse(null) : null;
        List<Briefangabe> angaben = new ArrayList<>();
        for (Brieffeld feld : felder) {
            Map<Brieffeld, String> bisher = werteAus(angaben);
            Briefangabe angabe = switch (feld) {
                case NAME -> Briefangabe.von(feld, name(ich), Briefherkunft.von(Art.KONTO));
                case ANSCHRIFT ->
                    neu != null && neu.anschrift() != null && !neu.gueltigAb().isAfter(LocalDate.now(uhr))
                            ? ausUmzug(feld, neu.anschrift())
                            : anschrift(feld, anschrift);
                case EMPFAENGER -> empfaenger(ich, anlass);
                case DATUM ->
                    Briefangabe.von(feld, Schreibeneintraege.TAG.format(LocalDate.now(uhr)), Briefherkunft.heute());
                case VERTRAGSNUMMER -> nummer(feld, Feld.NUMMER, vertragsangaben, art);
                case KUNDENNUMMER -> nummer(feld, Feld.KUNDE, vertragsangaben, art);
                case RECHNUNGSNUMMER -> rechnungsnummer(ich, dokument);
                case TERMIN -> termin(anlass);
                case ANLIEGEN -> Briefangabe.leer(feld, null);
                case NEUE_ANSCHRIFT -> neu == null ? anschrift(feld, anschrift) : ausUmzug(feld, neu.anschrift());
                case NEUE_IBAN -> neu == null ? neueIban(ich) : ausUmzug(feld, neu.iban());
                case GUELTIG_AB ->
                    neu == null ? gueltigAb(anschrift) : ausUmzug(feld, Schreibeneintraege.TAG.format(neu.gueltigAb()));
                case BETREFF ->
                    Briefangabe.von(
                            feld, Brieftexte.betreff(art, anlass.worum(), bisher), Briefherkunft.von(Art.VORLAGE));
                case TEXT ->
                    Briefangabe.von(feld, Brieftexte.text(art, anlass.worum(), bisher), Briefherkunft.von(Art.VORLAGE));
                case UNTERSCHRIFT ->
                    Briefangabe.von(
                            feld, vonSelbst ? Briefangabe.EINGESETZT : null, Briefherkunft.von(Art.UNTERSCHRIFT));
            };
            String eintrag = eigene.get(feld);
            if (feld == Brieffeld.UNTERSCHRIFT) {
                angabe = unterschreiben ? unterschrift(angabe, eintrag) : angabe;
            } else {
                angabe = angabe.mit(eintrag);
            }
            angaben.add(angabe);
        }
        return new Entwurf(anlass, angaben, fehlt(art, angaben), form, unterschreiben, unterschrift);
    }

    private static Briefangabe unterschrift(Briefangabe angabe, @Nullable String eintrag) {
        return eintrag == null
                ? angabe
                : new Briefangabe(
                        angabe.feld(),
                        angabe.form(),
                        eintrag.isEmpty() ? null : eintrag,
                        eintrag.isEmpty() ? null : Briefherkunft.von(Art.UNTERSCHRIFT),
                        true,
                        null,
                        null,
                        null);
    }

    /** Ohne diese Angaben wäre das Schreiben sinnlos. Alles andere ist die Entscheidung der Person. */
    private static List<Brieffeld> fehlt(Schreibenart art, List<Briefangabe> angaben) {
        Map<Brieffeld, String> werte = werteAus(angaben);
        List<Brieffeld> fehlt = new ArrayList<>();
        for (Brieffeld feld : List.of(Brieffeld.NAME, Brieffeld.EMPFAENGER, Brieffeld.BETREFF, Brieffeld.TEXT)) {
            if (!werte.containsKey(feld)) {
                fehlt.add(feld);
            }
        }
        boolean eigenerText = angaben.stream()
                .anyMatch(angabe -> angabe.feld() == Brieffeld.TEXT && angabe.geaendert() && angabe.wert() != null);
        if (eigenerText) {
            return fehlt;
        }
        if (art == Schreibenart.REKLAMATION && !werte.containsKey(Brieffeld.ANLIEGEN)) {
            fehlt.add(Brieffeld.ANLIEGEN);
        }
        if (art == Schreibenart.AENDERUNG
                && !werte.containsKey(Brieffeld.NEUE_ANSCHRIFT)
                && !werte.containsKey(Brieffeld.NEUE_IBAN)) {
            fehlt.add(Brieffeld.NEUE_ANSCHRIFT);
        }
        return fehlt;
    }

    private String name(UUID ich) {
        return jdbc.sql("select name from person where id = ?")
                .param(ich)
                .query(String.class)
                .single();
    }

    private static Briefangabe anschrift(Brieffeld feld, AktuelleAngabe anschrift) {
        Angabenwert gilt = anschrift.gilt();
        if (gilt == null) {
            Text hinweis = anschrift.hinweistext();
            return Briefangabe.leer(feld, hinweis == null ? Text.von("schreiben.hinweis.ohneAnschrift") : hinweis);
        }
        return Briefangabe.von(feld, zweizeilig(gilt.wert()), herkunft(gilt), pruefhinweis(anschrift));
    }

    /** „Ahornweg 7, 12345 Musterstadt“ steht im Brief in zwei Zeilen. */
    private static String zweizeilig(String anschrift) {
        return anschrift.strip().replaceAll("\\s*\\R\\s*", "\n").replaceFirst(", ?(?=(?:D ?- ?)?\\d{5} )", "\n");
    }

    private static Briefangabe ausUmzug(Brieffeld feld, @Nullable String wert) {
        return Briefangabe.von(
                feld,
                wert == null || feld.form() != Brieffeld.Form.ABSATZ ? wert : zweizeilig(wert),
                Briefherkunft.von(Art.UMZUG));
    }

    private static Briefherkunft herkunft(Angabenwert wert) {
        return wert.bestaetigt() || wert.fund() == null
                ? Briefherkunft.von(Art.ANGABEN)
                : Briefherkunft.aus(wert.fund());
    }

    private static @Nullable Text pruefhinweis(AktuelleAngabe angabe) {
        Text hinweis = angabe.hinweistext();
        return hinweis != null
                ? hinweis
                : angabe.gilt() != null && angabe.gilt().ungeprueft() ? Text.von("schreiben.hinweis.ungeprueft") : null;
    }

    /** Eine neue Bankverbindung teilt man nur mit, wenn man es will. */
    private Briefangabe neueIban(UUID ich) {
        AktuelleAngabe iban = aktuelle.zu(ich, Stammdatenart.IBAN);
        Angabenwert gilt = iban.gilt();
        return gilt == null
                ? Briefangabe.leer(Brieffeld.NEUE_IBAN, null)
                : Briefangabe.angeboten(
                        Brieffeld.NEUE_IBAN,
                        Stammdatenart.IBAN.bereinige(gilt.wert()),
                        herkunft(gilt),
                        pruefhinweis(iban));
    }

    private static Briefangabe gueltigAb(AktuelleAngabe anschrift) {
        Angabenwert gilt = anschrift.gilt();
        return gilt == null || !gilt.bestaetigt() || gilt.seit() == null
                ? Briefangabe.leer(Brieffeld.GUELTIG_AB, null)
                : Briefangabe.von(
                        Brieffeld.GUELTIG_AB,
                        Schreibeneintraege.TAG.format(gilt.seit()),
                        Briefherkunft.von(Art.ANGABEN));
    }

    private Briefangabe empfaenger(UUID ich, Anlass anlass) {
        Dokument quelle = anlass.dokumente().stream()
                .filter(eines -> eines.absender() != null)
                .findFirst()
                .orElse(null);
        if (quelle == null) {
            return Briefangabe.leer(Brieffeld.EMPFAENGER, Text.von("schreiben.hinweis.ohneEmpfaenger"));
        }
        String absender = Objects.requireNonNull(quelle.absender());
        return anschriften
                .finde(ich, absender)
                .map(fund -> Briefangabe.von(
                        Brieffeld.EMPFAENGER,
                        absender + "\n" + fund.anschrift(),
                        Briefherkunft.aus(fund.dokument(), fund.seite(), fund.anfang(), fund.ende())))
                .orElseGet(() -> Briefangabe.von(
                        Brieffeld.EMPFAENGER,
                        absender,
                        Briefherkunft.aus(quelle),
                        Text.von("schreiben.hinweis.nurName")));
    }

    /** Nach der Wichtigkeit der Dokumente. */
    private List<Fund> vertragsangaben(UUID ich, List<Dokument> dokumente) {
        List<UUID> ids = dokumente.stream().map(Dokument::id).toList();
        return fakten.vertragsangaben(ich, ids).stream()
                .sorted(Comparator.comparing(fund -> ids.indexOf(fund.dokument().id())))
                .toList();
    }

    private static Briefangabe nummer(Brieffeld feld, Feld welche, List<Fund> vertragsangaben, Schreibenart art) {
        Map<String, Fund> nummern = new LinkedHashMap<>();
        vertragsangaben.stream()
                .filter(fund -> Vertragsangabe.aus(fund.vergleichswert()).feld() == welche)
                .forEach(fund -> nummern.putIfAbsent(fund.vergleichswert(), fund));
        if (nummern.isEmpty()) {
            return Briefangabe.leer(feld, null);
        }
        Fund erster = nummern.values().iterator().next();
        Briefangabe angabe = aus(feld, erster.angabe(), Briefherkunft.aus(erster));
        // Nur eine Änderung betrifft alle Verträge bei dieser Firma, eine Kündigung den einen.
        return art != Schreibenart.AENDERUNG || nummern.size() == 1
                ? angabe
                : Briefangabe.von(
                        feld,
                        nummern.values().stream()
                                .map(fund -> fund.angabe().wert().strip().replaceAll("\\s+", " "))
                                .collect(Collectors.joining(", ")),
                        Briefherkunft.aus(erster),
                        Text.von("schreiben.hinweis.mehrereNummern"));
    }

    private Briefangabe rechnungsnummer(UUID ich, Dokument dokument) {
        return fakten.zuDokument(ich, dokument.nummer()).stream()
                .filter(angabe -> angabe.art() == Faktart.NUMMER
                        && angabe.bezeichnung() != null
                        && angabe.bezeichnung().toLowerCase(Locale.GERMAN).startsWith("rechnung"))
                .findFirst()
                .map(angabe -> aus(
                        Brieffeld.RECHNUNGSNUMMER,
                        angabe,
                        Briefherkunft.aus(dokument, angabe.seite(), angabe.anfang(), angabe.ende())))
                .orElseGet(() -> Briefangabe.leer(Brieffeld.RECHNUNGSNUMMER, null));
    }

    private static Briefangabe aus(Brieffeld feld, Faktangabe angabe, Briefherkunft herkunft) {
        return Briefangabe.von(
                feld,
                angabe.wert().strip().replaceAll("\\s+", " "),
                herkunft,
                angabe.pruefung() == Pruefstand.OFFEN && angabe.vomBild()
                        ? Text.von("schreiben.hinweis.ungeprueft")
                        : null);
    }

    private static Briefangabe termin(Anlass anlass) {
        Kuendigung kuendigung = Objects.requireNonNull(anlass.vertrag()).kuendigung();
        if (kuendigung == null || kuendigung.endet() == null || kuendigung.jederzeit()) {
            return Briefangabe.leer(Brieffeld.TERMIN, Text.von("schreiben.hinweis.naechster"));
        }
        return Briefangabe.von(
                Brieffeld.TERMIN,
                Schreibeneintraege.TAG.format(kuendigung.endet()),
                Briefherkunft.ausVertrag(anlass.dokument()),
                kuendigung.ungeprueft()
                        ? Text.von("vertrag.ungeprueft")
                        : kuendigung.laufzeitAngenommen() ? Text.von("vertrag.laufzeitAngenommen") : null);
    }

    private List<Text> hinweise(UUID ich, Anlass anlass, Schreibenart art) {
        List<Text> hinweise = new ArrayList<>();
        Vertrag vertrag = anlass.vertrag();
        if (art == Schreibenart.KUENDIGUNG && vertrag != null) {
            Kuendigung kuendigung = vertrag.kuendigung();
            if (vertrag.zustand() != Zustand.LAEUFT) {
                hinweise.add(
                        vertrag.ende() == null
                                ? Text.von("schreiben.hinweis.vermutlichBeendet")
                                : Text.von(
                                        "schreiben.hinweis.endetSchon",
                                        "tag",
                                        Schreibeneintraege.TAG.format(vertrag.ende())));
            } else if (kuendigung == null) {
                hinweise.add(Text.von("schreiben.hinweis.tagUnbekannt"));
            } else if (kuendigung.bis() != null && !kuendigung.jederzeit()) {
                hinweise.add(Text.von(
                        "schreiben.hinweis.ankommen",
                        "tag",
                        Schreibeneintraege.TAG.format(kuendigung.bis()),
                        "tage",
                        Objects.requireNonNull(kuendigung.tage())));
            }
        }
        List<String> besitzer = anlass.dokument().besitzer();
        if (!OffeneFormulare.betrifft(dokumente, ich, anlass.dokument().id())) {
            hinweise.add(Text.von("schreiben.hinweis.gehoertAnderen", "personen", String.join(", ", besitzer)));
        } else if (art == Schreibenart.KUENDIGUNG && besitzer.size() != 1) {
            hinweise.add(Text.von("schreiben.hinweis.mehrere"));
        }
        return hinweise;
    }
}
