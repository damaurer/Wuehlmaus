package io.github.damaurer.wuehlmaus.hochladen;

import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Zwischenlager;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.NeuerAuftrag;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.io.IOException;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;

/**
 * Nimmt Dateien aus dem Browser Stück für Stück an. Reißt die Verbindung ab, geht es nach dem letzten ganzen Stück
 * weiter. Ist eine Datei vollständig, macht {@link Hochladungsaufnahme} im Hintergrund ein Dokument daraus.
 *
 * <p>Jede Person erreicht nur, was sie selbst hochlädt. Wechselt selbst zu {@code Zugriff.alsDienst}.
 */
@Component
class Hochladungen {

    private static final Logger LOG = LoggerFactory.getLogger(Hochladungen.class);

    /** Passt mit etwas Luft in {@code client_max_body_size} in frontend/nginx.conf. */
    static final int STUECK = 4 << 20;

    static final int NAME_HOECHSTENS = 1000;

    /** So viele Gründe nennt der Hochladestand einzeln. */
    static final int PROBLEME_HOECHSTENS = 100;

    /**
     * @param id fehlt, wenn es nichts zu übertragen gibt. Warum, steht beim Hochladestand
     * @param empfangen ab hier fehlt noch etwas
     * @param stueck so viele Byte höchstens auf einmal
     */
    public record Hochladebeginn(@Nullable UUID id, long empfangen, int stueck) {}

    /** @param empfangen ab hier geht es weiter, auch wenn das Stück nicht dorthin gehörte und verfallen ist */
    public record Hochladefortschritt(long empfangen) {}

    /** @param name samt Ordnern, bei einem ZIP-Archiv mit dem Weg darin */
    public record Hochladeproblem(String name, Text grund) {}

    /**
     * Was aus allem wurde, das die Person auf einmal ausgewählt hat.
     *
     * @param offen noch nicht ganz übertragen
     * @param inArbeit übertragen, aber noch kein Dokument
     * @param neu so viele Dokumente sind dazugekommen
     * @param schonDa so oft gab es den Inhalt schon
     * @param hilfsdateien ausgelassen, etwa Vorschaudateien des Betriebssystems
     * @param probleme die ersten davon, daraus wurde kein Dokument
     */
    public record Hochladestand(
            long offen,
            long inArbeit,
            long neu,
            long schonDa,
            long hilfsdateien,
            long anzahlProbleme,
            List<Hochladeproblem> probleme) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Zwischenlager lager;
    private final Auftraege auftraege;
    private final long dateiHoechstens;
    private final long freiLassen;

    /** Hierhin schreibt gerade jemand. Es gibt nur ein Backend. */
    private final Set<UUID> beschaeftigt = ConcurrentHashMap.newKeySet();

    Hochladungen(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Zwischenlager lager,
            Auftraege auftraege,
            @Value("${wuehlmaus.hochladen.datei-hoechstens}") DataSize dateiHoechstens,
            @Value("${wuehlmaus.hochladen.frei-lassen}") DataSize freiLassen) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.lager = lager;
        this.auftraege = auftraege;
        this.dateiHoechstens = dateiHoechstens.toBytes();
        this.freiLassen = freiLassen.toBytes();
    }

    /**
     * Hat die Person dieselbe Datei schon einmal angefangen, geht es dort weiter.
     *
     * @param kennung daran erkennt der Browser dieselbe Datei wieder
     */
    Hochladebeginn beginne(UUID ich, UUID stapel, String name, String kennung, long groesse) {
        String sauber = Pfadname.zumAnzeigen(name);
        if (sauber.isBlank()
                || name.length() > NAME_HOECHSTENS
                || kennung.length() > 2 * NAME_HOECHSTENS
                || groesse < 0) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("hochladen.fehler.ungueltig"));
        }
        return Zugriff.alsDienst(() -> {
            if (!eingeschaltet()) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("hochladen.fehler.abgeschaltet"));
            }
            Ergebnis gleich = Pfadname.istHilfsdatei(sauber)
                    ? Ergebnis.HILFSDATEI
                    : groesse == 0 ? Ergebnis.LEER : groesse > dateiHoechstens ? Ergebnis.ZU_GROSS : null;
            if (gleich != null) {
                vermerkeOhneInhalt(ich, stapel, sauber, groesse, gleich);
                return new Hochladebeginn(null, 0, STUECK);
            }
            pruefePlatz(groesse);
            return jdbc.sql("""
                            insert into hochladung (person_id, stapel, name, kennung, groesse)
                            values (:ich, :stapel, :name, :kennung, :groesse)
                            on conflict (person_id, md5(kennung)) where zustand = 'offen' do update
                              set stapel = excluded.stapel, name = excluded.name, geaendert_am = now()
                            returning id, empfangen
                            """)
                    .param("ich", ich)
                    .param("stapel", stapel)
                    .param("name", sauber)
                    .param("kennung", groesse + ":" + kennung)
                    .param("groesse", groesse)
                    .query((satz, zeile) ->
                            new Hochladebeginn(satz.getObject("id", UUID.class), satz.getLong("empfangen"), STUECK))
                    .single();
        });
    }

    private void vermerkeOhneInhalt(UUID ich, UUID stapel, String name, long groesse, Ergebnis ergebnis) {
        jdbc.sql("""
                        with neu as (
                          insert into hochladung (person_id, stapel, name, kennung, groesse, zustand)
                          values (:ich, :stapel, :name, '', :groesse, 'fertig') returning id)
                        insert into hochladung_datei (hochladung_id, nr, name, ergebnis)
                        select id, 0, :name, :ergebnis from neu
                        """)
                .param("ich", ich)
                .param("stapel", stapel)
                .param("name", name)
                .param("groesse", groesse)
                .param("ergebnis", ergebnis.gespeichert())
                .update();
    }

    /** @param ab an welche Stelle der Datei das Stück gehört */
    Hochladefortschritt nimmStueck(UUID ich, UUID id, long ab, byte[] stueck) {
        if (!beschaeftigt.add(id)) {
            // Der Browser hat aufgegeben und beginnt neu, die alte Verbindung weiß davon noch nichts.
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("hochladen.fehler.laeuftNoch"));
        }
        try {
            return Zugriff.alsDienst(() -> nimm(ich, id, ab, stueck));
        } catch (AblageNichtErreichbar e) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Text.von("hochladen.fehler.ablage"));
        } catch (IOException e) {
            LOG.error("Eine hochgeladene Datei lässt sich nicht speichern", e);
            throw new Abgelehnt(HttpStatus.INSUFFICIENT_STORAGE, Text.von("hochladen.fehler.nichtGespeichert"));
        } finally {
            beschaeftigt.remove(id);
        }
    }

    private Hochladefortschritt nimm(UUID ich, UUID id, long ab, byte[] stueck) throws IOException {
        record Datei(long groesse, long empfangen, boolean offen) {}
        Datei datei =
                jdbc.sql("""
                        select groesse, empfangen, zustand = 'offen' as offen from hochladung where id = ? and person_id = ?
                        """).params(id, ich).query(Datei.class).optional().orElseThrow(NichtGefunden::new);
        if (!datei.offen()) {
            return new Hochladefortschritt(datei.groesse());
        }
        // Nach dem Zurückspielen einer Sicherung fehlt, was im Zwischenlager lag.
        long empfangen = Math.min(datei.empfangen(), lager.groesse(id.toString()));
        if (ab == empfangen) {
            if (stueck.length == 0 || stueck.length > STUECK || stueck.length > datei.groesse() - ab) {
                throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("hochladen.fehler.ungueltig"));
            }
            pruefePlatz(stueck.length);
            lager.schreibe(id.toString(), ab, stueck);
            empfangen += stueck.length;
        }
        boolean vollstaendig = empfangen == datei.groesse();
        long stand = empfangen;
        boolean gibtEsNoch = Boolean.TRUE.equals(transaktion.execute(status -> {
            int geaendert = jdbc.sql("""
                            update hochladung set empfangen = ?, zustand = ?, geaendert_am = now()
                             where id = ? and zustand = 'offen'
                            """)
                    .params(stand, vollstaendig ? "vollstaendig" : "offen", id)
                    .update();
            if (geaendert > 0 && vollstaendig) {
                auftraege.stelleEin(NeuerAuftrag.fuer(Hochladungsaufnahme.NAME)
                        .mitAngaben(Map.of(Hochladungsaufnahme.HOCHLADUNG, id.toString()))
                        .nurEinmal(Hochladungsaufnahme.NAME + ":" + id));
            }
            return geaendert > 0;
        }));
        if (!gibtEsNoch) {
            lager.entferne(id.toString()); // Inzwischen abgebrochen
            throw new NichtGefunden();
        }
        return new Hochladefortschritt(empfangen);
    }

    /** Verwirft, was noch nicht ganz übertragen ist. Alles andere bleibt. */
    void brichAb(UUID ich, UUID stapel) {
        Zugriff.alsDienst(() -> {
            List<UUID> verworfen =
                    jdbc.sql("""
                            delete from hochladung where person_id = ? and stapel = ? and zustand = 'offen' returning id
                            """).params(ich, stapel).query(UUID.class).list();
            for (UUID id : verworfen) {
                if (beschaeftigt.contains(id)) {
                    continue; // Das räumt auf, wer gerade schreibt.
                }
                try {
                    lager.entferne(id.toString());
                } catch (IOException e) {
                    LOG.warn("Eine abgebrochene Datei bleibt bis zum nächsten Aufräumen im Zwischenlager", e);
                }
            }
            return null;
        });
    }

    Hochladestand stand(UUID ich, UUID stapel) {
        record Zahlen(long offen, long inArbeit) {}
        return Zugriff.alsDienst(() -> {
            Zahlen zahlen =
                    jdbc.sql("""
                            select count(*) filter (where zustand = 'offen') as offen,
                                   count(*) filter (where zustand = 'vollstaendig') as in_arbeit
                              from hochladung where person_id = ? and stapel = ?
                            """).params(ich, stapel).query(Zahlen.class).single();
            // Dass es ein Dokument schon gab, das die Person nicht sehen darf, erfährt sie auch hier nicht.
            Map<Ergebnis, Long> anzahl = new EnumMap<>(Ergebnis.class);
            jdbc.sql("""
                            select case when f.ergebnis = 'schon_da' and exists (
                                          select from dokument d where d.id = f.dokument_id and d.beschraenkt
                                             and not exists (select from dokument_sichtbar s
                                                              where s.dokument_id = d.id and s.person_id = :ich))
                                        then 'neu' else f.ergebnis end as ergebnis, count(*) as anzahl
                              from hochladung h join hochladung_datei f on f.hochladung_id = h.id
                             where h.person_id = :ich and h.stapel = :stapel group by 1
                            """).param("ich", ich).param("stapel", stapel).query(satz -> {
                anzahl.put(Ergebnis.aus(satz.getString("ergebnis")), satz.getLong("anzahl"));
            });
            List<Hochladeproblem> probleme = jdbc.sql("""
                            select f.name, f.ergebnis from hochladung h join hochladung_datei f on f.hochladung_id = h.id
                             where h.person_id = ? and h.stapel = ?
                               and f.ergebnis not in ('neu', 'schon_da', 'hilfsdatei')
                             order by h.id, f.nr limit ?
                            """)
                    .params(ich, stapel, PROBLEME_HOECHSTENS)
                    .query((satz, zeile) -> new Hochladeproblem(
                            satz.getString("name"),
                            Ergebnis.aus(satz.getString("ergebnis")).grund()))
                    .list();
            long neu = anzahl.getOrDefault(Ergebnis.NEU, 0L);
            long schonDa = anzahl.getOrDefault(Ergebnis.SCHON_DA, 0L);
            long hilfsdateien = anzahl.getOrDefault(Ergebnis.HILFSDATEI, 0L);
            long alle = anzahl.values().stream().mapToLong(Long::longValue).sum();
            return new Hochladestand(
                    zahlen.offen(),
                    zahlen.inArbeit(),
                    neu,
                    schonDa,
                    hilfsdateien,
                    alle - neu - schonDa - hilfsdateien,
                    probleme);
        });
    }

    private boolean eingeschaltet() {
        return jdbc.sql("select coalesce((select aktiv from quelle where art = 'hochgeladen'), true)")
                .query(Boolean.class)
                .single();
    }

    /** Eine Datei liegt kurz doppelt da, im Zwischenlager und schon in der Ablage. */
    private void pruefePlatz(long groesse) {
        try {
            if (lager.frei() - 2 * groesse < freiLassen) {
                throw new Abgelehnt(HttpStatus.INSUFFICIENT_STORAGE, Text.von("hochladen.fehler.keinPlatz"));
            }
        } catch (IOException e) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Text.von("hochladen.fehler.ablage"));
        }
    }
}
