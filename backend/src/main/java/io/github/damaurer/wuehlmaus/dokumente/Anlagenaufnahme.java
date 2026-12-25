package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.ablage.Eintrag;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.dokumente.Dokumentaufnahme.NeueDatei;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Macht aus Dateien, die keinen Ordner als Quelle haben, Dokumente, etwa aus Nachrichten und dem Browser. Nur mit {@code Zugriff.alsDienst}. */
@Component
public class Anlagenaufnahme {

    /**
     * @param datei liegt schon in der eigenen Ablage, gehört aber noch zu keinem Dokument. Fehlt, wenn es ein Dokument
     *     mit diesem Inhalt schon dort gibt
     */
    public record Abgelegt(Eintrag.@Nullable Datei datei, Pruefsumme inhalt, String name) {}

    /**
     * @param quelle woher sie kommt
     * @param schluessel woran die Quelle sie wiedererkennt
     * @param titel vorläufig, den richtigen bestimmt der Inhalt
     * @param person die sie bekommen hat
     * @param nurFuerSie niemand sonst sieht das Dokument
     * @param altbestand lag schon dort, als die Quelle dazukam. Es kommt nach allem Neuen an die Reihe und nicht unter
     *     die Neuigkeiten
     */
    public record Anlage(
            UUID quelle,
            String schluessel,
            Abgelegt datei,
            String titel,
            UUID person,
            boolean nurFuerSie,
            boolean altbestand) {}

    /** @param neu ohne diese Anlage gäbe es das Dokument nicht */
    public record Aufgenommen(UUID dokument, boolean neu) {}

    private final JdbcClient jdbc;
    private final Dokumentaufnahme aufnahme;
    private final Dateibewegungen bewegungen;
    private final Dateiablage dateiablage;

    Anlagenaufnahme(JdbcClient jdbc, Dokumentaufnahme aufnahme, Dateibewegungen bewegungen, Dateiablage dateiablage) {
        this.jdbc = jdbc;
        this.aufnahme = aufnahme;
        this.bewegungen = bewegungen;
        this.dateiablage = dateiablage;
    }

    /**
     * Bringt eine Datei in die Ablage, noch außerhalb der Transaktion.
     *
     * @param name wie sie dort heißt, wo sie herkommt
     */
    public Abgelegt lege(String name, Path datei, Pruefsumme inhalt) throws IOException, InterruptedException {
        String bereinigt = Namen.bereinigter(name);
        if (vorhanden(inhalt)) {
            return new Abgelegt(null, inhalt, bereinigt);
        }
        Ablagepfad pfad = bewegungen.lege(bereinigt, datei, inhalt);
        return new Abgelegt(dateiablage.ablage().angaben(pfad), inhalt, bereinigt);
    }

    /**
     * Gibt es den Inhalt schon, gehört die Anlage zum vorhandenen Dokument. Das bleibt so beschränkt, wie es ist. War es
     * selbst beschränkt, darf es danach auch die Person sehen, die es hier bekommen hat.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Aufgenommen nimmAuf(Anlage anlage) {
        Abgelegt datei = anlage.datei();
        aufnahme.sperreInhalte(datei.inhalt().sha256());
        Optional<UUID> bisher = aufnahme.mitInhalt(datei.inhalt().sha256());
        UUID dokument;
        if (datei.datei() == null) {
            dokument = bisher.orElseThrow(() -> new IllegalStateException("Die Datei gibt es nicht mehr"));
            aufnahme.vermerkeHerkunft(dokument, anlage.quelle(), anlage.schluessel());
        } else {
            dokument = nimmAuf(anlage, datei.datei());
        }
        if (bisher.isEmpty() && anlage.nurFuerSie()) {
            jdbc.sql("update dokument set beschraenkt_selbst = true where id = ?")
                    .param(dokument)
                    .update();
        }
        jdbc.sql("""
                        insert into zugriff (dokument_id, person_id)
                        select id, ? from dokument where id = ? and beschraenkt_selbst
                        on conflict do nothing
                        """).params(anlage.person(), dokument).update();
        return new Aufgenommen(dokument, bisher.isEmpty());
    }

    private UUID nimmAuf(Anlage anlage, Eintrag.Datei datei) {
        Abgelegt abgelegt = anlage.datei();
        UUID id = aufnahme.nimmAuf(new NeueDatei(
                anlage.quelle(),
                datei,
                null,
                Dateibewegungen.istDuplikat(datei.pfad()),
                abgelegt.inhalt(),
                MediaTypeFactory.getMediaType(abgelegt.name())
                        .orElse(MediaType.APPLICATION_OCTET_STREAM)
                        .toString(),
                anlage.titel(),
                anlage.altbestand(),
                anlage.person(),
                anlage.schluessel()));
        return jdbc.sql("select dokument_id from datei where id = ?")
                .param(id)
                .query(UUID.class)
                .single();
    }

    private boolean vorhanden(Pruefsumme inhalt) {
        return jdbc.sql("""
                        select exists (select from datei f join dokument d on d.id = f.dokument_id
                                        where f.sha256 = decode(?, 'hex') and f.ablage_id is not null
                                          and f.vermisst_seit is null and d.geloescht_am is null)
                        """).param(inhalt.sha256()).query(Boolean.class).single();
    }
}
