package io.github.damaurer.wuehlmaus.kontobewegungen;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart;
import io.github.damaurer.wuehlmaus.fakten.Bezahlung;
import io.github.damaurer.wuehlmaus.kontobewegungen.Zahlungszuordnungen.Buchungsstand;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Die Tabelle {@code zahlungszuordnung}. Passt eine Buchung zu einer Rechnung, gilt diese als bezahlt. */
@Component
class Zahlungszuordnungen implements Verlaufsart<Buchungsstand> {

    static final String ZUGEORDNET = "buchung_zugeordnet";

    /**
     * @param vorgang die Buchung
     * @param passt fehlt, solange es niemand gesagt hat
     * @param gelesen welche Fristen dadurch als bezahlt gelten. Leer, wenn sie es schon vorher waren
     */
    record Buchungsstand(UUID vorgang, @Nullable Boolean passt, List<String> gelesen) {

        boolean bezahlt() {
            return Boolean.TRUE.equals(passt);
        }
    }

    private final JdbcClient jdbc;
    private final Protokoll protokoll;
    private final Bezahlung bezahlung;

    Zahlungszuordnungen(JdbcClient jdbc, Protokoll protokoll, Bezahlung bezahlung) {
        this.jdbc = jdbc;
        this.protokoll = protokoll;
        this.bezahlung = bezahlung;
    }

    /**
     * Von selbst, und nur, wenn noch niemand etwas dazu gesagt hat. Läuft mit {@code Zugriff.alsDienst}.
     *
     * @param offen siehe {@link Bezahlung#offen}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void setzeVonSelbst(UUID rechnung, UUID vorgang, List<String> offen) {
        if (sperre(rechnung) && stand(rechnung, vorgang).passt() == null) {
            wechsle(null, rechnung, new Buchungsstand(vorgang, true, offen), null);
        }
    }

    /** Läuft mit {@code Zugriff.alsDienst}. Ob die Person beides sehen darf, ist geprüft. */
    @Transactional(propagation = Propagation.MANDATORY)
    void setze(UUID ich, UUID rechnung, UUID vorgang, boolean passt, List<String> offen) {
        sperre(rechnung);
        if (!Objects.equals(stand(rechnung, vorgang).passt(), passt)) {
            wechsle(ich, rechnung, new Buchungsstand(vorgang, passt, passt ? offen : List.of()), null);
        }
    }

    private void wechsle(@Nullable UUID ich, UUID rechnung, Buchungsstand neu, @Nullable UUID nimmtZurueck) {
        Buchungsstand bisher = stand(rechnung, neu.vorgang());
        if (neu.passt() == null) {
            jdbc.sql("delete from zahlungszuordnung where dokument_id = ? and vorgang = ?")
                    .params(rechnung, neu.vorgang())
                    .update();
        } else {
            jdbc.sql("""
                            insert into zahlungszuordnung (dokument_id, vorgang, passt, gelesen, person_id)
                            values (?, ?, ?, ?, cast(? as uuid))
                            on conflict (dokument_id, vorgang) do update
                              set passt = excluded.passt, gelesen = excluded.gelesen,
                                  person_id = excluded.person_id, seit = now()
                            """)
                    .params(rechnung, neu.vorgang(), neu.passt(), neu.gelesen().toArray(String[]::new), ich)
                    .update();
        }
        if (neu.bezahlt()) {
            bezahlung.vermerke(ich, rechnung, neu.gelesen(), true);
        } else if (bisher.bezahlt()) {
            bezahlung.vermerke(ich, rechnung, bisher.gelesen(), false);
        }
        protokoll.schreibe(new Protokoll.Aenderung(ich, ZUGEORDNET, rechnung, null, bisher, neu, nimmtZurueck));
    }

    private Buchungsstand stand(UUID rechnung, UUID vorgang) {
        return jdbc.sql("select passt, gelesen from zahlungszuordnung where dokument_id = ? and vorgang = ?")
                .params(rechnung, vorgang)
                .query((satz, nr) -> new Buchungsstand(vorgang, satz.getBoolean("passt"), List.of((String[])
                        satz.getArray("gelesen").getArray())))
                .optional()
                .orElseGet(() -> new Buchungsstand(vorgang, null, List.of()));
    }

    /** Gibt es die Buchung in keinem Export mehr, erinnert nur noch der Verlauf daran. */
    void raeumeAuf() {
        jdbc.sql("""
                        delete from zahlungszuordnung z
                         where not exists (select from buchung b where b.vorgang = z.vorgang)
                        """).update();
    }

    /** @return ob es das Dokument noch gibt */
    private boolean sperre(UUID dokument) {
        return jdbc.sql("select id from dokument where id = ? for no key update")
                .param(dokument)
                .query(UUID.class)
                .optional()
                .isPresent();
    }

    @Override
    public String art() {
        return ZUGEORDNET;
    }

    @Override
    public Class<Buchungsstand> stand() {
        return Buchungsstand.class;
    }

    /** Ohne Namen und Tag der Buchung, denn die darf vielleicht nicht jeder sehen, der die Rechnung sieht. */
    @Override
    public Text text(Eintrag<Buchungsstand> eintrag) {
        Buchungsstand stand = eintrag.nachher();
        return stand.passt() == null
                ? Text.von("verlauf.buchungOffen")
                : stand.passt() ? Text.von("verlauf.buchungPasst") : Text.von("verlauf.buchungPasstNicht");
    }

    @Override
    public String gegenstand(Eintrag<Buchungsstand> eintrag) {
        return "buchung " + eintrag.nachher().vorgang();
    }

    @Override
    public boolean ruecknehmbar() {
        return true;
    }

    @Override
    public @Nullable Hindernis hindernis(UUID ich, Eintrag<Buchungsstand> eintrag) {
        Buchungsstand jetzt = stand(eintrag.dokument(), eintrag.nachher().vorgang());
        return Objects.equals(jetzt.passt(), eintrag.nachher().passt()) ? null : Hindernis.inzwischenAnders();
    }

    /** Was die App von selbst zugeordnet hat, ordnete sie sonst gleich wieder zu. Deshalb passt es danach nicht. */
    @Override
    public void nimmZurueck(UUID ich, Eintrag<Buchungsstand> eintrag, boolean sichtBestaetigt) {
        sperre(eintrag.dokument());
        Buchungsstand vorher = eintrag.vorher();
        UUID vorgang = eintrag.nachher().vorgang();
        Buchungsstand neu = vorher == null || eintrag.person() == null && vorher.passt() == null
                ? new Buchungsstand(vorgang, false, List.of())
                : vorher;
        wechsle(ich, eintrag.dokument(), neu, eintrag.id());
    }
}
