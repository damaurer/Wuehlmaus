package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Entfernt ein Dokument für immer, samt Datei, Text, Fakten, Vektoren, Vorschaubild und allem, was der Chat daraus
 * gemacht hat. Was dazu in der Datenbank steht, kennt die Funktion {@code entferne_dokument}.
 *
 * <p>Zuerst verschwinden die Dateien, dann die Einträge. Bricht es dazwischen ab, macht der nächste Versuch weiter,
 * zurückholen lässt sich das Dokument dann schon nicht mehr.
 */
@Component
class Dokumententfernung implements Auftragsart {

    static final String NAME = "dokument_entfernen";
    static final String DOKUMENT = "dokument";

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Dateibewegungen bewegungen;
    private final Dokumentaufnahme aufnahme;

    Dokumententfernung(
            JdbcClient jdbc, TransactionTemplate transaktion, Dateibewegungen bewegungen, Dokumentaufnahme aufnahme) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.bewegungen = bewegungen;
        this.aufnahme = aufnahme;
    }

    static NeuerAuftrag auftrag(UUID dokument) {
        return NeuerAuftrag.fuer(NAME).mitAngaben(Map.of(DOKUMENT, dokument.toString()));
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Text bezeichnung() {
        return Text.von("auftrag.art.dokumentEntfernen");
    }

    @Override
    public Abschluss fuehreAus(Auftrag auftrag) throws IOException, InterruptedException {
        UUID dokument = UUID.fromString(auftrag.angaben().get(DOKUMENT));
        try {
            bewegungen.ungestoert(() -> transaktion.executeWithoutResult(status -> entferne(dokument)));
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        return Abschluss.NICHTS;
    }

    private void entferne(UUID dokument) {
        // Wer denselben Inhalt gerade aufnimmt, wartet und legt danach ein neues Dokument an.
        aufnahme.sperreInhalte(jdbc.sql("select distinct encode(sha256, 'hex') from datei where dokument_id = ?")
                .param(dokument)
                .query(String.class)
                .list()
                .toArray(String[]::new));
        boolean faellig =
                jdbc.sql("""
                        select geloescht_am is not null and not noch_im_papierkorb(geloescht_am, endgueltig)
                          from dokument where id = ? for update
                        """).param(dokument).query(Boolean.class).optional().orElse(false);
        if (!faellig) {
            return;
        }
        try {
            bewegungen.loescheDateien(dokument);
            for (Ablagepfad nachricht : nachrichten(dokument)) {
                bewegungen.loesche(nachricht);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        jdbc.sql("select entferne_dokument(?)")
                .param(dokument)
                .query(Boolean.class)
                .single();
    }

    /**
     * Die E-Mails, aus denen es kam, auch wenn noch andere Dokumente daraus entstanden: In der Nachricht steckt immer
     * auch dieses. Nicht dabei ist eine, die auch in einem Postfach liegt, aus dem dieses Dokument nicht kam. Dazu alle, mit
     * denen jemand es verschickt hat.
     */
    private List<Ablagepfad> nachrichten(UUID dokument) {
        return jdbc.sql("""
                        select distinct e.pfad from email e join email_dokument x on x.email_id = e.id
                         where x.dokument_id = :dokument and e.pfad is not null and not exists (
                           select from email o where o.pfad = e.pfad and not exists (
                             select from email_dokument y where y.email_id = o.id and y.dokument_id = :dokument))
                        union all
                        select s.pfad from sendung s join versandanhang a on a.karte_id = s.karte_id
                         where a.dokument_id = :dokument and s.pfad is not null
                        """).param("dokument", dokument).query(String.class).list().stream()
                .map(Ablagepfad::new)
                .toList();
    }
}
