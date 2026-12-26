package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau.Aenderung;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Kennung;
import io.github.damaurer.wuehlmaus.fakten.Faktenverlauf.Pruefstand;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Eine Person hat im Dokument nachgesehen und bestätigt oder berichtigt einen abgelesenen Wert. */
@Component
public class Angabenpruefung implements Aktionsart<Angabenpruefung.Angaben> {

    /** @param vorher was schon jemand geprüft hatte, fehlt, wenn es noch niemand tat */
    record Angaben(Kennung kennung, @Nullable String vorher, String wert) {}

    private static final int WERT_HOECHSTENS = 80;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Dokumente dokumente;
    private final Faktenauskunft auskunft;
    private final Protokoll protokoll;

    Angabenpruefung(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Dokumente dokumente,
            Faktenauskunft auskunft,
            Protokoll protokoll) {
        this.protokoll = protokoll;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.dokumente = dokumente;
        this.auskunft = auskunft;
    }

    /**
     * Gilt sofort und auch noch, wenn das Dokument neu gelesen wird.
     *
     * @param wert was im Dokument steht. Zum Bestätigen der, den die Person gerade sieht
     */
    void pruefe(UUID ich, long nummer, UUID fakt, @Nullable String wert) {
        Kennung kennung = auskunft.finde(ich, nummer, fakt).kennung();
        String geprueft = bereinige(kennung.art(), wert);
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            setze(ich, kennung, geprueft, null);
            return null;
        }));
    }

    /** Wirft {@link Abgelehnt}, wenn es den Wert so nicht geben kann. */
    public Plan<?> plane(Fund fund, String wert) {
        String neu = bereinige(fund.kennung().art(), wert);
        String bisher = fund.angabe().wert();
        return new Plan<>(
                this,
                new Angaben(fund.kennung(), geprueft(fund.kennung()), neu),
                new Vorschau(
                        neu.equals(bisher)
                                ? Text.von("aktion.angabeBestaetigen")
                                : Text.von("aktion.angabeBerichtigen"),
                        List.of(new Aenderung(fund.angabe().was(), bisher, neu))),
                Set.of(fund.kennung().dokument()));
    }

    @Override
    public String name() {
        return "angabe_pruefen";
    }

    @Override
    public Class<Angaben> angaben() {
        return Angaben.class;
    }

    @Override
    public void fuehreAus(UUID ich, Angaben angaben) {
        wechsle(ich, angaben.kennung(), angaben.vorher(), angaben.wert(), null);
    }

    @Override
    public void nimmZurueck(UUID ich, Angaben angaben) {
        Kennung kennung = angaben.kennung();
        UUID eintrag = protokoll.finde(
                kennung.dokument(),
                Faktenverlauf.GEPRUEFT,
                pruefstand(kennung, angaben.vorher()),
                pruefstand(kennung, angaben.wert()));
        wechsle(ich, kennung, angaben.wert(), angaben.vorher(), eintrag);
    }

    boolean giltNoch(UUID dokument, Pruefstand stand) {
        return Objects.equals(geprueft(kennung(dokument, stand)), stand.wert());
    }

    /**
     * Für den Verlauf. Läuft in einer Transaktion mit {@code Zugriff.alsDienst}. Ob die Person das darf, prüft der
     * Aufrufer.
     *
     * @param nimmtZurueck Eintrag im Protokoll
     */
    void stelleHer(UUID ich, UUID dokument, Pruefstand stand, UUID nimmtZurueck) {
        setze(ich, kennung(dokument, stand), stand.wert(), nimmtZurueck);
    }

    private static Kennung kennung(UUID dokument, Pruefstand stand) {
        return new Kennung(dokument, Faktart.aus(stand.art()), stand.gelesen());
    }

    private static Pruefstand pruefstand(Kennung kennung, @Nullable String wert) {
        return new Pruefstand(kennung.art().gespeichert(), kennung.gelesen(), wert);
    }

    private void wechsle(
            UUID ich, Kennung kennung, @Nullable String bisher, @Nullable String neu, @Nullable UUID nimmtZurueck) {
        if (dokumente.finde(ich, List.of(kennung.dokument())).isEmpty()) {
            throw new NichtGefunden();
        }
        sperre(kennung.dokument());
        if (!Objects.equals(geprueft(kennung), bisher)) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("fakt.fehler.inzwischenGeaendert"));
        }
        setze(ich, kennung, neu, nimmtZurueck);
    }

    /** @param wert {@code null} nimmt die Prüfung zurück */
    private void setze(UUID ich, Kennung kennung, @Nullable String wert, @Nullable UUID nimmtZurueck) {
        sperre(kennung.dokument());
        String vorher = geprueft(kennung);
        String art = kennung.art().gespeichert();
        if (wert == null) {
            jdbc.sql("delete from faktpruefung where dokument_id = ? and art = ? and gelesen = ?")
                    .params(kennung.dokument(), art, kennung.gelesen())
                    .update();
        } else {
            jdbc.sql("""
                            insert into faktpruefung (dokument_id, art, gelesen, wert, vergleichswert, person_id)
                            values (?, ?, ?, ?, ?, ?)
                            on conflict (dokument_id, art, gelesen) do update
                              set wert = excluded.wert, vergleichswert = excluded.vergleichswert,
                                  person_id = excluded.person_id, geprueft_am = now()
                            """)
                    .params(kennung.dokument(), art, kennung.gelesen(), wert, vergleichswert(kennung.art(), wert), ich)
                    .update();
        }
        protokoll.schreibe(new Protokoll.Aenderung(
                ich,
                Faktenverlauf.GEPRUEFT,
                kennung.dokument(),
                null,
                pruefstand(kennung, vorher),
                pruefstand(kennung, wert),
                nimmtZurueck));
    }

    private void sperre(UUID dokument) {
        jdbc.sql("select from dokument where id = ? for no key update")
                .param(dokument)
                .query((satz, zeile) -> true)
                .optional();
    }

    private @Nullable String geprueft(Kennung kennung) {
        return jdbc.sql("select wert from faktpruefung where dokument_id = ? and art = ? and gelesen = ?")
                .params(kennung.dokument(), kennung.art().gespeichert(), kennung.gelesen())
                .query(String.class)
                .optional()
                .orElse(null);
    }

    private static String bereinige(Faktart art, @Nullable String eingabe) {
        String wert = eingabe == null
                ? ""
                : eingabe.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        if (wert.isEmpty() || wert.length() > WERT_HOECHSTENS) {
            throw abgelehnt(Text.von("fakt.fehler.laenge", "hoechstens", WERT_HOECHSTENS));
        }
        vergleichswert(art, wert);
        return wert;
    }

    /** Unabhängig von der Schreibweise. Wirft {@link Abgelehnt}, wenn es den Wert so nicht geben kann. */
    public static String vergleichswert(Faktart art, String wert) {
        String zeichen = Werte.zeichen(wert);
        return switch (art) {
            case IBAN, STEUER_ID -> {
                if (!(art == Faktart.IBAN ? Pruefziffern.iban(zeichen) : Pruefziffern.steuerId(zeichen))) {
                    throw abgelehnt(Text.von("fakt.fehler.pruefziffer"));
                }
                yield zeichen;
            }
            case STEUERNUMMER -> {
                if (!zeichen.matches("\\d{10,13}")) {
                    throw abgelehnt(Text.von("fakt.fehler.steuernummer"));
                }
                yield zeichen;
            }
            case BETRAG -> Werte.betrag(wert).orElseThrow(() -> abgelehnt(Text.von("fakt.fehler.betrag")));
            case FRIST, DATUM, BESCHEIDDATUM, GEBURTSDATUM ->
                Werte.datum(wert).orElseThrow(() -> abgelehnt(Text.von("fakt.fehler.datum")));
            // Die prüft und ändert jemand in der Vertragsübersicht.
            case VERTRAG -> throw new NichtGefunden();
            case NUMMER, ANSCHRIFT, SONSTIGES -> {
                if (zeichen.isEmpty()) {
                    throw abgelehnt(Text.von("fakt.fehler.laenge", "hoechstens", WERT_HOECHSTENS));
                }
                yield art == Faktart.ANSCHRIFT ? Werte.anschrift(wert) : zeichen;
            }
        };
    }

    private static Abgelehnt abgelehnt(Text text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, text);
    }
}
