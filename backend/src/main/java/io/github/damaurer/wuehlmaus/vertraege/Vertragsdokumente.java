package io.github.damaurer.wuehlmaus.vertraege;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart;
import io.github.damaurer.wuehlmaus.vertraege.Quelldokument.Stand;
import io.github.damaurer.wuehlmaus.vertraege.Quelldokument.Zuordnung;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Die Tabelle {@code vertragsdokument}. Darin steht je Dokument, was jemand zu seinem Vertrag gesagt hat. */
@Component
class Vertragsdokumente implements Verlaufsart<Stand> {

    static final String GEAENDERT = "vertrag_geaendert";

    /** @param art siehe {@link Quelldokument#art} */
    record Zeile(UUID id, @Nullable String art, @Nullable UUID absender, Stand hand) {}

    private static final String STAND = "v.zuordnung, v.mit_dokument_id, v.angaben, v.angaben_am, v.als_frist";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Protokoll protokoll;

    Vertragsdokumente(JdbcClient jdbc, JsonMapper json, Protokoll protokoll) {
        this.jdbc = jdbc;
        this.json = json;
        this.protokoll = protokoll;
    }

    /** Alle, die zu einem Vertrag gehören könnten. Ob die Person sie sehen darf, prüft der Aufrufer. */
    List<Zeile> alle() {
        return jdbc.sql("select d.id, t.name as art, d.absender_id, " + STAND + """

                          from dokument d left join dokumenttyp t on t.id = d.dokumenttyp_id
                          left join vertragsdokument v on v.dokument_id = d.id
                         where t.name = 'Vertrag' or v.dokument_id is not null
                            or d.id in (select dokument_id from fakt where art = 'vertrag')
                         order by d.nummer
                        """)
                .query((satz, nr) -> new Zeile(
                        satz.getObject("id", UUID.class),
                        satz.getString("art"),
                        satz.getObject("absender_id", UUID.class),
                        lies(satz)))
                .list();
    }

    /** Ob überhaupt ein Kündigungstag unter den Fristen steht. Sonst muss dafür niemand rechnen. */
    boolean gibtFristen() {
        return jdbc.sql("select exists (select from vertragsdokument where als_frist)")
                .query(Boolean.class)
                .single();
    }

    Stand stand(UUID dokument) {
        return jdbc.sql("select " + STAND + " from vertragsdokument v where v.dokument_id = ?")
                .param(dokument)
                .query((satz, nr) -> lies(satz))
                .optional()
                .orElse(Stand.LEER);
    }

    /** Läuft mit {@code Zugriff.alsDienst}. Ob die Person das Dokument sehen darf, ist geprüft. */
    @Transactional(propagation = Propagation.MANDATORY)
    void aendere(UUID ich, UUID dokument, UnaryOperator<Stand> aenderung) {
        sperre(dokument);
        Stand bisher = stand(dokument);
        Stand neu = aenderung.apply(bisher);
        if (!neu.equals(bisher)) {
            pruefeKreis(dokument, neu.mit());
            speichere(dokument, neu);
            protokoll.schreibe(new Protokoll.Aenderung(ich, GEAENDERT, dokument, null, bisher, neu, null));
        }
    }

    /** Gehörte A zu B und B zu A, stünde keines von beiden mehr bei einem Vertrag. */
    private void pruefeKreis(UUID dokument, @Nullable UUID mit) {
        boolean kreis = mit != null
                && jdbc.sql("""
                        with recursive kette (id) as (
                          select cast(? as uuid)
                          union
                          select v.mit_dokument_id from vertragsdokument v join kette k on v.dokument_id = k.id
                           where v.mit_dokument_id is not null)
                        select exists (select from kette where id = ?)
                        """).params(mit, dokument).query(Boolean.class).single();
        if (kreis) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("vertrag.fehler.kreis"));
        }
    }

    private void speichere(UUID dokument, Stand stand) {
        if (stand.equals(Stand.LEER)) {
            jdbc.sql("delete from vertragsdokument where dokument_id = ?")
                    .param(dokument)
                    .update();
            return;
        }
        jdbc.sql("""
                        insert into vertragsdokument
                          (dokument_id, zuordnung, mit_dokument_id, angaben, angaben_am, als_frist)
                        values (?, ?, cast(? as uuid), cast(? as jsonb), ?, ?)
                        on conflict (dokument_id) do update
                          set zuordnung = excluded.zuordnung, mit_dokument_id = excluded.mit_dokument_id,
                              angaben = excluded.angaben, angaben_am = excluded.angaben_am,
                              als_frist = excluded.als_frist
                        """)
                .params(
                        dokument,
                        stand.zuordnung() == Zuordnung.AUTOMATISCH
                                ? null
                                : stand.zuordnung().name().toLowerCase(Locale.ROOT),
                        stand.mit(),
                        stand.angaben() == null ? null : json.writeValueAsString(stand.angaben()),
                        stand.am(),
                        stand.alsFrist())
                .update();
    }

    private Stand lies(ResultSet satz) throws SQLException {
        String zuordnung = satz.getString("zuordnung");
        String angaben = satz.getString("angaben");
        return new Stand(
                zuordnung == null ? Zuordnung.AUTOMATISCH : Zuordnung.valueOf(zuordnung.toUpperCase(Locale.ROOT)),
                satz.getObject("mit_dokument_id", UUID.class),
                angaben == null ? null : json.readValue(angaben, Handangaben.class),
                satz.getObject("angaben_am", LocalDate.class),
                satz.getBoolean("als_frist"));
    }

    private void sperre(UUID dokument) {
        jdbc.sql("select from dokument where id = ? for no key update")
                .param(dokument)
                .query((satz, zeile) -> true)
                .optional();
    }

    @Override
    public String art() {
        return GEAENDERT;
    }

    @Override
    public Class<Stand> stand() {
        return Stand.class;
    }

    @Override
    public Text text(Eintrag<Stand> eintrag) {
        Stand vorher = eintrag.vorher() == null ? Stand.LEER : eintrag.vorher();
        Stand nachher = eintrag.nachher();
        return vorher.alsFrist() != nachher.alsFrist()
                ? nachher.alsFrist() ? Text.von("verlauf.vertragFrist") : Text.von("verlauf.vertragKeineFrist")
                : vorher.zuordnung() != nachher.zuordnung() || !Objects.equals(vorher.mit(), nachher.mit())
                        ? Text.von("verlauf.vertragZuordnung")
                        : Text.von("verlauf.vertragAngaben");
    }

    @Override
    public String gegenstand(Eintrag<Stand> eintrag) {
        return "vertrag";
    }

    @Override
    public boolean ruecknehmbar() {
        return true;
    }

    @Override
    public @Nullable Hindernis hindernis(UUID ich, Eintrag<Stand> eintrag) {
        return stand(eintrag.dokument()).equals(eintrag.nachher()) ? null : Hindernis.inzwischenAnders();
    }

    @Override
    public void nimmZurueck(UUID ich, Eintrag<Stand> eintrag, boolean sichtBestaetigt) {
        sperre(eintrag.dokument());
        Stand vorher = eintrag.vorher() == null ? Stand.LEER : eintrag.vorher();
        boolean mitFehlt = vorher.mit() != null
                && !jdbc.sql("select exists (select from dokument where id = ?)")
                        .param(vorher.mit())
                        .query(Boolean.class)
                        .single();
        Stand neu = mitFehlt
                ? new Stand(Zuordnung.AUTOMATISCH, null, vorher.angaben(), vorher.am(), vorher.alsFrist())
                : vorher;
        pruefeKreis(eintrag.dokument(), neu.mit());
        speichere(eintrag.dokument(), neu);
        protokoll.schreibe(new Protokoll.Aenderung(
                ich, GEAENDERT, eintrag.dokument(), null, eintrag.nachher(), neu, eintrag.id()));
    }
}
