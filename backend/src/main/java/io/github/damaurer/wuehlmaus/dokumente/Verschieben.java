package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll.Aenderung;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Ortsstand;
import io.github.damaurer.wuehlmaus.dokumente.Vorschlaege.Auswahl;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Ein Mensch wählt einen anderen Ordner, also Besitzer, Kategorie oder Jahr. Das geht jederzeit, auch lange nach
 * der Frist, und jeder darf es, der das Dokument sieht.
 *
 * <p>Können es danach andere sehen als vorher, muss die Person das wissen, bevor es geschieht. Wer das ist,
 * rechnet die Datenbank aus: Die Änderung wird ausprobiert und ohne Bestätigung verworfen.
 */
@Component
public class Verschieben implements Aktionsart<Verschieben.Angaben> {

    /** @param person {@code null}, wenn es allen gemeinsam gehören soll */
    public record Besitz(@Nullable UUID person) {}

    /** Was fehlt, bleibt, wie es ist. In einer anderen Kategorie ergibt sich das Jahr aus dem Dokument. */
    public record Ziel(
            @Nullable Besitz besitz,
            @Nullable UUID kategorie,
            @Nullable Integer jahr) {}

    /** Wo ein Dokument liegt, samt allem, was beim Zurücknehmen wieder so sein soll. */
    record Stand(
            @Nullable UUID ordner,
            boolean gemeinsam,
            List<UUID> besitzer,
            @Nullable UUID kategorie,
            @Nullable Integer jahr,
            @Nullable UUID zuordnung,
            @Nullable String zustand) {}

    /**
     * Wer ein Dokument danach anders sieht als vorher.
     *
     * @param neu Ids aller, die es erst dann sehen können
     * @param ichNichtMehr die Person selbst sieht es dann nicht mehr
     */
    record Sicht(Set<UUID> neu, boolean ichNichtMehr) {

        static final Sicht GLEICH = new Sicht(Set.of(), false);

        /** Ob nichts dabei ist, was in der anderen fehlt. */
        boolean istEnthaltenIn(Sicht andere) {
            return andere.neu().containsAll(neu) && (andere.ichNichtMehr() || !ichNichtMehr);
        }

        Sicht und(Sicht andere) {
            Set<UUID> alle = new TreeSet<>(neu);
            alle.addAll(andere.neu());
            return new Sicht(alle, ichNichtMehr || andere.ichNichtMehr());
        }
    }

    record Angaben(UUID dokument, Stand vorher, Ziel ziel, Sicht sicht) {}

    private static final int JAHR_AB = 1900;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Dokumente dokumente;
    private final Vorschlaege vorschlaege;
    private final Zuordnungen zuordnungen;
    private final Ordnerschema schema;
    private final Archivierung archivierung;
    private final Regeln regeln;
    private final Protokoll protokoll;

    Verschieben(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Dokumente dokumente,
            Vorschlaege vorschlaege,
            Zuordnungen zuordnungen,
            Ordnerschema schema,
            Archivierung archivierung,
            Regeln regeln,
            Protokoll protokoll) {
        this.protokoll = protokoll;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.dokumente = dokumente;
        this.vorschlaege = vorschlaege;
        this.zuordnungen = zuordnungen;
        this.schema = schema;
        this.archivierung = archivierung;
        this.regeln = regeln;
    }

    /**
     * Alle oder keines. Liegt eines schon dort, gilt das als Bestätigung.
     *
     * <p>Die Antwort 409 sagt, wer die Dokumente danach zusätzlich sieht. Mit 412 lehnt sie ab, wenn eines
     * inzwischen anders eingeordnet ist.
     *
     * @param sichtBestaetigt die Person weiß, wer sie danach sieht
     */
    public void verschiebe(UUID ich, List<Auswahl> auswahl, Ziel ziel, boolean sichtBestaetigt) {
        pruefe(ziel);
        record Gemeint(UUID dokument, @Nullable UUID einordnung) {}
        List<Gemeint> gemeint = Vorschlaege.pruefe(auswahl).stream()
                .map(eines -> new Gemeint(dokumente.finde(ich, eines.nummer()).id(), eines.einordnung()))
                .toList();
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            // Erst alle Ordner, dann die Dokumente, sonst können sich zwei Vorgänge gegenseitig blockieren.
            List<Stand> vorher = new ArrayList<>();
            List<Stand> nachher = new ArrayList<>();
            for (Gemeint eines : gemeint) {
                Stand stand = stand(ich, eines.dokument());
                if (!Objects.equals(stand.zuordnung(), eines.einordnung())) {
                    throw Vorschlaege.veraltet();
                }
                vorher.add(stand);
                nachher.add(nach(eines.dokument(), stand, ziel));
            }
            Sicht sicht = Sicht.GLEICH;
            int anders = 0;
            for (int i = 0; i < gemeint.size(); i++) {
                UUID dokument = gemeint.get(i).dokument();
                if (liegtSchonDort(vorher.get(i), nachher.get(i))
                        && vorher.get(i).zuordnung() != null) {
                    vorschlaege.bestaetige(ich, dokument, vorher.get(i).zuordnung());
                    continue;
                }
                Sicht eine = bewege(ich, dokument, vorher.get(i), nachher.get(i));
                anders += eine.equals(Sicht.GLEICH) ? 0 : 1;
                sicht = sicht.und(eine);
            }
            if (anders > 0 && !sichtBestaetigt) {
                throw new Abgelehnt(HttpStatus.CONFLICT, hinweis(sicht, anders));
            }
            return null;
        }));
    }

    /** Wirft {@link Abgelehnt}, wenn es schon dort liegt oder die Angaben nicht reichen. */
    public Plan<?> plane(UUID ich, Dokument dokument, Ziel ziel) {
        pruefe(ziel);
        return Zugriff.alsDienst(() -> transaktion.execute(status -> {
            status.setRollbackOnly();
            Stand vorher = stand(ich, dokument.id());
            Stand nachher = nach(dokument.id(), vorher, ziel);
            if (liegtSchonDort(vorher, nachher)) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("vorschlag.fehler.schonDort"));
            }
            Vorschau.Aenderung aenderung = new Vorschau.Aenderung(
                    Text.von("vorschlag.ordner"),
                    vorher.ordner() == null ? null : pfad(vorher.ordner()),
                    pfad(nachher.ordner()));
            Sicht sicht = bewege(ich, dokument.id(), vorher, nachher);
            return new Plan<>(
                    this,
                    new Angaben(dokument.id(), vorher, ziel, sicht),
                    new Vorschau(
                            Text.von("aktion.verschieben"),
                            List.of(aenderung),
                            sicht.equals(Sicht.GLEICH) ? null : hinweis(sicht, 1)),
                    Set.of(dokument.id()));
        }));
    }

    @Override
    public String name() {
        return "dokument_verschieben";
    }

    @Override
    public Class<Angaben> angaben() {
        return Angaben.class;
    }

    @Override
    public void fuehreAus(UUID ich, Angaben angaben) {
        Stand vorher = stand(ich, angaben.dokument());
        if (!vorher.equals(angaben.vorher())) {
            throw Vorschlaege.veraltet();
        }
        Sicht sicht = bewege(ich, angaben.dokument(), vorher, nach(angaben.dokument(), vorher, angaben.ziel()));
        if (!sicht.istEnthaltenIn(angaben.sicht())) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("vorschlag.fehler.sichtGeaendert"));
        }
    }

    @Override
    public void nimmZurueck(UUID ich, Angaben angaben) {
        UUID dokument = angaben.dokument();
        Stand vorher = angaben.vorher();
        if (vorher.ordner() == null || vorher.zuordnung() == null) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("vorschlag.fehler.vorherOhneOrdner"));
        }
        Stand jetzt = stand(ich, dokument);
        boolean eigene = jdbc.sql(
                        "select exists (select from zuordnung where id = ? and von_hand and person_id = ? and vorige_id = ?)")
                .params(jetzt.zuordnung(), ich, vorher.zuordnung())
                .query(Boolean.class)
                .single();
        if (!eigene) {
            throw Vorschlaege.veraltet();
        }
        stelleHer(ich, dokument, jetzt, vorher, protokoll.zuVorgang(Verlaufsarten.VERSCHOBEN, jetzt.zuordnung()));
    }

    /** Ob ein Dokument seitdem weder umgezogen ist noch den Besitzer gewechselt hat. */
    boolean liegtNochDort(UUID ich, UUID dokument, Stand erwartet) {
        Stand jetzt = stand(ich, dokument);
        return liegtSchonDort(jetzt, erwartet)
                && Objects.equals(jetzt.kategorie(), erwartet.kategorie())
                && Objects.equals(jetzt.jahr(), erwartet.jahr());
    }

    /**
     * Nimmt ein Verschieben aus dem Verlauf zurück. Prüft die Rechte und fragt wie {@link #verschiebe} nach, wenn
     * andere das Dokument danach sehen.
     *
     * @param nimmtZurueck Eintrag im Protokoll
     */
    void stelleHer(UUID ich, UUID dokument, Stand vorher, UUID nimmtZurueck, boolean sichtBestaetigt) {
        Set<UUID> sahen = werSieht(dokument);
        stelleHer(ich, dokument, stand(ich, dokument), vorher, nimmtZurueck);
        Sicht sicht = sicht(ich, sahen, werSieht(dokument));
        if (!sicht.equals(Sicht.GLEICH) && !sichtBestaetigt) {
            throw new Abgelehnt(HttpStatus.CONFLICT, hinweis(sicht, 1));
        }
    }

    private void stelleHer(UUID ich, UUID dokument, Stand jetzt, Stand vorher, @Nullable UUID nimmtZurueck) {
        sperre(ich, dokument, jetzt);
        speichere(ich, dokument, vorher);
        // Eine Kopie, damit der Verlauf stimmt. Sie behält auch die Frist.
        UUID neu = jdbc.sql("""
                        insert into zuordnung (dokument_id, ordner_id, zustand, unsicher, teilweise_gelesen, gruende,
                                               frist_bis, von_hand, person_id, entschieden_am, nimmt_zurueck,
                                               ersatzmodell)
                        select dokument_id, ordner_id, :zustand, unsicher, teilweise_gelesen, gruende,
                               frist_bis, von_hand, person_id, entschieden_am, :zurueckgenommen, ersatzmodell
                          from zuordnung where id = :alt returning id
                        """)
                .param("zustand", vorher.zustand())
                .param("zurueckgenommen", jetzt.zuordnung())
                .param("alt", vorher.zuordnung())
                .query(UUID.class)
                .single();
        jdbc.sql("""
                        insert into zuordnung_alternative (zuordnung_id, nr, person_id, kategorie_id, jahr)
                        select ?, nr, person_id, kategorie_id, jahr from zuordnung_alternative where zuordnung_id = ?
                        """).params(neu, vorher.zuordnung()).update();
        protokolliere(ich, dokument, jetzt, vorher, neu, nimmtZurueck);
        archivierung.veranlasse(dokument);
    }

    private void pruefe(Ziel ziel) {
        if (ziel.besitz() == null && ziel.kategorie() == null && ziel.jahr() == null) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("vorschlag.fehler.nichtsGewaehlt"));
        }
        if (ziel.besitz() != null
                && ziel.besitz().person() != null
                && !jdbc.sql("select exists (select from person where id = ?)")
                        .param(ziel.besitz().person())
                        .query(Boolean.class)
                        .single()) {
            throw new NichtGefunden();
        }
        if (ziel.jahr() != null) {
            pruefeJahr(ziel.jahr());
        }
    }

    static void pruefeJahr(int jahr) {
        int bis = LocalDate.now().getYear() + 1;
        if (jahr < JAHR_AB || jahr > bis) {
            throw new Abgelehnt(
                    HttpStatus.BAD_REQUEST,
                    Text.von("vorschlag.fehler.jahr", "ab", Integer.toString(JAHR_AB), "bis", Integer.toString(bis)));
        }
    }

    /** Wirft {@link NichtGefunden}, wenn die Person das Dokument nicht sehen darf. */
    private Stand stand(UUID ich, UUID dokument) {
        return jdbc.sql("""
                        select d.ordner_id, d.gemeinsam, d.kategorie_id, d.jahr, z.id as zuordnung, z.zustand,
                               array(select b.person_id from dokument_besitzer b
                                      where b.dokument_id = d.id order by b.person_id) as besitzer
                          from dokument d left join zuordnung z on z.dokument_id = d.id and z.zustand <> 'ersetzt'
                         where d.id = :dokument and
                        """ + Dokumente.SICHTBAR)
                .param("dokument", dokument)
                .param("ich", ich)
                .query((satz, nr) -> new Stand(
                        satz.getObject("ordner_id", UUID.class),
                        satz.getBoolean("gemeinsam"),
                        Arrays.asList((UUID[]) satz.getArray("besitzer").getArray()),
                        satz.getObject("kategorie_id", UUID.class),
                        satz.getObject("jahr", Integer.class),
                        satz.getObject("zuordnung", UUID.class),
                        satz.getString("zustand")))
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    /** Hat inzwischen jemand anderes entschieden, gilt dessen Wahl. */
    private void sperre(UUID ich, UUID dokument, Stand erwartet) {
        jdbc.sql("select 1 from dokument where id = ? for no key update")
                .param(dokument)
                .query(Integer.class)
                .optional();
        if (!stand(ich, dokument).equals(erwartet)) {
            throw Vorschlaege.veraltet();
        }
    }

    /** Legt den Ordner an, wenn es ihn noch nicht gibt. */
    private Stand nach(UUID dokument, Stand vorher, Ziel ziel) {
        UUID kategorie = ziel.kategorie() == null ? vorher.kategorie() : ziel.kategorie();
        boolean ohneBesitzer = !vorher.gemeinsam() && vorher.besitzer().isEmpty();
        if (kategorie == null || ziel.besitz() == null && ohneBesitzer) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("vorschlag.fehler.angabeFehlt"));
        }
        List<UUID> besitzer = vorher.besitzer();
        if (ziel.besitz() != null) {
            besitzer = ziel.besitz().person() == null
                    ? List.of()
                    : List.of(ziel.besitz().person());
        }
        Integer jahr = ziel.jahr();
        if (jahr == null) {
            jahr = kategorie.equals(vorher.kategorie()) && vorher.ordner() != null
                    ? vorher.jahr()
                    : schema.jahr(kategorie, datum(dokument), null).orElse(null);
        }
        // Mehrere Besitzer haben keinen eigenen Ordner, siehe Ordnerschema.
        UUID ordner = schema.ordner(besitzer.size() == 1 ? besitzer.getFirst() : null, kategorie, jahr);
        return new Stand(ordner, besitzer.isEmpty(), besitzer, kategorie, jahr, null, null);
    }

    private @Nullable LocalDate datum(UUID dokument) {
        return jdbc.sql("select datum from dokument where id = ? and datum is not null")
                .param(dokument)
                .query(LocalDate.class)
                .optional()
                .orElse(null);
    }

    private static boolean liegtSchonDort(Stand vorher, Stand nachher) {
        return Objects.equals(vorher.ordner(), nachher.ordner())
                && vorher.gemeinsam() == nachher.gemeinsam()
                && vorher.besitzer().equals(nachher.besitzer());
    }

    private Sicht bewege(UUID ich, UUID dokument, Stand vorher, Stand nachher) {
        sperre(ich, dokument, vorher);
        Set<UUID> sahen = werSieht(dokument);
        speichere(ich, dokument, nachher);
        UUID neueZuordnung = jdbc.sql("""
                        insert into zuordnung (dokument_id, ordner_id, zustand, unsicher, teilweise_gelesen, gruende,
                                               von_hand, person_id, entschieden_am, vorige_id)
                        values (?, ?, 'geaendert', false, false, '[]', true, ?, now(), ?) returning id
                        """)
                .params(dokument, nachher.ordner(), ich, vorher.zuordnung())
                .query(UUID.class)
                .single();
        protokolliere(ich, dokument, vorher, nachher, neueZuordnung, null);
        // Ohne Einordnung davor gab es nichts zu berichtigen.
        if (vorher.zuordnung() != null) {
            regeln.lerne(
                    dokument,
                    !Objects.equals(vorher.kategorie(), nachher.kategorie()),
                    vorher.gemeinsam() != nachher.gemeinsam()
                            || !vorher.besitzer().equals(nachher.besitzer()));
        }
        archivierung.veranlasse(dokument);
        return sicht(ich, sahen, werSieht(dokument));
    }

    private static Sicht sicht(UUID ich, Set<UUID> sahen, Set<UUID> sehen) {
        Set<UUID> neu = new TreeSet<>(sehen);
        neu.removeAll(sahen);
        return new Sicht(neu, !sehen.contains(ich));
    }

    private void speichere(UUID ich, UUID dokument, Stand nachher) {
        zuordnungen.speichereOrt(
                ich,
                dokument,
                nachher.ordner(),
                nachher.besitzer(),
                nachher.gemeinsam(),
                nachher.kategorie(),
                nachher.jahr());
        zuordnungen.ersetze(dokument);
    }

    private void protokolliere(
            UUID ich, UUID dokument, Stand vorher, Stand nachher, UUID zuordnung, @Nullable UUID nimmtZurueck) {
        Stand gespeichert = new Stand(
                nachher.ordner(),
                nachher.gemeinsam(),
                nachher.besitzer(),
                nachher.kategorie(),
                nachher.jahr(),
                zuordnung,
                nachher.zustand() == null ? "geaendert" : nachher.zustand());
        protokoll.schreibe(new Aenderung(
                ich,
                Verlaufsarten.VERSCHOBEN,
                dokument,
                zuordnung,
                new Ortsstand(vorher.ordner(), vorher),
                new Ortsstand(gespeichert.ordner(), gespeichert),
                nimmtZurueck));
    }

    /** Ohne gesperrte Konten. */
    private Set<UUID> werSieht(UUID dokument) {
        return new TreeSet<>(jdbc.sql("""
                        select p.id from person p, dokument d
                         where d.id = ? and p.aktiv and (not d.beschraenkt or exists (
                           select from dokument_sichtbar s where s.dokument_id = d.id and s.person_id = p.id))
                        """).param(dokument).query(UUID.class).list());
    }

    /** @param dokumente so viele betrifft es */
    private Text hinweis(Sicht sicht, int dokumente) {
        Text selbst = Text.von("vorschlag.ichNichtMehr", "dokumente", dokumente);
        if (sicht.neu().isEmpty()) {
            return selbst;
        }
        List<String> namen = jdbc.sql("select name from person where id = any (?) order by lower(name)")
                .param(sicht.neu().toArray(UUID[]::new))
                .query(String.class)
                .list();
        Text andere = Text.von(
                "vorschlag.mehrSichtbar",
                "anzahl",
                namen.size(),
                "namen",
                String.join(", ", namen),
                "dokumente",
                dokumente);
        return sicht.ichNichtMehr() ? andere.dann(selbst) : andere;
    }

    private String pfad(UUID ordner) {
        return String.join(
                " / ",
                jdbc.sql("select unnest(ordnerpfad(?))")
                        .param(ordner)
                        .query(String.class)
                        .list());
    }
}
