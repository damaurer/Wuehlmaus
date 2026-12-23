package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Findet und öffnet die Dateien eines Dokuments, egal ob in der eigenen Ablage oder im Bestand. */
@Component
public class Originale {

    /** @param eigene ob die Datei in der eigenen Ablage liegt */
    public record Original(UUID id, Ablagepfad pfad, Pruefsumme pruefsumme, long groesse, boolean eigene) {

        /** Der Name der Datei ohne die Ordner davor. */
        public String name() {
            return pfad.wert().substring(pfad.wert().lastIndexOf('/') + 1);
        }
    }

    private final JdbcClient jdbc;
    private final Dateiablage ablage;
    private final Bestandsordner bestand;

    Originale(JdbcClient jdbc, Dateiablage ablage, Bestandsordner bestand) {
        this.jdbc = jdbc;
        this.ablage = ablage;
        this.bestand = bestand;
    }

    /** Alle haben denselben Inhalt. Die aus der eigenen Ablage kommen zuerst, vermisste fehlen. */
    public List<Original> zu(UUID dokument) {
        return jdbc.sql("""
                        select id, pfad, encode(sha256, 'hex') as sha256, groesse, ablage_id is not null as eigene
                          from datei where dokument_id = ? and vermisst_seit is null order by eigene desc, id
                        """)
                .param(dokument)
                .query((satz, zeile) -> new Original(
                        satz.getObject("id", UUID.class),
                        new Ablagepfad(satz.getString("pfad")),
                        new Pruefsumme(satz.getString("sha256")),
                        satz.getLong("groesse"),
                        satz.getBoolean("eigene")))
                .list();
    }

    /** Der Aufrufer schließt den Stream. */
    public InputStream oeffne(Original original) throws IOException {
        Dateiquelle quelle = original.eigene()
                ? ablage.ablage()
                : bestand.quelle()
                        .orElseThrow(
                                () -> new AblageNichtErreichbar("Der Ordner mit den vorhandenen Dokumenten fehlt."));
        return quelle.lies(original.pfad());
    }
}
