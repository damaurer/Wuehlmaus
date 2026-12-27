package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Bestandsordner;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.ablage.Dateiquelle;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.ablage.Quellenordner;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.NoSuchFileException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Findet und öffnet die Dateien eines Dokuments, egal ob in der eigenen Ablage, im Bestand oder in einem überwachten Ordner. */
@Component
public class Originale {

    /**
     * @param eigene ob die Datei in der eigenen Ablage liegt
     * @param ueberwacht der überwachte Ordner, in dem sie liegt. Ohne ihn und nicht in der eigenen Ablage liegt sie
     *     im Bestand
     */
    public record Original(
            UUID id,
            Ablagepfad pfad,
            Pruefsumme pruefsumme,
            long groesse,
            boolean eigene,
            @Nullable Ablagepfad ueberwacht) {

        /** Der Name der Datei ohne die Ordner davor. */
        public String name() {
            return pfad.wert().substring(pfad.wert().lastIndexOf('/') + 1);
        }
    }

    private final JdbcClient jdbc;
    private final Dateiablage ablage;
    private final Bestandsordner bestand;
    private final Quellenordner quellen;

    Originale(JdbcClient jdbc, Dateiablage ablage, Bestandsordner bestand, Quellenordner quellen) {
        this.quellen = quellen;
        this.jdbc = jdbc;
        this.ablage = ablage;
        this.bestand = bestand;
    }

    /** Alle haben denselben Inhalt, ausgefüllte {@link Fassungen} fehlen. Die aus der eigenen Ablage kommen zuerst, Duplikate zuletzt, vermisste fehlen. */
    public List<Original> zu(UUID dokument) {
        return jdbc.sql("""
                        select f.id, f.pfad, encode(f.sha256, 'hex') as sha256, f.groesse,
                               f.ablage_id is not null as eigene, q.pfad as ueberwacht
                          from datei f left join quelle q on q.id = f.quelle_id
                         where f.dokument_id = ? and f.vermisst_seit is null and f.fassung_am is null
                         order by f.duplikat, eigene desc, f.id
                        """)
                .param(dokument)
                .query((satz, zeile) -> new Original(
                        satz.getObject("id", UUID.class),
                        new Ablagepfad(satz.getString("pfad")),
                        new Pruefsumme(satz.getString("sha256")),
                        satz.getLong("groesse"),
                        satz.getBoolean("eigene"),
                        ordner(satz.getString("ueberwacht"))))
                .list();
    }

    /** Eine ausgefüllte Fassung, siehe {@link Fassungen}. */
    Optional<Original> fassung(UUID dokument, UUID id) {
        return jdbc.sql("""
                        select id, pfad, encode(sha256, 'hex') as sha256, groesse from datei
                         where dokument_id = ? and id = ? and fassung_am is not null
                        """)
                .params(dokument, id)
                .query((satz, zeile) -> new Original(
                        satz.getObject("id", UUID.class),
                        new Ablagepfad(satz.getString("pfad")),
                        new Pruefsumme(satz.getString("sha256")),
                        satz.getLong("groesse"),
                        true,
                        null))
                .optional();
    }

    /** Der Aufrufer schließt den Stream. */
    public InputStream oeffne(Original original) throws IOException {
        try {
            return quelle(original.eigene(), original.ueberwacht()).lies(original.pfad());
        } catch (NoSuchFileException e) {
            // Vielleicht zieht sie gerade um oder ist es eben.
            for (Ort ort : jetzigeOrte(original.id())) {
                try {
                    return quelle(ort.eigene(), ort.ueberwacht()).lies(ort.pfad());
                } catch (NoSuchFileException auchNicht) {
                    e.addSuppressed(auchNicht);
                }
            }
            throw e;
        }
    }

    private Dateiquelle quelle(boolean eigene, @Nullable Ablagepfad ueberwacht) throws AblageNichtErreichbar {
        if (eigene) {
            return ablage.ablage();
        }
        return (ueberwacht == null ? bestand.quelle() : quellen.quelle(ueberwacht))
                .orElseThrow(() -> new AblageNichtErreichbar("Der Ordner, in dem die Datei liegt, fehlt."));
    }

    private static @Nullable Ablagepfad ordner(@Nullable String pfad) {
        return pfad == null ? null : new Ablagepfad(pfad);
    }

    private record Ort(
            Ablagepfad pfad, boolean eigene, @Nullable Ablagepfad ueberwacht) {}

    private List<Ort> jetzigeOrte(UUID datei) {
        return jdbc.sql("""
                        select nach_pfad, nach_quelle_id is null, null from dateibewegung
                         where datei_id = :datei and zustand = 'geplant'
                        union all
                        select f.pfad, f.quelle_id is null, q.pfad
                          from datei f left join quelle q on q.id = f.quelle_id where f.id = :datei
                        """)
                .param("datei", datei)
                .query((satz, zeile) ->
                        new Ort(new Ablagepfad(satz.getString(1)), satz.getBoolean(2), ordner(satz.getString(3))))
                .list();
    }
}
