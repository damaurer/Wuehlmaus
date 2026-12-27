package io.github.damaurer.wuehlmaus.dokumente;

import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll.Aenderung;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Legt fest, wer ein Dokument oder einen Ordner sehen darf. Das darf jeder, der selbst Zugriff hat.
 *
 * <p>Niemand kann sich dabei aussperren, und niemand kann anderen ihre eigenen Dokumente wegnehmen. Wer danach was
 * sieht, rechnet die Datenbank aus: Auch die Vorschau probiert die Änderung aus und verwirft sie.
 */
@Component
public class Beschraenkungen implements Aktionsart<Beschraenkungen.Angaben> {

    /**
     * Was an einem Dokument oder Ordner eingestellt ist. Ordner darüber können es weiter einschränken.
     *
     * @param beschraenkt sonst gilt nur, was für die Ordner darüber eingestellt ist
     * @param personen Ids, leer ohne Beschränkung
     * @param gruppen Ids, leer ohne Beschränkung
     */
    public record Sichtregel(boolean beschraenkt, List<UUID> personen, List<UUID> gruppen) {

        public static final Sichtregel OFFEN = new Sichtregel(false, List.of(), List.of());

        /** Immer gleich sortiert, damit sich zwei Regeln vergleichen lassen. */
        public Sichtregel {
            personen = beschraenkt ? sortiert(personen) : List.of();
            gruppen = beschraenkt ? sortiert(gruppen) : List.of();
        }

        private static List<UUID> sortiert(@Nullable List<UUID> ids) {
            return ids == null ? List.of() : List.copyOf(new TreeSet<>(ids));
        }
    }

    /** Eines von beiden. */
    public record Sichtziel(
            @Nullable UUID dokument, @Nullable UUID ordner) {

        public static Sichtziel dokument(UUID id) {
            return new Sichtziel(id, null);
        }

        public static Sichtziel ordner(UUID id) {
            return new Sichtziel(null, id);
        }

        private String tabelle() {
            return dokument == null ? "ordner" : "dokument";
        }

        private UUID id() {
            return dokument == null ? ordner : dokument;
        }
    }

    /** @param pfad Namen, der oberste zuerst */
    public record Ordnerebene(UUID ordner, List<String> pfad, Sichtregel regel) {}

    /**
     * Wer ein Dokument sieht und wo das eingestellt ist.
     *
     * @param alle niemand ist ausgeschlossen
     * @param sehen Namen, leer bei {@code alle}
     * @param imEingang dort sieht es nur, wer es eingeliefert hat, egal was eingestellt ist
     * @param regel am Dokument selbst
     * @param ordner in denen es liegt, der nächste zuerst
     * @param ausserhalb wie jemand trotz Beschränkung an die Datei kommt, ohne die App
     */
    public record Sichtbarkeit(
            boolean alle,
            List<String> sehen,
            boolean imEingang,
            Sichtregel regel,
            List<Ordnerebene> ordner,
            @Nullable Text ausserhalb) {}

    /**
     * @param besitzer wessen Ordner es ist oder darüber liegt, fehlt bei gemeinsamen
     * @param dokumente so viele sieht die Person darin, auch in Ordnern darunter
     * @param alle niemand ist ausgeschlossen
     * @param sehen Namen, leer bei {@code alle}
     */
    public record Ordnerzeile(
            UUID id,
            List<String> pfad,
            @Nullable UUID besitzer,
            long dokumente,
            boolean alle,
            List<String> sehen,
            Sichtregel regel) {}

    /**
     * Was eine Änderung bewirken würde.
     *
     * @param alle danach ist niemand ausgeschlossen
     * @param sehen Namen aller, die es danach sehen, leer bei {@code alle}
     * @param neu Namen aller, die es erst dann sehen
     * @param nichtMehr Namen aller, die es dann nicht mehr sehen
     * @param dokumente so viele betrifft es, soweit die Person sie sieht
     * @param hinweis worauf sie achten soll
     */
    public record Sichtvorschau(
            boolean alle,
            List<String> sehen,
            List<String> neu,
            List<String> nichtMehr,
            long dokumente,
            @Nullable Text hinweis) {}

    record Einzeln(Sichtziel ziel, Sichtregel vorher) {}

    /** @param neu Ids aller, die danach etwas zusätzlich sehen */
    record Angaben(List<Einzeln> ziele, Sichtregel nachher, Set<UUID> neu) {}

    /** Wer es sieht, ohne gesperrte Konten. */
    private record Kreis(boolean alle, Set<UUID> personen) {}

    private record Wirkung(Kreis vorher, Kreis nachher) {

        Set<UUID> neu() {
            return ohne(nachher, vorher);
        }

        Set<UUID> nichtMehr() {
            return ohne(vorher, nachher);
        }

        private static Set<UUID> ohne(Kreis kreis, Kreis andere) {
            Set<UUID> rest = new TreeSet<>(kreis.personen());
            rest.removeAll(andere.personen());
            return rest;
        }
    }

    private record Besitz(UUID dokument, UUID person) {}

    static final String ORDNER_GEAENDERT = "ordner_beschraenkung_geaendert";

    /** Alle Dokumente, die ein {@link Sichtziel} betrifft, für {@code dokument d}. */
    private static final String BETROFFEN = """
            (d.id = cast(:dokument as uuid) or d.ordner_id in (
              with recursive baum as (
                select cast(:ordner as uuid) as id
                union all
                select o.id from baum b join ordner o on o.eltern_id = b.id)
              select id from baum))
            """;

    /**
     * Nur Ordner mit sichtbaren Dokumenten, denn jeder andere verriete, dass es dort etwas gibt. Dazu selbst
     * beschränkte, die gerade leer sind, für alle, die hineinsehen dürfen.
     */
    private static final String ORDNER = """
            with recursive sichtbar as (
              select d.ordner_id, count(*) as anzahl from dokument d where d.ordner_id is not null and %s
               group by d.ordner_id),
            aufwaerts as (
              select o.id, o.eltern_id, s.anzahl from sichtbar s join ordner o on o.id = s.ordner_id
              union all
              select o.id, o.eltern_id, a.anzahl from aufwaerts a join ordner o on o.id = a.eltern_id),
            summe as (select id, sum(anzahl) as anzahl from aufwaerts group by id)
            select o.id, ordnerpfad(o.id) as pfad, coalesce(s.anzahl, 0) as anzahl, o.beschraenkt, (
                     with recursive kette as (
                       select o.eltern_id, o.person_id
                       union all
                       select e.eltern_id, e.person_id from kette k join ordner e on e.id = k.eltern_id)
                     select person_id from kette where person_id is not null) as besitzer
              from ordner o left join summe s on s.id = o.id
             where s.id is not null
                or o.beschraenkt_selbst and exists (
                     select from ordner_sichtbar b where b.ordner_id = o.id and b.person_id = :ich)
             order by pfad
            """.formatted(Dokumente.SICHTBAR);

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final JsonMapper json;
    private final Archivierung archivierung;
    private final Protokoll protokoll;

    Beschraenkungen(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            JsonMapper json,
            Archivierung archivierung,
            Protokoll protokoll) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.json = json;
        this.archivierung = archivierung;
        this.protokoll = protokoll;
    }

    public Sichtbarkeit sichtbarkeit(UUID ich, UUID dokument) {
        Sichtziel ziel = Sichtziel.dokument(dokument);
        return inTransaktion(() -> {
            pruefeSichtbar(ich, ziel);
            Kreis kreis = kreis(ziel);
            List<Ordnerebene> ordner = jdbc
                    .sql("""
                            with recursive kette as (
                              select o.id, o.eltern_id, 1 as ebene
                                from dokument d join ordner o on o.id = d.ordner_id where d.id = ?
                              union all
                              select o.id, o.eltern_id, k.ebene + 1 from kette k join ordner o on o.id = k.eltern_id)
                            select id, ordnerpfad(id) as pfad from kette order by ebene
                            """)
                    .param(dokument)
                    .query((satz, nr) -> new Ordnerebene(
                            satz.getObject("id", UUID.class),
                            List.of((String[]) satz.getArray("pfad").getArray()),
                            Sichtregel.OFFEN))
                    .list()
                    .stream()
                    .map(ebene ->
                            new Ordnerebene(ebene.ordner(), ebene.pfad(), regel(Sichtziel.ordner(ebene.ordner()))))
                    .toList();
            return new Sichtbarkeit(
                    kreis.alle(),
                    sehen(kreis),
                    ordner.isEmpty(),
                    regel(ziel),
                    ordner,
                    kreis.alle() ? null : ausserhalb(ich, ziel));
        });
    }

    /** Alle Ordner, von denen die Person wissen darf, sortiert nach dem Pfad. */
    public List<Ordnerzeile> ordner(UUID ich) {
        return inTransaktion(() -> zeilen(ich));
    }

    private List<Ordnerzeile> zeilen(UUID ich) {
        return jdbc
                .sql(ORDNER)
                .param("ich", ich)
                .query((satz, nr) -> new Ordnerzeile(
                        satz.getObject("id", UUID.class),
                        List.of((String[]) satz.getArray("pfad").getArray()),
                        satz.getObject("besitzer", UUID.class),
                        satz.getLong("anzahl"),
                        !satz.getBoolean("beschraenkt"),
                        List.of(),
                        Sichtregel.OFFEN))
                .list()
                .stream()
                .map(zeile -> {
                    Sichtziel ziel = Sichtziel.ordner(zeile.id());
                    return zeile.alle()
                            ? zeile
                            : new Ordnerzeile(
                                    zeile.id(),
                                    zeile.pfad(),
                                    zeile.besitzer(),
                                    zeile.dokumente(),
                                    false,
                                    sehen(kreis(ziel)),
                                    regel(ziel));
                })
                .toList();
    }

    /** Ändert nichts. Lehnt ab, was auch {@link #aendere} ablehnt. */
    public Sichtvorschau vorschau(UUID ich, Sichtziel ziel, Sichtregel vorher, Sichtregel nachher) {
        return Zugriff.alsDienst(() -> transaktion.execute(status -> {
            status.setRollbackOnly();
            sperre(List.of(ziel));
            Wirkung wirkung = setze(ich, ziel, vorher, nachher, null);
            return new Sichtvorschau(
                    wirkung.nachher().alle(),
                    sehen(wirkung.nachher()),
                    namen(wirkung.neu()),
                    namen(wirkung.nichtMehr()),
                    sichtbare(ich, ziel).size(),
                    hinweis(ich, ziel, nachher, wirkung));
        }));
    }

    /**
     * Mit 412 lehnt sie ab, wenn inzwischen etwas anderes eingestellt ist als {@code vorher}. Die Antwort 409 fragt
     * nach, wenn danach mehr Personen etwas sehen.
     *
     * @param sichtBestaetigt die Person weiß, wer es danach zusätzlich sieht
     */
    public void aendere(UUID ich, Sichtziel ziel, Sichtregel vorher, Sichtregel nachher, boolean sichtBestaetigt) {
        inTransaktion(() -> {
            sperre(List.of(ziel));
            aendere(ich, ziel, vorher, nachher, null, sichtBestaetigt);
            return true;
        });
    }

    /** Stellt aus dem Verlauf wieder her, was vorher eingestellt war. */
    void stelleHer(
            UUID ich, UUID dokument, Sichtregel jetzt, Sichtregel frueher, UUID nimmtZurueck, boolean sichtBestaetigt) {
        Sichtziel ziel = Sichtziel.dokument(dokument);
        sperre(List.of(ziel));
        aendere(ich, ziel, jetzt, frueher, nimmtZurueck, sichtBestaetigt);
    }

    private void aendere(
            UUID ich,
            Sichtziel ziel,
            Sichtregel vorher,
            Sichtregel nachher,
            @Nullable UUID nimmtZurueck,
            boolean sichtBestaetigt) {
        Set<UUID> neu = setze(ich, ziel, vorher, nachher, nimmtZurueck).neu();
        if (!neu.isEmpty() && !sichtBestaetigt) {
            throw new Abgelehnt(HttpStatus.CONFLICT, mehrSichtbar(ziel, neu));
        }
    }

    /**
     * Dieselbe Regel für alle, was schon so ist, bleibt außen vor. Wirft {@link Abgelehnt}, wenn nichts übrig bleibt
     * oder es nicht geht.
     *
     * @param ziele nur Dokumente oder ein Ordner
     * @param zusatz was die Person außerdem wissen soll
     */
    public Plan<?> plane(UUID ich, List<Sichtziel> ziele, Sichtregel nachher, @Nullable Text zusatz) {
        return Zugriff.alsDienst(() -> transaktion.execute(status -> {
            status.setRollbackOnly();
            sperre(ziele);
            List<Einzeln> einzeln = new ArrayList<>();
            for (Sichtziel ziel : ziele) {
                pruefeSichtbar(ich, ziel);
                Sichtregel vorher = regel(ziel);
                if (!vorher.equals(nachher)) {
                    einzeln.add(new Einzeln(ziel, vorher));
                }
            }
            if (einzeln.isEmpty()) {
                Kreis kreis = kreis(ziele.getFirst());
                Text schonSo = Text.von("beschraenkung.fehler.schonSo");
                throw new Abgelehnt(
                        HttpStatus.CONFLICT,
                        nachher.beschraenkt() || kreis.alle() ? schonSo : schonSo.dann(weiterBeschraenkt(kreis)));
            }
            Set<UUID> dokumente = new TreeSet<>();
            Set<UUID> neu = new TreeSet<>();
            Set<Kreis> vorher = new HashSet<>();
            Set<Kreis> danach = new HashSet<>();
            Text hinweis = null;
            for (Einzeln eines : einzeln) {
                Wirkung wirkung = setze(ich, eines.ziel(), eines.vorher(), nachher, null);
                neu.addAll(wirkung.neu());
                vorher.add(wirkung.vorher());
                danach.add(wirkung.nachher());
                dokumente.addAll(sichtbare(ich, eines.ziel()));
                if (hinweis == null) {
                    hinweis = hinweis(ich, eines.ziel(), nachher, wirkung);
                }
            }
            Sichtziel erstes = einzeln.getFirst().ziel();
            Text warnung = neu.isEmpty() ? null : mehrSichtbar(erstes, neu);
            return new Plan<>(
                    this,
                    new Angaben(einzeln, nachher, neu),
                    new Vorschau(
                            erstes.ordner() == null
                                    ? Text.von("aktion.beschraenken", "anzahl", einzeln.size())
                                    : Text.von("aktion.beschraenkenOrdner", "ordner", pfad(erstes.ordner())),
                            List.of(new Vorschau.Aenderung(
                                    Text.von("beschraenkung.sichtbarFuer"), beschreibe(vorher), beschreibe(danach))),
                            Stream.of(warnung, hinweis, zusatz)
                                    .filter(text -> text != null)
                                    .reduce(Text::dann)
                                    .orElse(null)),
                    dokumente);
        }));
    }

    @Override
    public String name() {
        return "beschraenkung_aendern";
    }

    @Override
    public Class<Angaben> angaben() {
        return Angaben.class;
    }

    @Override
    public void fuehreAus(UUID ich, Angaben angaben) {
        sperre(angaben.ziele().stream().map(Einzeln::ziel).toList());
        for (Einzeln eines : angaben.ziele()) {
            Wirkung wirkung = setze(ich, eines.ziel(), eines.vorher(), angaben.nachher(), null);
            if (!angaben.neu().containsAll(wirkung.neu())) {
                throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("vorschlag.fehler.sichtGeaendert"));
            }
        }
    }

    @Override
    public void nimmZurueck(UUID ich, Angaben angaben) {
        sperre(angaben.ziele().stream().map(Einzeln::ziel).toList());
        for (Einzeln eines : angaben.ziele()) {
            UUID dokument = eines.ziel().dokument();
            UUID eintrag = dokument == null
                    ? null
                    : protokoll.finde(dokument, Verlaufsarten.BESCHRAENKT, eines.vorher(), angaben.nachher());
            setze(ich, eines.ziel(), angaben.nachher(), eines.vorher(), eintrag);
        }
    }

    /** Die Dokumente dieser Art, die der Person gehören, ohne die gemeinsamen. */
    public List<UUID> eigeneDerArt(UUID ich, String art) {
        return jdbc.sql("""
                        select d.id from dokument d join dokumenttyp t on t.id = d.dokumenttyp_id
                          join dokument_besitzer b on b.dokument_id = d.id and b.person_id = :ich
                         where lower(t.name) = lower(:art) and
                        """ + Dokumente.SICHTBAR + " order by d.nummer desc")
                .param("ich", ich)
                .param("art", art)
                .query(UUID.class)
                .list();
    }

    boolean giltNoch(UUID dokument, Sichtregel erwartet) {
        return Zugriff.alsDienst(() -> regel(Sichtziel.dokument(dokument)).equals(erwartet));
    }

    boolean gibtEsNoch(Sichtregel regel) {
        return Zugriff.alsDienst(
                () -> anzahl("person", regel.personen()) == regel.personen().size()
                        && anzahl("gruppe", regel.gruppen()) == regel.gruppen().size());
    }

    /** Namen der Personen und Gruppen, durch Komma getrennt. Was es nicht mehr gibt, fehlt. */
    String beschreibe(Sichtregel regel) {
        return Zugriff.alsDienst(() -> Stream.concat(
                        namen(regel.personen()).stream(),
                        jdbc
                                .sql("select name from gruppe where id = any (?) order by lower(name)")
                                .param(regel.gruppen().toArray(UUID[]::new))
                                .query(String.class)
                                .list()
                                .stream())
                .collect(joining(", ")));
    }

    private <T> T inTransaktion(Supplier<T> arbeit) {
        return Zugriff.alsDienst(() -> transaktion.execute(status -> arbeit.get()));
    }

    /**
     * Dieselbe Sperre wie in den Triggern (V8), nur gleich zu Beginn: Bis zum Ende der Transaktion ändert niemand
     * sonst die Regeln, und Dokumente sind noch nicht gesperrt.
     */
    private void sperre(List<Sichtziel> ziele) {
        boolean allein = ziele.stream().anyMatch(ziel -> ziel.ordner() != null);
        jdbc.sql("select 1 from pg_advisory_xact_lock" + (allein ? "" : "_shared") + "(hashtext('wuehlmaus.rechte'))")
                .query(Integer.class)
                .single();
        jdbc.sql("select id from dokument where id = any (?) order by id for no key update")
                .param(ziele.stream()
                        .map(Sichtziel::dokument)
                        .filter(id -> id != null)
                        .toArray(UUID[]::new))
                .query(UUID.class)
                .list();
    }

    /** Ändert, prüft und protokolliert. Ruft vorher {@link #sperre} auf, wer das hier aufruft. */
    private Wirkung setze(
            UUID ich, Sichtziel ziel, Sichtregel vorher, Sichtregel nachher, @Nullable UUID nimmtZurueck) {
        pruefeSichtbar(ich, ziel);
        if (!regel(ziel).equals(vorher)) {
            throw new Abgelehnt(HttpStatus.PRECONDITION_FAILED, Text.von("beschraenkung.fehler.inzwischenGeaendert"));
        }
        Kreis sahen = kreis(ziel);
        if (vorher.equals(nachher)) {
            return new Wirkung(sahen, sahen);
        }
        if (!gibtEs(nachher)) {
            throw new NichtGefunden();
        }
        Map<UUID, Boolean> warBeschraenkt = beschraenkt(ziel);
        Set<Besitz> besitz = besitz(ich, ziel);
        speichere(ziel, nachher);
        Wirkung wirkung = new Wirkung(sahen, kreis(ziel));
        if (!wirkung.nachher().personen().contains(ich)) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("beschraenkung.fehler.selbstAusgesperrt"));
        }
        pruefeBesitzer(ich, ziel, besitz, wirkung.nichtMehr());
        beschraenkt(ziel).forEach((dokument, beschraenkt) -> {
            // Die Datei liegt je nachdem unter „Archiv“ oder „Beschränkt“.
            if (!beschraenkt.equals(warBeschraenkt.get(dokument))) {
                archivierung.veranlasse(dokument);
            }
        });
        protokolliere(ich, ziel, vorher, nachher, nimmtZurueck);
        return wirkung;
    }

    private void pruefeSichtbar(UUID ich, Sichtziel ziel) {
        boolean sichtbar = ziel.ordner() == null
                ? jdbc.sql("select exists (select from dokument d where d.id = :dokument and " + Dokumente.SICHTBAR
                                + ")")
                        .param("dokument", ziel.dokument())
                        .param("ich", ich)
                        .query(Boolean.class)
                        .single()
                : jdbc.sql(ORDNER)
                        .param("ich", ich)
                        .query((satz, nr) -> satz.getObject("id", UUID.class))
                        .list()
                        .contains(ziel.ordner());
        if (!sichtbar) {
            throw new NichtGefunden();
        }
    }

    /**
     * Was jemandem gehört, verbirgt vor dieser Person nur sie selbst. Geprüft wird nur, was die Person sieht, sonst
     * verriete die Ablehnung den Rest.
     */
    private void pruefeBesitzer(UUID ich, Sichtziel ziel, Set<Besitz> vorher, Set<UUID> nichtMehr) {
        Set<Besitz> verloren = new HashSet<>(vorher);
        verloren.removeAll(besitz(ich, ziel));
        Set<UUID> betroffen = new TreeSet<>();
        verloren.forEach(eines -> betroffen.add(eines.person()));
        if (ziel.ordner() != null) {
            jdbc.sql("""
                            with recursive kette as (
                              select eltern_id, person_id from ordner where id = ?
                              union all
                              select o.eltern_id, o.person_id from kette k join ordner o on o.id = k.eltern_id)
                            select person_id from kette where person_id is not null
                            """)
                    .param(ziel.ordner())
                    .query(UUID.class)
                    .optional()
                    .filter(person -> !person.equals(ich) && nichtMehr.contains(person))
                    .ifPresent(betroffen::add);
        }
        if (!betroffen.isEmpty()) {
            String namen = String.join(", ", namen(betroffen));
            throw new Abgelehnt(
                    HttpStatus.BAD_REQUEST,
                    ziel.ordner() == null
                            ? Text.von("beschraenkung.fehler.besitzer", "namen", namen)
                            : Text.von("beschraenkung.fehler.besitzerImOrdner", "namen", namen));
        }
    }

    /** Welche der anderen Besitzer ihre Dokumente sehen, soweit auch die Person sie sieht. */
    private Set<Besitz> besitz(UUID ich, Sichtziel ziel) {
        return new HashSet<>(jdbc.sql("""
                        select b.dokument_id as dokument, b.person_id as person
                          from dokument d join dokument_besitzer b on b.dokument_id = d.id
                          join person p on p.id = b.person_id and p.aktiv
                         where b.person_id <> :ich
                           and (not d.beschraenkt or exists (
                             select from dokument_sichtbar s where s.dokument_id = d.id and s.person_id = b.person_id))
                           and
                        """ + Dokumente.SICHTBAR + " and " + BETROFFEN)
                .param("ich", ich)
                .param("dokument", ziel.dokument())
                .param("ordner", ziel.ordner())
                .query(Besitz.class)
                .list());
    }

    private List<UUID> sichtbare(UUID ich, Sichtziel ziel) {
        return jdbc.sql("select d.id from dokument d where " + Dokumente.SICHTBAR + " and " + BETROFFEN)
                .param("ich", ich)
                .param("dokument", ziel.dokument())
                .param("ordner", ziel.ordner())
                .query(UUID.class)
                .list();
    }

    /** Auch von Dokumenten, die die Person nicht sieht. */
    private Map<UUID, Boolean> beschraenkt(Sichtziel ziel) {
        record Zeile(UUID id, boolean beschraenkt) {}
        return jdbc
                .sql("select d.id, d.beschraenkt from dokument d where " + BETROFFEN)
                .param("dokument", ziel.dokument())
                .param("ordner", ziel.ordner())
                .query(Zeile.class)
                .list()
                .stream()
                .collect(toMap(Zeile::id, Zeile::beschraenkt));
    }

    private Sichtregel regel(Sichtziel ziel) {
        return jdbc.sql("""
                        select t.beschraenkt_selbst,
                               array(select person_id from zugriff where %1$s_id = t.id and person_id is not null) as personen,
                               array(select gruppe_id from zugriff where %1$s_id = t.id and gruppe_id is not null) as gruppen
                          from %1$s t where t.id = ?
                        """.formatted(ziel.tabelle()))
                .param(ziel.id())
                .query((satz, nr) -> new Sichtregel(
                        satz.getBoolean("beschraenkt_selbst"),
                        Arrays.asList((UUID[]) satz.getArray("personen").getArray()),
                        Arrays.asList((UUID[]) satz.getArray("gruppen").getArray())))
                .single();
    }

    private void speichere(Sichtziel ziel, Sichtregel regel) {
        String spalte = ziel.tabelle() + "_id";
        jdbc.sql(
                        "delete from zugriff where " + spalte
                                + " = ? and not coalesce(person_id = any (?), false) and not coalesce(gruppe_id = any (?), false)")
                .params(
                        ziel.id(),
                        regel.personen().toArray(UUID[]::new),
                        regel.gruppen().toArray(UUID[]::new))
                .update();
        jdbc.sql("insert into zugriff (" + spalte + ", person_id) select ?, unnest(?) on conflict do nothing")
                .params(ziel.id(), regel.personen().toArray(UUID[]::new))
                .update();
        jdbc.sql("insert into zugriff (" + spalte + ", gruppe_id) select ?, unnest(?) on conflict do nothing")
                .params(ziel.id(), regel.gruppen().toArray(UUID[]::new))
                .update();
        jdbc.sql("update " + ziel.tabelle() + " set beschraenkt_selbst = ? where id = ?")
                .params(regel.beschraenkt(), ziel.id())
                .update();
    }

    private void protokolliere(
            UUID ich, Sichtziel ziel, Sichtregel vorher, Sichtregel nachher, @Nullable UUID nimmtZurueck) {
        if (ziel.dokument() != null) {
            protokoll.schreibe(new Aenderung(
                    ich, Verlaufsarten.BESCHRAENKT, ziel.dokument(), null, vorher, nachher, nimmtZurueck));
            return;
        }
        jdbc.sql("""
                        insert into protokoll (person_id, art, vorgang_id, vorher, nachher)
                        values (?, ?, ?, ?::jsonb, ?::jsonb)
                        """)
                .params(
                        ich,
                        ORDNER_GEAENDERT,
                        ziel.ordner(),
                        json.writeValueAsString(vorher),
                        json.writeValueAsString(nachher))
                .update();
    }

    /** Hält Gruppen bis zum Ende der Transaktion fest, damit sie niemand löscht. */
    private boolean gibtEs(Sichtregel regel) {
        int gruppen = jdbc.sql("select id from gruppe where id = any (?) for key share")
                .param(regel.gruppen().toArray(UUID[]::new))
                .query(UUID.class)
                .list()
                .size();
        return gruppen == regel.gruppen().size()
                && anzahl("person", regel.personen()) == regel.personen().size();
    }

    private int anzahl(String tabelle, List<UUID> ids) {
        return jdbc.sql("select count(*) from " + tabelle + " where id = any (?)")
                .param(ids.toArray(UUID[]::new))
                .query(Integer.class)
                .single();
    }

    private Kreis kreis(Sichtziel ziel) {
        boolean alle = jdbc.sql("select not beschraenkt from " + ziel.tabelle() + " where id = ?")
                .param(ziel.id())
                .query(Boolean.class)
                .single();
        Set<UUID> personen = new TreeSet<>(jdbc.sql("""
                        select p.id from person p join %1$s t on t.id = ?
                         where p.aktiv and (not t.beschraenkt or exists (
                           select from %1$s_sichtbar s where s.%1$s_id = t.id and s.person_id = p.id))
                        """.formatted(ziel.tabelle()))
                .param(ziel.id())
                .query(UUID.class)
                .list());
        return new Kreis(alle, personen);
    }

    private List<String> sehen(Kreis kreis) {
        return kreis.alle() ? List.of() : namen(kreis.personen());
    }

    private Text beschreibe(Set<Kreis> kreise) {
        if (kreise.size() > 1) {
            return Text.von("beschraenkung.verschieden");
        }
        Kreis kreis = kreise.iterator().next();
        return kreis.alle()
                ? Text.von("beschraenkung.alle")
                : Text.von("allgemein.wortlaut", "text", String.join(", ", namen(kreis.personen())));
    }

    /** Was sich aus der Einstellung allein nicht ablesen lässt. */
    private @Nullable Text hinweis(UUID ich, Sichtziel ziel, Sichtregel regel, Wirkung wirkung) {
        if (ziel.dokument() != null && imEingang(ziel.dokument())) {
            return Text.von("beschraenkung.hinweis.eingang");
        }
        List<Text> hinweise = new ArrayList<>();
        if (!regel.beschraenkt() && !wirkung.nachher().alle()) {
            hinweise.add(weiterBeschraenkt(wirkung.nachher()));
        }
        List<UUID> vergeblich = jdbc
                .sql("""
                        select p.id from person p
                         where p.aktiv and (p.id = any (:personen) or exists (
                           select from gruppe_person g where g.person_id = p.id and g.gruppe_id = any (:gruppen)))
                        """)
                .param("personen", regel.personen().toArray(UUID[]::new))
                .param("gruppen", regel.gruppen().toArray(UUID[]::new))
                .query(UUID.class)
                .list()
                .stream()
                .filter(person -> !wirkung.nachher().personen().contains(person))
                .toList();
        if (!vergeblich.isEmpty()) {
            hinweise.add(Text.von(
                    "beschraenkung.hinweis.vergeblich",
                    "anzahl",
                    vergeblich.size(),
                    "namen",
                    String.join(", ", namen(vergeblich))));
        }
        if (ziel.ordner() != null && !wirkung.nichtMehr().isEmpty()) {
            hinweise.add(Text.von("beschraenkung.hinweis.ordner"));
        }
        if (!wirkung.nachher().alle() && liegt(ich, ziel, "f.ablage_id is null")) {
            hinweise.add(Text.von("beschraenkung.ausserhalb.fremderOrdner"));
        }
        return hinweise.stream().reduce(Text::dann).orElse(null);
    }

    /**
     * Dateien im Bestand und in überwachten Ordnern bleiben, wo sie sind. Wer dort hineinkommt, bestimmt nicht die
     * Wühlmaus. In der eigenen Ablage dauert es nur einen Augenblick, bis die Datei das offene Archiv verlässt.
     */
    private @Nullable Text ausserhalb(UUID ich, Sichtziel ziel) {
        if (liegt(ich, ziel, "f.ablage_id is null")) {
            return Text.von("beschraenkung.ausserhalb.fremderOrdner");
        }
        return liegt(ich, ziel, Archivierung.IM_FALSCHEN_BEREICH) ? Text.von("beschraenkung.ausserhalb.ziehtUm") : null;
    }

    /** Ob es unter den Dokumenten, die die Person sieht, eine solche Datei gibt. */
    private boolean liegt(UUID ich, Sichtziel ziel, String wo) {
        return jdbc.sql("select exists (select from dokument d join datei f on f.dokument_id = d.id"
                        + " where f.vermisst_seit is null and " + wo + " and " + Dokumente.SICHTBAR + " and "
                        + BETROFFEN + ")")
                .param("ich", ich)
                .param("dokument", ziel.dokument())
                .param("ordner", ziel.ordner())
                .query(Boolean.class)
                .single();
    }

    private Text weiterBeschraenkt(Kreis kreis) {
        return Text.von("beschraenkung.hinweis.weiter", "namen", String.join(", ", namen(kreis.personen())));
    }

    private Text mehrSichtbar(Sichtziel ziel, Set<UUID> neu) {
        String namen = String.join(", ", namen(neu));
        return ziel.ordner() == null
                ? Text.von("beschraenkung.mehrSichtbar", "anzahl", neu.size(), "namen", namen)
                : Text.von("beschraenkung.mehrSichtbarOrdner", "anzahl", neu.size(), "namen", namen);
    }

    private boolean imEingang(UUID dokument) {
        return jdbc.sql("select ordner_id is null from dokument where id = ?")
                .param(dokument)
                .query(Boolean.class)
                .single();
    }

    private String pfad(UUID ordner) {
        return String.join(
                " / ",
                jdbc.sql("select unnest(ordnerpfad(?))")
                        .param(ordner)
                        .query(String.class)
                        .list());
    }

    private List<String> namen(Collection<UUID> personen) {
        return jdbc.sql("select name from person where id = any (?) order by lower(name)")
                .param(personen.toArray(UUID[]::new))
                .query(String.class)
                .list();
    }
}
