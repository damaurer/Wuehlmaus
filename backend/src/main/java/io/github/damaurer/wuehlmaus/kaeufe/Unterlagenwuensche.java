package io.github.damaurer.wuehlmaus.kaeufe;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart;
import io.github.damaurer.wuehlmaus.kaeufe.Unterlagenwuensche.Zuordnung;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Die Tabelle {@code kaufunterlage}. Im Verlauf steht es bei der Unterlage. */
@Component
class Unterlagenwuensche implements Verlaufsart<Zuordnung> {

    static final String GEAENDERT = "kaufunterlage_geaendert";

    /**
     * Steht so auch im Protokoll.
     *
     * @param kauf der Beleg
     * @param passt fehlt, wenn die App entscheidet
     */
    record Zuordnung(UUID kauf, @Nullable Boolean passt) {}

    private final JdbcClient jdbc;
    private final Protokoll protokoll;
    private final Dokumente dokumente;

    Unterlagenwuensche(JdbcClient jdbc, Protokoll protokoll, Dokumente dokumente) {
        this.dokumente = dokumente;
        this.jdbc = jdbc;
        this.protokoll = protokoll;
    }

    /** Läuft mit {@code Zugriff.alsDienst}. Ob die Person beide Dokumente sehen darf, ist geprüft. */
    @Transactional(propagation = Propagation.MANDATORY)
    void setze(UUID ich, UUID kauf, UUID unterlage, boolean passt) {
        sperre(unterlage);
        Zuordnung bisher = zuordnung(kauf, unterlage);
        Zuordnung neu = new Zuordnung(kauf, passt);
        if (!neu.equals(bisher)) {
            speichere(unterlage, neu);
            protokoll.schreibe(new Protokoll.Aenderung(ich, GEAENDERT, unterlage, null, bisher, neu, null));
        }
    }

    private Zuordnung zuordnung(UUID kauf, UUID unterlage) {
        return new Zuordnung(
                kauf,
                jdbc.sql("select passt from kaufunterlage where kauf_id = ? and dokument_id = ?")
                        .params(kauf, unterlage)
                        .query(Boolean.class)
                        .optional()
                        .orElse(null));
    }

    private void speichere(UUID unterlage, Zuordnung zuordnung) {
        if (zuordnung.passt() == null) {
            jdbc.sql("delete from kaufunterlage where kauf_id = ? and dokument_id = ?")
                    .params(zuordnung.kauf(), unterlage)
                    .update();
            return;
        }
        jdbc.sql("""
                        insert into kaufunterlage (kauf_id, dokument_id, passt) values (?, ?, ?)
                        on conflict (kauf_id, dokument_id) do update set passt = excluded.passt, geaendert_am = now()
                        """).params(zuordnung.kauf(), unterlage, zuordnung.passt()).update();
    }

    private void sperre(UUID unterlage) {
        jdbc.sql("select from dokument where id = ? for no key update")
                .param(unterlage)
                .query((satz, zeile) -> true)
                .optional();
    }

    @Override
    public String art() {
        return GEAENDERT;
    }

    @Override
    public Class<Zuordnung> stand() {
        return Zuordnung.class;
    }

    /** Den Kauf nennt es nicht, denn wer die Unterlage sieht, sieht nicht immer auch den Beleg. */
    @Override
    public Text text(Eintrag<Zuordnung> eintrag) {
        Boolean passt = eintrag.nachher().passt();
        return passt == null
                ? Text.von("verlauf.kaufunterlageOffen")
                : passt ? Text.von("verlauf.kaufunterlagePasst") : Text.von("verlauf.kaufunterlagePasstNicht");
    }

    @Override
    public String gegenstand(Eintrag<Zuordnung> eintrag) {
        return "kaufunterlage " + eintrag.nachher().kauf();
    }

    @Override
    public boolean ruecknehmbar() {
        return true;
    }

    @Override
    public @Nullable Hindernis hindernis(UUID ich, Eintrag<Zuordnung> eintrag) {
        UUID kauf = eintrag.nachher().kauf();
        return dokumente.sichtbare(ich, List.of(kauf)).contains(kauf)
                        && zuordnung(kauf, eintrag.dokument()).equals(eintrag.nachher())
                ? null
                : Hindernis.inzwischenAnders();
    }

    @Override
    public void nimmZurueck(UUID ich, Eintrag<Zuordnung> eintrag, boolean sichtBestaetigt) {
        sperre(eintrag.dokument());
        Zuordnung vorher =
                eintrag.vorher() == null ? new Zuordnung(eintrag.nachher().kauf(), null) : eintrag.vorher();
        speichere(eintrag.dokument(), vorher);
        protokoll.schreibe(new Protokoll.Aenderung(
                ich, GEAENDERT, eintrag.dokument(), null, eintrag.nachher(), vorher, eintrag.id()));
    }
}
