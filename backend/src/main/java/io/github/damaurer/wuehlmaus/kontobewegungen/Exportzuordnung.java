package io.github.damaurer.wuehlmaus.kontobewegungen;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart;
import io.github.damaurer.wuehlmaus.kontobewegungen.Exportzuordnung.Exportart;
import io.github.damaurer.wuehlmaus.kontobewegungen.Tabellenleser.Gelesen;
import io.github.damaurer.wuehlmaus.texte.Kontoexport;
import io.github.damaurer.wuehlmaus.texte.Kontoexport.Art;
import io.github.damaurer.wuehlmaus.texte.Kontoexporte;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Was jemand über einen Export sagt: welche Spalte was bedeutet, und ob es überhaupt einer ist. */
@Component
class Exportzuordnung implements Verlaufsart<Exportart> {

    static final String GEAENDERT = "kontoexport_geaendert";

    private static final int BEISPIELE = 5;

    record Exportart(boolean kontoexport) {}

    /** Ob ein Dokument Kontobewegungen enthält. */
    enum Exportlage {
        KEINER,
        /** Sieht so aus, aber jemand hat gesagt, dass es keiner ist */
        VERWORFEN,
        ZUORDNUNG_FEHLT,
        GELESEN
    }

    /**
     * @param stand fehlt, solange nichts gelesen ist
     * @param spalten Überschriften, nur bei CSV, sonst leer
     * @param beispiele die ersten Zeilen darunter
     * @param wahl die gespeicherte Zuordnung oder ein Vorschlag, nur bei CSV
     */
    record Exportansicht(
            Exportlage lage,
            @Nullable Exportstand stand,
            List<String> spalten,
            List<List<String>> beispiele,
            @Nullable Spaltenwahl wahl) {}

    /**
     * @param umsaetze die ersten, so wie die App sie verstünde
     * @param uebersprungen Zeilen ohne lesbaren Tag oder Betrag oder nur vorgemerkt
     */
    record Exportvorschau(long anzahl, long uebersprungen, List<Umsatz> umsaetze) {}

    private final Dokumente dokumente;
    private final Kontoexporte exporte;
    private final Spaltenwahlen wahlen;
    private final Buchungen buchungen;
    private final Buchungsimport einlesen;
    private final Kontobewegungen kontobewegungen;
    private final Auftraege auftraege;
    private final Protokoll protokoll;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;

    Exportzuordnung(
            Dokumente dokumente,
            Kontoexporte exporte,
            Spaltenwahlen wahlen,
            Buchungen buchungen,
            Buchungsimport einlesen,
            Kontobewegungen kontobewegungen,
            Auftraege auftraege,
            Protokoll protokoll,
            JdbcClient jdbc,
            TransactionTemplate transaktion) {
        this.dokumente = dokumente;
        this.exporte = exporte;
        this.wahlen = wahlen;
        this.buchungen = buchungen;
        this.einlesen = einlesen;
        this.kontobewegungen = kontobewegungen;
        this.auftraege = auftraege;
        this.protokoll = protokoll;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
    }

    Exportansicht zu(UUID ich, long nummer) {
        UUID dokument = dokumente.finde(ich, nummer).id();
        Boolean verworfen = verworfen(dokument).orElse(null);
        if (verworfen == null || verworfen) {
            return new Exportansicht(
                    verworfen == null ? Exportlage.KEINER : Exportlage.VERWORFEN, null, List.of(), List.of(), null);
        }
        Kontoexport export = exporte.zu(dokument).orElseThrow(NichtGefunden::new);
        Optional<Exportstand> stand = kontobewegungen.exportstand(ich, dokument);
        if (export.art() == Art.CAMT) {
            return new Exportansicht(Exportlage.GELESEN, stand.orElse(null), List.of(), List.of(), null);
        }
        Optional<Spaltenwahl> gespeichert = wahlen.zu(export.kopf());
        List<String> spalten = export.zeilen().getFirst();
        return new Exportansicht(
                gespeichert.isPresent() ? Exportlage.GELESEN : Exportlage.ZUORDNUNG_FEHLT,
                stand.orElse(null),
                spalten,
                export.zeilen().stream().skip(1).limit(BEISPIELE).toList(),
                gespeichert.orElseGet(() -> Spaltenwahl.vermute(spalten)));
    }

    Exportvorschau vorschau(UUID ich, long nummer, Spaltenwahl wahl) {
        Kontoexport export = tabelle(ich, nummer, wahl);
        Gelesen gelesen = Tabellenleser.lies(export, wahl);
        return new Exportvorschau(
                gelesen.umsaetze().size(),
                gelesen.uebersprungen(),
                gelesen.umsaetze().stream().limit(BEISPIELE).toList());
    }

    /**
     * Gilt für alle Exporte dieser Bank, auch für die, die schon da sind. Der angesehene ist gleich danach gelesen, die
     * übrigen folgen im Hintergrund.
     */
    void ordneZu(UUID ich, long nummer, Spaltenwahl wahl) {
        Kontoexport export = tabelle(ich, nummer, wahl);
        UUID dokument = dokumente.finde(ich, nummer).id();
        List<Umsatz> umsaetze = Tabellenleser.lies(export, wahl).umsaetze();
        if (umsaetze.isEmpty()) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("konten.fehler.nichtsLesbar"));
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            wahlen.speichere(ich, export.kopf(), wahl);
            buchungen.ersetze(dokument, export.kopf(), umsaetze);
            auftraege.stelleEin(Rechnungsabgleich.zu(dokument));
            wahlen.dokumente(export.kopf()).stream()
                    .filter(anderes -> !anderes.equals(dokument))
                    .forEach(einlesen::stelleEin);
            return null;
        }));
    }

    void setze(UUID ich, long nummer, boolean kontoexport) {
        UUID dokument = dokumente.finde(ich, nummer).id();
        if (verworfen(dokument).orElseThrow(NichtGefunden::new) == kontoexport) {
            Zugriff.alsDienst(() -> transaktion.execute(status -> {
                wechsle(ich, dokument, kontoexport, null);
                return null;
            }));
        }
    }

    private void wechsle(UUID ich, UUID dokument, boolean kontoexport, @Nullable UUID nimmtZurueck) {
        exporte.verwirf(dokument, !kontoexport);
        protokoll.schreibe(new Protokoll.Aenderung(
                ich, GEAENDERT, dokument, null, new Exportart(!kontoexport), new Exportart(kontoexport), nimmtZurueck));
    }

    private Kontoexport tabelle(UUID ich, long nummer, Spaltenwahl wahl) {
        Kontoexport export = exporte.zu(dokumente.finde(ich, nummer).id())
                .filter(einer -> einer.art() == Art.CSV)
                .orElseThrow(NichtGefunden::new);
        if (!wahl.passtZu(export.zeilen().getFirst().size())) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("konten.fehler.spalte"));
        }
        return export;
    }

    private Optional<Boolean> verworfen(UUID dokument) {
        return jdbc.sql("select verworfen from kontoexport where dokument_id = ?")
                .param(dokument)
                .query(Boolean.class)
                .optional();
    }

    @Override
    public String art() {
        return GEAENDERT;
    }

    @Override
    public Class<Exportart> stand() {
        return Exportart.class;
    }

    @Override
    public Text text(Eintrag<Exportart> eintrag) {
        return eintrag.nachher().kontoexport() ? Text.von("verlauf.kontoexport") : Text.von("verlauf.keinKontoexport");
    }

    @Override
    public String gegenstand(Eintrag<Exportart> eintrag) {
        return "kontoexport";
    }

    @Override
    public boolean ruecknehmbar() {
        return true;
    }

    @Override
    public @Nullable Hindernis hindernis(UUID ich, Eintrag<Exportart> eintrag) {
        return verworfen(eintrag.dokument())
                        .filter(verworfen -> verworfen != eintrag.nachher().kontoexport())
                        .isPresent()
                ? null
                : Hindernis.inzwischenAnders();
    }

    @Override
    public void nimmZurueck(UUID ich, Eintrag<Exportart> eintrag, boolean sichtBestaetigt) {
        wechsle(ich, eintrag.dokument(), !eintrag.nachher().kontoexport(), eintrag.id());
    }
}
