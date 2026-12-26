package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Jemand ist mit einem Formular fertig. Das gilt für alle, die das Dokument sehen: Abgeschickt wird es nur einmal. */
@Component
class Formularerledigung implements Verlaufsart<Formularerledigung.Fertigstand> {

    static final String ART = "formular_erledigt";

    /**
     * @param sha256 der Datei, zu der das Formular gehört
     * @param erledigt {@code false}, wenn es wieder offen ist
     */
    record Fertigstand(String sha256, boolean erledigt) {

        Fertigstand umgekehrt() {
            return new Fertigstand(sha256, !erledigt);
        }
    }

    /** @param person wer es gesagt hat. Fehlt, wenn es das Konto nicht mehr gibt */
    record Fertigmeldung(@Nullable String person, LocalDate am) {}

    private final JdbcClient jdbc;
    private final Protokoll protokoll;
    private final Clock uhr;

    Formularerledigung(JdbcClient jdbc, Protokoll protokoll, Clock uhr) {
        this.jdbc = jdbc;
        this.protokoll = protokoll;
        this.uhr = uhr;
    }

    Optional<Fertigmeldung> zu(UUID dokument, String sha256) {
        return jdbc.sql("""
                        select p.name, e.erledigt_am from formular_erledigt e left join person p on p.id = e.person_id
                         where e.dokument_id = ? and e.sha256 = decode(?, 'hex')
                        """)
                .params(dokument, sha256)
                .query((satz, zeile) -> new Fertigmeldung(
                        satz.getString("name"),
                        satz.getObject("erledigt_am", OffsetDateTime.class)
                                .atZoneSameInstant(uhr.getZone())
                                .toLocalDate()))
                .optional();
    }

    /**
     * Läuft in einer Transaktion mit {@code Zugriff.alsDienst}. Ob die Person das darf, prüft der Aufrufer.
     *
     * @return {@code false}, wenn es schon so war. Dann ist nichts geschehen
     */
    boolean wechsle(UUID ich, UUID dokument, String sha256, boolean erledigt) {
        sperre(dokument);
        if (istErledigt(dokument, sha256) == erledigt) {
            return false;
        }
        speichere(ich, dokument, new Fertigstand(sha256, erledigt), null);
        return true;
    }

    private void speichere(UUID ich, UUID dokument, Fertigstand neu, @Nullable UUID nimmtZurueck) {
        if (neu.erledigt()) {
            jdbc.sql("""
                            insert into formular_erledigt (dokument_id, sha256, person_id) values (?, ?, ?)
                            on conflict (dokument_id) do update
                              set sha256 = excluded.sha256, person_id = excluded.person_id, erledigt_am = now()
                            """)
                    .params(dokument, HexFormat.of().parseHex(neu.sha256()), ich)
                    .update();
        } else {
            jdbc.sql("delete from formular_erledigt where dokument_id = ?")
                    .param(dokument)
                    .update();
        }
        protokoll.schreibe(new Protokoll.Aenderung(ich, ART, dokument, null, neu.umgekehrt(), neu, nimmtZurueck));
    }

    private void sperre(UUID dokument) {
        jdbc.sql("select from dokument where id = ? for no key update")
                .param(dokument)
                .query((satz, zeile) -> true)
                .optional();
    }

    private boolean istErledigt(UUID dokument, String sha256) {
        return zu(dokument, sha256).isPresent();
    }

    @Override
    public String art() {
        return ART;
    }

    @Override
    public Class<Fertigstand> stand() {
        return Fertigstand.class;
    }

    @Override
    public Text text(Eintrag<Fertigstand> eintrag) {
        return eintrag.nachher().erledigt() ? Text.von("verlauf.formularErledigt") : Text.von("verlauf.formularOffen");
    }

    @Override
    public String gegenstand(Eintrag<Fertigstand> eintrag) {
        return "formular";
    }

    @Override
    public boolean ruecknehmbar() {
        return true;
    }

    @Override
    public @Nullable Hindernis hindernis(UUID ich, Eintrag<Fertigstand> eintrag) {
        Fertigstand stand = eintrag.nachher();
        return istErledigt(eintrag.dokument(), stand.sha256()) == stand.erledigt()
                ? null
                : Hindernis.inzwischenAnders();
    }

    @Override
    public void nimmZurueck(UUID ich, Eintrag<Fertigstand> eintrag, boolean sichtBestaetigt) {
        sperre(eintrag.dokument());
        speichere(ich, eintrag.dokument(), eintrag.nachher().umgekehrt(), eintrag.id());
    }
}
