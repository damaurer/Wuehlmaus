package io.github.damaurer.wuehlmaus.einordnung;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme;
import io.github.damaurer.wuehlmaus.dokumente.Kategorien;
import io.github.damaurer.wuehlmaus.dokumente.Regeln;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen;
import io.github.damaurer.wuehlmaus.dokumente.Zuordnungen.Vorschlag;
import io.github.damaurer.wuehlmaus.einordnung.Haushalt.Person;
import io.github.damaurer.wuehlmaus.modelle.Ersatzbetrieb;
import io.github.damaurer.wuehlmaus.modelle.Ersatzbetrieb.Modellwahl;
import io.github.damaurer.wuehlmaus.modelle.LlmNichtBereit;
import io.github.damaurer.wuehlmaus.suche.Bestaetigte;
import io.github.damaurer.wuehlmaus.texte.ERechnung.Angabe;
import io.github.damaurer.wuehlmaus.texte.ERechnung.Feld;
import io.github.damaurer.wuehlmaus.texte.ERechnungen;
import io.github.damaurer.wuehlmaus.texte.TextGelesen;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Ordnet jedes Dokument mit Text von selbst ein. Je Dokument ist das eine Frage an das LLM. Fehlt es lange,
 * beantwortet sie das Ersatzmodell, und das LLM prüft später nach, siehe {@link Nachpruefung}.
 *
 * <p>Dateiname, Ordner und Quelle erfährt das LLM nicht. Nur wem alles aus einer Quelle gehört, kann der Verwalter
 * festlegen, dann entscheidet darüber nicht der Inhalt.
 */
@Component
class Einordnung implements Auftragsart {

    static final String NAME = "dokument_einordnen";
    static final String DOKUMENT = "dokument";

    private static final Logger LOG = LoggerFactory.getLogger(Einordnung.class);

    /** Zuletzt, erst muss der Text da sein. Steht auch in V24__einordnung.sql. */
    static final int VORRANG = 5 * NeuerAuftrag.NORMALER_VORRANG;

    /** Auf diese Seiten eines langen Scans wartet die Einordnung, auf weitere nicht. Steht auch in V24__einordnung.sql. */
    private static final int ERSTE_SEITEN = 10;

    /** Von längeren Dokumenten zählen auch Überschriften nur bis hierher. */
    private static final int SEITEN_HOECHSTENS = 100;

    private static final int ZEICHEN_JE_SEITE = 20_000;

    /** Mehr hilft kaum und dauert auf Geräten ohne Grafikkarte lange. */
    private static final int ZEICHEN_HOECHSTENS = 6_000;

    private static final int ZEICHEN_MINDESTENS = 1_500;

    /** So viele Token bleiben für die Anweisung und die Antwort frei. */
    private static final int TOKEN_FREI = 1_500;

    /** Deutsche Texte mit vielen Zahlen brauchen je Token nur so viele Zeichen. */
    private static final double ZEICHEN_JE_TOKEN = 2.5;

    /** Steht auch in V24__einordnung.sql. */
    private static final String ART_RECHNUNG = "Rechnung";

    private record Seite(String text, boolean vollstaendig) {}

    private final JdbcClient jdbc;
    private final ERechnungen rechnungen;
    private final Zuordnungen zuordnungen;
    private final Kategorien kategorien;
    private final Bestaetigte bestaetigte;
    private final Regeln regeln;
    private final Ersatzbetrieb modelle;
    private final Dokumentaufnahme aufnahme;
    private final Auftraege auftraege;
    private final ZoneId zeitzone;

    Einordnung(
            JdbcClient jdbc,
            ERechnungen rechnungen,
            Zuordnungen zuordnungen,
            Kategorien kategorien,
            Bestaetigte bestaetigte,
            Regeln regeln,
            Ersatzbetrieb modelle,
            Dokumentaufnahme aufnahme,
            Auftraege auftraege,
            @Value("${wuehlmaus.zeitzone}") ZoneId zeitzone) {
        this.jdbc = jdbc;
        this.rechnungen = rechnungen;
        this.zuordnungen = zuordnungen;
        this.kategorien = kategorien;
        this.bestaetigte = bestaetigte;
        this.regeln = regeln;
        this.modelle = modelle;
        this.aufnahme = aufnahme;
        this.auftraege = auftraege;
        this.zeitzone = zeitzone;
    }

    /** Einmal je Inhalt. Ohne Text bleibt das Dokument im Eingang, denn worüber es ist, weiß niemand. */
    @EventListener
    void beiNeuemText(TextGelesen ereignis) {
        UUID dokument = ereignis.dokument();
        jdbc.sql("""
                        select encode(t.sha256, 'hex') from textstand t
                         where t.dokument_id = :dokument
                           and exists (select from seite s where s.dokument_id = :dokument and s.text ~ '\\S')
                           and not exists (
                             select from seite s
                              where s.dokument_id = :dokument and s.nr <= :ersteSeiten and s.gewinnung is null)
                        """)
                .param("dokument", dokument)
                .param("ersteSeiten", ERSTE_SEITEN)
                .query(String.class)
                .optional()
                .ifPresent(inhalt -> auftraege.stelleEin(NeuerAuftrag.fuer(NAME)
                        .mitAngaben(Map.of(DOKUMENT, dokument.toString()))
                        .mitVorrang(VORRANG)
                        .fuerAltbestand(aufnahme.altbestand(dokument))
                        .nurEinmal(NAME + ":" + dokument + ":" + inhalt)));
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.dokumentEinordnen");
    }

    @Override
    public boolean brauchtLlm() {
        return true;
    }

    @Override
    public boolean gehtMitErsatzmodell() {
        return true;
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws LlmNichtBereit {
        UUID dokument = dokument(auftrag);
        if (!zuordnungen.brauchtVorschlag(dokument)) {
            return Abschluss.NICHTS;
        }
        Modellwahl modell = modelle.waehle();
        if (!modell.ersatz()) {
            return schlageVor(dokument, auftrag.versuch(), modell)
                    .<Abschluss>map(vorschlag -> () -> zuordnungen.ordneZu(dokument, vorschlag))
                    .orElse(Abschluss.NICHTS);
        }
        NeuerAuftrag nachpruefung = Nachpruefung.zu(dokument, aufnahme.altbestand(dokument));
        if (auftrag.letzterVersuch()) {
            // Sonst gälte der Auftrag als gescheitert, obwohl das LLM ihn noch erledigen kann.
            return () -> auftraege.stelleEin(nachpruefung);
        }
        return schlageVor(dokument, auftrag.versuch(), modell)
                .<Abschluss>map(vorschlag -> () -> {
                    zuordnungen.ordneVorlaeufigZu(dokument, vorschlag);
                    auftraege.stelleEin(nachpruefung);
                })
                .orElse(Abschluss.NICHTS);
    }

    static UUID dokument(Auftrag auftrag) {
        return UUID.fromString(auftrag.angaben().get(DOKUMENT));
    }

    /** Leer, wenn das Dokument keinen Text hat. */
    Optional<Vorschlag> schlageVor(UUID dokument, int versuch, Modellwahl modell) throws LlmNichtBereit {
        List<Seite> seiten = seiten(dokument);
        Auszug auszug = Auszug.aus(
                seiten.stream().map(Seite::text).toList(),
                seiten.stream().anyMatch(seite -> !seite.vollstaendig()) || fehlenSeiten(dokument),
                zeichen(modell));
        if (auszug.text().isEmpty()) {
            return Optional.empty();
        }
        Haushalt haushalt = new Haushalt(jdbc.sql("select id, name from person order by id")
                .query(Person.class)
                .list());
        Pruefung pruefung = new Pruefung(
                auszug,
                haushalt,
                zuordnungen.arten(),
                kategorien.mitUmfang(),
                LocalDate.now(zeitzone),
                zuordnungen.quellenbesitz(dokument).orElse(null));
        Angaben angaben = mitRechnung(dokument, frage(pruefung, modell));
        if (!pruefung.brauchbar(angaben)) {
            if (versuch == 1) {
                throw new IllegalStateException("Das LLM hat keine brauchbare Antwort gegeben");
            }
            LOG.warn("Dokument {} ist ohne Hilfe des LLM eingeordnet, dessen Antwort war unbrauchbar", dokument);
        }
        return Optional.of(pruefung.vorschlag(
                angaben,
                bestaetigte.zu(dokument, auszug.text()),
                regeln.fuer(
                        pruefung.absender(angaben.absender()).orElse(null),
                        pruefung.art(angaben.art()).orElse(null))));
    }

    private static Angaben frage(Pruefung pruefung, Modellwahl modell) throws LlmNichtBereit {
        Anfrage anfrage =
                Anfrage.zu(pruefung.auszug().text(), pruefung.haushalt(), pruefung.arten(), pruefung.kategorien());
        return Angaben.lies(modell.antworteImFormat(anfrage.anweisung(), anfrage.text(), anfrage.schema()))
                .orElse(Angaben.KEINE);
    }

    private Angaben mitRechnung(UUID dokument, Angaben angaben) {
        return rechnungen
                .zu(dokument)
                .map(rechnung -> angaben.mitRechnung(
                        ART_RECHNUNG,
                        rechnung.erste(Feld.AUSSTELLER).map(Angabe::wert).orElse(""),
                        rechnung.erste(Feld.RECHNUNGSDATUM)
                                .map(Angabe::vergleichswert)
                                .orElse(null)))
                .orElse(angaben);
    }

    /** Die lesbare Ansicht einer E-Rechnung zuerst, denn sie sagt das Wichtigste gleich am Anfang. */
    private List<Seite> seiten(UUID dokument) {
        return jdbc.sql("""
                        select left(s.text, :zeichen) as text, length(s.text) <= :zeichen as vollstaendig
                          from seite s left join erechnung r on r.dokument_id = s.dokument_id and r.seite = s.nr
                         where s.dokument_id = :dokument and s.text <> '' and (s.nr <= :seiten or r.seite is not null)
                         order by r.seite is null, s.nr
                        """)
                .param("zeichen", ZEICHEN_JE_SEITE)
                .param("dokument", dokument)
                .param("seiten", SEITEN_HOECHSTENS)
                .query(Seite.class)
                .list();
    }

    /** Weil es so viele sind oder weil ihr Text noch erkannt wird. */
    private boolean fehlenSeiten(UUID dokument) {
        return jdbc.sql("select exists (select from seite where dokument_id = ? and (nr > ? or gewinnung is null))")
                .params(dokument, SEITEN_HOECHSTENS)
                .query(Boolean.class)
                .single();
    }

    private static int zeichen(Modellwahl modell) {
        double frei = (modell.textlaenge().orElse(Integer.MAX_VALUE) - (double) TOKEN_FREI) * ZEICHEN_JE_TOKEN;
        return (int) Math.clamp(frei, ZEICHEN_MINDESTENS, ZEICHEN_HOECHSTENS);
    }
}
