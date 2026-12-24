package io.github.damaurer.wuehlmaus.fakten;

import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.toUnmodifiableSet;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau.Aenderung;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Kennung;
import io.github.damaurer.wuehlmaus.fakten.Faktenverlauf.Inhaberstand;
import io.github.damaurer.wuehlmaus.personen.Konten;
import io.github.damaurer.wuehlmaus.personen.Konten.Mitglied;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Stellt richtig, wem eine Nummer gehört. Ob sie richtig abgelesen ist, bleibt davon unberührt, das ist Sache der
 * {@link Angabenpruefung}. Wer das Dokument sieht, ändert sich dadurch nie.
 */
@Component
public class Umhaengen implements Aktionsart<Umhaengen.Angaben> {

    /** Steht kleingeschrieben in der Datenbank, außer {@link #AUTOMATISCH}. */
    public enum Wem {
        PERSONEN,
        /** Wem das Dokument gehört, auch wenn sich das später ändert */
        BESITZER,
        /** Dem Absender oder sonst jemandem ohne Konto */
        NIEMAND,
        /** Wieder so, wie es die Wühlmaus erkannt hat */
        AUTOMATISCH
    }

    /** @param personen nur bei {@link Wem#PERSONEN}, sonst leer */
    public record Inhaber(Wem wem, List<UUID> personen) {

        /** In fester Reihenfolge, damit sich zwei vergleichen lassen. */
        public Inhaber {
            personen = personen.stream().distinct().sorted().toList();
        }

        public Inhaber(Wem wem) {
            this(wem, List.of());
        }
    }

    record Bisher(Kennung kennung, Inhaber inhaber) {}

    /** @param bisher alle Stellen, an denen sich etwas ändert, und was dort vorher galt */
    record Angaben(List<Bisher> bisher, Inhaber neu) {}

    /** Alle Lesarten derselben Nummer in einem Dokument. Dieselbe Regel steht in der Sicht {@code fakt_geltung}. */
    private static final String DIESELBE = """
             dokument_id = :dokument and art = :art and gelesen in (
               select :gelesen
               union all
               select unnest(array[u.gelesen, u.vergleichswert]) from faktpruefung u
                where u.dokument_id = :dokument and u.art = :art and :gelesen in (u.gelesen, u.vergleichswert))
            """;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Dokumente dokumente;
    private final Faktenauskunft auskunft;
    private final Konten konten;
    private final Protokoll protokoll;

    Umhaengen(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Dokumente dokumente,
            Faktenauskunft auskunft,
            Konten konten,
            Protokoll protokoll) {
        this.protokoll = protokoll;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.dokumente = dokumente;
        this.auskunft = auskunft;
        this.konten = konten;
    }

    /**
     * Gilt sofort und auch noch, wenn das Dokument neu gelesen wird.
     *
     * @param auchGleiche ebenso in allen anderen Dokumenten, in denen die Nummer bei denselben Personen steht
     */
    void haengeUm(UUID ich, long nummer, UUID fakt, Inhaber neu, boolean auchGleiche) {
        Fund fund = auskunft.finde(ich, nummer, fakt);
        pruefe(fund, neu);
        List<Kennung> kennungen = kennungen(ich, fund, auchGleiche);
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            sperre(kennungen);
            kennungen.forEach(kennung -> setze(ich, kennung, neu, null));
            return null;
        }));
    }

    /** Dieselbe Nummer in anderen Dokumenten, die die Person sieht, soweit sie dort bei denselben Personen steht. */
    List<Fund> gleiche(UUID ich, long nummer, UUID fakt) {
        return auskunft.gleiche(ich, auskunft.finde(ich, nummer, fakt));
    }

    /**
     * Wirft {@link Abgelehnt}, wenn das nicht geht oder sich nichts ändern würde.
     *
     * @param auchGleiche wie bei {@link #haengeUm}
     * @param beispiel so lautet der Auftrag für alle Dokumente. Das steht auf der Karte, wenn es weitere gibt
     */
    public Plan<?> plane(UUID ich, Fund fund, Inhaber neu, boolean auchGleiche, String beispiel) {
        pruefe(fund, neu);
        List<Fund> weitere = auskunft.gleiche(ich, fund);
        boolean aendertNichts = switch (neu.wem()) {
            case PERSONEN ->
                !fund.angabe().gemeinsam()
                        && fund.personen().size() == neu.personen().size()
                        && neu.personen().containsAll(fund.personen());
            case NIEMAND -> Boolean.TRUE.equals(fund.angabe().fremd());
            case BESITZER, AUTOMATISCH -> false;
        };
        if (aendertNichts && !(auchGleiche && !weitere.isEmpty())) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("fakt.fehler.gehoertSchon"));
        }
        List<Kennung> kennungen = kennungen(ich, fund, auchGleiche);
        Text was = Text.von(
                "aktion.nummer",
                "was",
                fund.angabe().was(),
                "wert",
                fund.angabe().wert());
        long anzahl = weitere.stream().map(f -> f.dokument().id()).distinct().count();
        return new Plan<>(
                this,
                new Angaben(
                        kennungen.stream()
                                .map(kennung -> new Bisher(kennung, inhaber(kennung)))
                                .toList(),
                        neu),
                new Vorschau(
                        Text.von("aktion.umhaengen"),
                        List.of(new Aenderung(was, bisher(fund), nachher(neu))),
                        auchGleiche || anzahl == 0
                                ? null
                                : Text.von("aktion.gleicheNummer", "anzahl", anzahl, "beispiel", beispiel)),
                kennungen.stream().map(Kennung::dokument).collect(toUnmodifiableSet()));
    }

    @Override
    public String name() {
        return "nummer_umhaengen";
    }

    @Override
    public Class<Angaben> angaben() {
        return Angaben.class;
    }

    @Override
    public void fuehreAus(UUID ich, Angaben angaben) {
        pruefe(angaben.neu());
        wechsle(ich, angaben, true);
    }

    @Override
    public void nimmZurueck(UUID ich, Angaben angaben) {
        wechsle(ich, angaben, false);
    }

    private void wechsle(UUID ich, Angaben angaben, boolean hin) {
        List<Kennung> kennungen = angaben.bisher().stream().map(Bisher::kennung).toList();
        Set<UUID> betroffen = kennungen.stream().map(Kennung::dokument).collect(toUnmodifiableSet());
        if (dokumente.finde(ich, betroffen).size() < betroffen.size()) {
            throw new NichtGefunden();
        }
        sperre(kennungen);
        for (Bisher stelle : angaben.bisher()) {
            if (!inhaber(stelle.kennung()).equals(hin ? stelle.inhaber() : angaben.neu())) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("fakt.fehler.inzwischenZugeordnet"));
            }
        }
        for (Bisher stelle : angaben.bisher()) {
            Kennung kennung = stelle.kennung();
            if (hin) {
                setze(ich, kennung, angaben.neu(), null);
            } else {
                UUID eintrag = protokoll.finde(
                        kennung.dokument(),
                        Faktenverlauf.ZUGEORDNET,
                        new Inhaberstand(kennung, stelle.inhaber()),
                        new Inhaberstand(kennung, angaben.neu()));
                setze(ich, kennung, stelle.inhaber(), eintrag);
            }
        }
    }

    boolean giltNoch(UUID dokument, Inhaberstand stand) {
        return inhaber(kennung(dokument, stand)).equals(stand.inhaber());
    }

    /**
     * Für den Verlauf. Läuft in einer Transaktion mit {@code Zugriff.alsDienst}. Ob die Person das darf, prüft der
     * Aufrufer.
     *
     * @param nimmtZurueck Eintrag im Protokoll
     */
    void stelleHer(UUID ich, UUID dokument, Inhaberstand stand, UUID nimmtZurueck) {
        setze(ich, kennung(dokument, stand), stand.inhaber(), nimmtZurueck);
    }

    private static Kennung kennung(UUID dokument, Inhaberstand stand) {
        return new Kennung(dokument, Faktart.aus(stand.art()), stand.gelesen());
    }

    /** Je Dokument nur eine, denn dort gilt die Entscheidung für alle Lesarten der Nummer. */
    private List<Kennung> kennungen(UUID ich, Fund fund, boolean auchGleiche) {
        List<Kennung> ergebnis = new ArrayList<>(List.of(fund.kennung()));
        if (auchGleiche) {
            Set<UUID> schon = new HashSet<>();
            auskunft.gleiche(ich, fund).stream()
                    .map(Fund::kennung)
                    .filter(kennung -> schon.add(kennung.dokument()))
                    .forEach(ergebnis::add);
        }
        return ergebnis;
    }

    private void setze(UUID ich, Kennung kennung, Inhaber neu, @Nullable UUID nimmtZurueck) {
        Inhaber vorher = inhaber(kennung);
        String art = kennung.art().gespeichert();
        jdbc.sql("delete from faktinhaber where" + DIESELBE)
                .param("dokument", kennung.dokument())
                .param("art", art)
                .param("gelesen", kennung.gelesen())
                .update();
        if (neu.wem() != Wem.AUTOMATISCH) {
            jdbc.sql(
                            "insert into faktinhaber (dokument_id, art, gelesen, wem, personen, von) values (?, ?, ?, ?, ?, ?)")
                    .params(
                            kennung.dokument(),
                            art,
                            kennung.gelesen(),
                            klein(neu.wem()),
                            neu.personen().toArray(UUID[]::new),
                            ich)
                    .update();
        }
        protokoll.schreibe(new Protokoll.Aenderung(
                ich,
                Faktenverlauf.ZUGEORDNET,
                kennung.dokument(),
                null,
                new Inhaberstand(kennung, vorher),
                new Inhaberstand(kennung, neu),
                nimmtZurueck));
    }

    /** Immer in derselben Reihenfolge, damit sich zwei Vorgänge nicht gegenseitig blockieren. */
    private void sperre(Collection<Kennung> kennungen) {
        jdbc.sql("select from dokument where id = any (?) order by id for no key update")
                .param(kennungen.stream().map(Kennung::dokument).toArray(UUID[]::new))
                .query((satz, zeile) -> true)
                .list();
    }

    private Inhaber inhaber(Kennung kennung) {
        return jdbc.sql("select wem, personen from faktinhaber where" + DIESELBE
                        + " order by gelesen = :gelesen desc, am desc limit 1")
                .param("dokument", kennung.dokument())
                .param("art", kennung.art().gespeichert())
                .param("gelesen", kennung.gelesen())
                .query((satz, zeile) ->
                        new Inhaber(Wem.valueOf(satz.getString("wem").toUpperCase(Locale.ROOT)), List.of((UUID[])
                                satz.getArray("personen").getArray())))
                .optional()
                .orElseGet(() -> new Inhaber(Wem.AUTOMATISCH));
    }

    private void pruefe(Fund fund, Inhaber neu) {
        if (!fund.kennung().art().istNummer()) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("fakt.fehler.keineNummer"));
        }
        pruefe(neu);
    }

    private void pruefe(Inhaber neu) {
        List<UUID> bekannt = konten.mitglieder().stream().map(Mitglied::id).toList();
        if ((neu.wem() == Wem.PERSONEN) == neu.personen().isEmpty() || !bekannt.containsAll(neu.personen())) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("fakt.fehler.wem"));
        }
    }

    private static Text bisher(Fund fund) {
        if (fund.angabe().gemeinsam()) {
            return Text.von("dokument.alleGemeinsam");
        }
        if (!fund.personen().isEmpty()) {
            return wortlaut(String.join(", ", fund.angabe().personen()));
        }
        return Boolean.TRUE.equals(fund.angabe().fremd())
                ? Text.von("fakt.wem.niemand")
                : Text.von("fakt.wem.ungeklaert");
    }

    /** Wem eine Nummer damit gehört, in Worten. */
    Text nachher(Inhaber neu) {
        return switch (neu.wem()) {
            case PERSONEN ->
                wortlaut(konten.mitglieder().stream()
                        .filter(person -> neu.personen().contains(person.id()))
                        .map(Mitglied::name)
                        .collect(joining(", ")));
            case BESITZER -> Text.von("fakt.wem.besitzer");
            case NIEMAND -> Text.von("fakt.wem.niemand");
            case AUTOMATISCH -> Text.von("fakt.wem.automatisch");
        };
    }

    private static Text wortlaut(String text) {
        return Text.von("allgemein.wortlaut", "text", text);
    }

    private static String klein(Wem wem) {
        return wem.name().toLowerCase(Locale.ROOT);
    }
}
