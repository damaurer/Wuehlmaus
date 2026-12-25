package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.NoSuchFileException;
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

    /** Alle haben denselben Inhalt. Die aus der eigenen Ablage kommen zuerst, Duplikate zuletzt, vermisste fehlen. */
    public List<Original> zu(UUID dokument) {
        return jdbc.sql("""
                        select id, pfad, encode(sha256, 'hex') as sha256, groesse, ablage_id is not null as eigene
                          from datei where dokument_id = ? and vermisst_seit is null order by duplikat, eigene desc, id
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
        try {
            return quelle(original.eigene()).lies(original.pfad());
        } catch (NoSuchFileException e) {
            // Vielleicht zieht sie gerade um oder ist es eben.
            for (Ort ort : jetzigeOrte(original.id())) {
                try {
                    return quelle(ort.eigene()).lies(ort.pfad());
                } catch (NoSuchFileException auchNicht) {
                    e.addSuppressed(auchNicht);
                }
            }
            throw e;
        }
    }

    private Dateiquelle quelle(boolean eigene) throws AblageNichtErreichbar {
        return eigene
                ? ablage.ablage()
                : bestand.quelle()
                        .orElseThrow(
                                () -> new AblageNichtErreichbar("Der Ordner mit den vorhandenen Dokumenten fehlt."));
    }

    private record Ort(Ablagepfad pfad, boolean eigene) {}

    private List<Ort> jetzigeOrte(UUID datei) {
        return jdbc.sql("""
                        select nach_pfad, nach_quelle_id is null from dateibewegung
                         where datei_id = :datei and zustand = 'geplant'
                        union all select pfad, quelle_id is null from datei where id = :datei
                        """)
                .param("datei", datei)
                .query((satz, zeile) -> new Ort(new Ablagepfad(satz.getString(1)), satz.getBoolean(2)))
                .list();
    }
}
