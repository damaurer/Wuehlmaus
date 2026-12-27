package io.github.damaurer.wuehlmaus.versand;

import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.NeueFassung;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.Versandentwurf;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.versand.Versandkarten.Versandangaben;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Bereitet E-Mails mit einer gerade ausgefüllten Fassung vor. Die Fassung kommt erst zum Original, wenn die E-Mail
 * verschickt ist. Verwirft die Person die E-Mail, ist auch die Fassung weg.
 */
@Component
public class Fassungsversand {

    /** @param dokumente Nummern weiterer Dokumente für den Anhang */
    public record Anschreiben(
            @Nullable UUID postfach,
            @Nullable String empfaenger,
            @Nullable String betreff,
            @Nullable String text,
            @Nullable List<Long> dokumente) {}

    private final JdbcClient jdbc;
    private final Versandkarten karten;
    private final Fassungen fassungen;

    Fassungsversand(JdbcClient jdbc, Versandkarten karten, Fassungen fassungen) {
        this.jdbc = jdbc;
        this.karten = karten;
        this.fassungen = fassungen;
    }

    /**
     * Die E-Mail, mit der die Person eine Fassung dieses Dokuments gerade verschicken will. Eine unklare zählt nicht: Sie
     * ist vielleicht schon da, und die Person muss es noch einmal versuchen können.
     *
     * @param schreiben welches. {@code null} für das ausgefüllte Formular
     */
    public Optional<UUID> offene(UUID ich, UUID dokument, @Nullable Schreibenart schreiben) {
        return jdbc.sql("""
                        select k.id from versandkarte k
                         where k.person_id = :ich
                           and exists (select from versandanhang a join datei f on f.id = a.fassung_id
                                        where a.karte_id = k.id and a.dokument_id = :dokument
                                          and f.versandkarte_id is not null
                                          and f.schreiben is not distinct from cast(:schreiben as text))
                           and not exists (select from sendung s
                                            where s.karte_id = k.id and s.zustand in ('gesendet', 'unklar'))
                         order by k.id desc limit 1
                        """)
                .param("ich", ich)
                .param("dokument", dokument)
                .param("schreiben", schreiben == null ? null : schreiben.gespeichert())
                .query(UUID.class)
                .optional();
    }

    /**
     * Legt nur eine Karte an. Verschickt wird dabei nichts.
     *
     * @param neue die erste geht hinaus, alle zusammen kommen danach zum Original
     * @param vorlage Prüfsumme des leeren Formulars. Fehlt bei einem Schreiben
     * @return die Id der Karte
     */
    public UUID lege(UUID ich, UUID dokument, List<NeueFassung> neue, @Nullable String vorlage, Anschreiben anschreiben)
            throws IOException, InterruptedException {
        karten.pruefe(ich, angaben(anschreiben, List.of()));
        raeumeAuf(ich, dokument);
        UUID karte = UUID.randomUUID();
        List<UUID> ids = fassungen.bereiteVor(ich, dokument, neue, new Versandentwurf(karte, vorlage));
        try {
            return karten.lege(ich, karte, angaben(anschreiben, ids.subList(0, 1)));
        } catch (RuntimeException e) {
            fassungen.verwirfEntwuerfe(ich, karte);
            throw e;
        }
    }

    /** Entwürfe, deren E-Mail es nicht mehr gibt oder die ohne sie hinausging. */
    private void raeumeAuf(UUID ich, UUID dokument) throws IOException, InterruptedException {
        List<UUID> verwaiste = Zugriff.alsDienst(
                () -> jdbc.sql("""
                        select distinct f.versandkarte_id from datei f
                         where f.dokument_id = ? and f.fassung_von = ? and f.versandkarte_id is not null
                           and not exists (select from versandanhang a join datei g on g.id = a.fassung_id
                                            where g.versandkarte_id = f.versandkarte_id)
                        """).params(dokument, ich).query(UUID.class).list());
        for (UUID karte : verwaiste) {
            fassungen.verwirfEntwuerfe(ich, karte);
        }
    }

    private static Versandangaben angaben(Anschreiben anschreiben, List<UUID> fassungen) {
        return new Versandangaben(
                anschreiben.postfach(),
                null,
                anschreiben.empfaenger(),
                anschreiben.betreff(),
                anschreiben.text(),
                anschreiben.dokumente(),
                null,
                fassungen);
    }
}
