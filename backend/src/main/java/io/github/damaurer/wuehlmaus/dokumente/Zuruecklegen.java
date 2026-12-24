package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau.Aenderung;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Die Datei kommt dorthin zurück, wo sie vor der letzten Bewegung lag. Der Ordner in der App bleibt. */
@Component
public class Zuruecklegen implements Aktionsart<Zuruecklegen.Angaben> {

    record Angaben(UUID dokument, UUID bewegung) {}

    private final Dokumente dokumente;
    private final Archivierung archivierung;
    private final JdbcClient jdbc;

    Zuruecklegen(Dokumente dokumente, Archivierung archivierung, JdbcClient jdbc) {
        this.dokumente = dokumente;
        this.archivierung = archivierung;
        this.jdbc = jdbc;
    }

    /** Wirft {@link Abgelehnt}, wenn es nichts zurückzunehmen gibt. */
    public Plan<?> plane(UUID ich, Dokument dokument) {
        var letzte = dokumente.bewegungen(ich, dokument.id()).stream()
                .filter(Dokumente.Dateiweg::ruecknehmbar)
                .findFirst()
                .orElseThrow(() -> new Abgelehnt(HttpStatus.CONFLICT, Text.von("bewegung.fehler.keine")));
        return new Plan<>(
                this,
                new Angaben(dokument.id(), letzte.id()),
                new Vorschau(
                        Text.von("aktion.dateiZuruecklegen"),
                        List.of(new Aenderung(Text.von("dokument.ortDerDatei"), letzte.nach(), letzte.von()))),
                Set.of(dokument.id()));
    }

    @Override
    public String name() {
        return "datei_zuruecklegen";
    }

    @Override
    public Class<Angaben> angaben() {
        return Angaben.class;
    }

    @Override
    public void fuehreAus(UUID ich, Angaben angaben) {
        archivierung.nimmZurueck(ich, angaben.bewegung());
    }

    /** Auch das ist eine Bewegung und lässt sich zurücknehmen. */
    @Override
    public void nimmZurueck(UUID ich, Angaben angaben) {
        UUID rueckweg = jdbc.sql(
                        "select id from dateibewegung where nimmt_zurueck = ? order by geplant_am desc limit 1")
                .param(angaben.bewegung())
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> new Abgelehnt(HttpStatus.CONFLICT, Text.von("bewegung.fehler.nichtDieLetzte")));
        archivierung.nimmZurueck(ich, rueckweg);
    }
}
