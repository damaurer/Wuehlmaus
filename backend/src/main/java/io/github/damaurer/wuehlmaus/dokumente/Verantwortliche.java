package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Ordnerzeile;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wer sich um welche Dokumente kümmert und deshalb Hinweise, Vorschläge und Erinnerungen dazu bekommt. Einblick gibt
 * das nicht.
 *
 * <p>Festgelegt wird es für Ordner, auch für alles darunter, und für Arten von Dokumenten. Gibt es beides, kümmern
 * sich alle Genannten. Ist niemand genannt oder darf keiner der Genannten ein Dokument sehen, kümmern sich alle, die
 * es sehen dürfen.
 */
@Component
public class Verantwortliche {

    private static final String GENANNT = """
            (d.ordner_id in (select v.ordner_id from ordner_verantwortliche() v %1$s) is true
              or d.dokumenttyp_id in (select v.dokumenttyp_id from typ_verantwortliche() v %1$s) is true)
            """;

    /**
     * Für Abfragen mit {@code dokument d} und dem Parameter {@code ich}, immer zusammen mit {@link
     * Dokumente#SICHTBAR}. Die Unterabfragen hängen nicht vom Dokument ab und laufen deshalb nur einmal.
     */
    static final String VERANTWORTLICH = "(" + GENANNT.formatted("where v.person_id = :ich")
            + " or not case when d.beschraenkt"
            + " then d.id in (select v.dokument_id from beschraenkte_mit_verantwortlichen() v) else "
            + GENANNT.formatted("") + " end)";

    /**
     * Wer sich kümmert. Ohne Angabe legt die Regel nichts fest.
     *
     * @param personen Ids
     * @param gruppen Ids
     */
    public record Verantwortungsregel(List<UUID> personen, List<UUID> gruppen) {

        public static final Verantwortungsregel KEINE = new Verantwortungsregel(List.of(), List.of());

        /** Immer gleich sortiert, damit sich zwei Regeln vergleichen lassen. */
        public Verantwortungsregel {
            personen = sortiert(personen);
            gruppen = sortiert(gruppen);
        }

        private static List<UUID> sortiert(@Nullable List<UUID> ids) {
            return ids == null ? List.of() : List.copyOf(new TreeSet<>(ids));
        }
    }

    /**
     * @param pfad Namen, der oberste zuerst
     * @param regel an diesem Ordner selbst
     * @param ohneZugriff Namen der Genannten, die den Ordner nicht sehen dürfen und deshalb nichts dazu erfahren
     */
    public record Ordnerverantwortung(
            UUID id, List<String> pfad, Verantwortungsregel regel, List<String> ohneZugriff) {}

    /**
     * @param art zum Beispiel Rechnung
     * @param ohneZugriff Namen der Genannten, die nicht alles davon sehen dürfen, was die fragende Person sieht
     */
    public record Artverantwortung(UUID id, String art, Verantwortungsregel regel, List<String> ohneZugriff) {}

    /** Nur Ordner und Arten, von denen die Person wissen darf. */
    public record Verantwortungsliste(List<Ordnerverantwortung> ordner, List<Artverantwortung> arten) {}

    /** Woran eine Regel hängt, zugleich der Name der Tabelle. */
    private enum Ziel {
        ORDNER,
        DOKUMENTTYP;

        private String tabelle() {
            return this == ORDNER ? "ordner" : "dokumenttyp";
        }

        private String spalte() {
            return tabelle() + "_id";
        }
    }

    private record Art(UUID id, String name) {}

    private static final String GEAENDERT = "verantwortliche_geaendert";

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final JsonMapper json;
    private final Beschraenkungen beschraenkungen;

    Verantwortliche(
            JdbcClient jdbc, TransactionTemplate transaktion, JsonMapper json, Beschraenkungen beschraenkungen) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.json = json;
        this.beschraenkungen = beschraenkungen;
    }

    public Verantwortungsliste liste(UUID ich) {
        List<Ordnerzeile> sichtbare = beschraenkungen.ordner(ich);
        List<Art> arten = arten(ich);
        return inTransaktion(() -> {
            Map<UUID, Verantwortungsregel> regeln = regeln(Ziel.ORDNER);
            Map<UUID, Verantwortungsregel> jeArt = regeln(Ziel.DOKUMENTTYP);
            return new Verantwortungsliste(
                    sichtbare.stream()
                            .map(ordner -> {
                                Verantwortungsregel regel = regeln.getOrDefault(ordner.id(), Verantwortungsregel.KEINE);
                                return new Ordnerverantwortung(
                                        ordner.id(),
                                        ordner.pfad(),
                                        regel,
                                        ohneZugriff(ich, Ziel.ORDNER, ordner.id(), regel));
                            })
                            .toList(),
                    arten.stream()
                            .map(art -> {
                                Verantwortungsregel regel = jeArt.getOrDefault(art.id(), Verantwortungsregel.KEINE);
                                return new Artverantwortung(
                                        art.id(),
                                        art.name(),
                                        regel,
                                        ohneZugriff(ich, Ziel.DOKUMENTTYP, art.id(), regel));
                            })
                            .toList());
        });
    }

    /**
     * Namen der Genannten, die das Dokument sehen dürfen. Leer, wenn sich alle darum kümmern, die es sehen. Ob die
     * Person danach fragen darf, prüft der Aufrufer.
     */
    public List<String> fuer(UUID dokument) {
        return Zugriff.alsDienst(
                () -> jdbc.sql("select p.name from dokument d cross join person p where d.id = :dokument and "
                                + jePerson(Dokumente.SICHTBAR + " and " + GENANNT.formatted("where v.person_id = :ich"))
                                + " order by lower(p.name), p.id")
                        .param("dokument", dokument)
                        .query(String.class)
                        .list());
    }

    /**
     * Darf jeder, der den Ordner sieht. Gilt auch für alles darunter, was keine eigene Regel hat. Mit 412 lehnt sie ab,
     * wenn inzwischen etwas anderes eingestellt ist als {@code vorher}. Die Antwort 409 fragt nach, wenn Genannte
     * den Ordner nicht sehen dürfen.
     *
     * @param bestaetigt die Person weiß, wer nichts davon hat
     */
    public void legeFuerOrdnerFest(
            UUID ich, UUID ordner, Verantwortungsregel vorher, Verantwortungsregel nachher, boolean bestaetigt) {
        if (beschraenkungen.ordner(ich).stream().noneMatch(zeile -> zeile.id().equals(ordner))) {
            throw new NichtGefunden();
        }
        legeFest(ich, Ziel.ORDNER, ordner, vorher, nachher, bestaetigt);
    }

    /** Wie {@link #legeFuerOrdnerFest}, für alle Dokumente einer Art. */
    @PreAuthorize("hasRole('VERWALTER')")
    public void legeFuerArtFest(
            UUID ich, UUID art, Verantwortungsregel vorher, Verantwortungsregel nachher, boolean bestaetigt) {
        if (arten(ich).stream().noneMatch(eine -> eine.id().equals(art))) {
            throw new NichtGefunden();
        }
        legeFest(ich, Ziel.DOKUMENTTYP, art, vorher, nachher, bestaetigt);
    }

    /** Der Zeilenschutz lässt nur Arten durch, zu denen {@code ich} ein Dokument sieht. */
    private List<Art> arten(UUID ich) {
        return Zugriff.alsPerson(
                ich,
                () -> jdbc.sql("select id, name from dokumenttyp order by lower(name)")
                        .query(Art.class)
                        .list());
    }

    private void legeFest(
            UUID ich,
            Ziel ziel,
            UUID id,
            @Nullable Verantwortungsregel vorher,
            @Nullable Verantwortungsregel nachher,
            boolean bestaetigt) {
        Verantwortungsregel neu = nachher == null ? Verantwortungsregel.KEINE : nachher;
        inTransaktion(() -> {
            // Zwei Änderungen am selben Ziel laufen nacheinander.
            jdbc.sql("select id from " + ziel.tabelle() + " where id = ? for no key update")
                    .param(id)
                    .query(UUID.class)
                    .optional()
                    .orElseThrow(NichtGefunden::new);
            Verantwortungsregel bisher = regeln(ziel).getOrDefault(id, Verantwortungsregel.KEINE);
            if (!bisher.equals(vorher == null ? Verantwortungsregel.KEINE : vorher)) {
                throw new Abgelehnt(
                        HttpStatus.PRECONDITION_FAILED, Text.von("verantwortung.fehler.inzwischenGeaendert"));
            }
            if (bisher.equals(neu)) {
                return null;
            }
            if (!gibtEs(neu)) {
                throw new NichtGefunden();
            }
            List<String> ohneZugriff = ohneZugriff(ich, ziel, id, neu);
            if (!ohneZugriff.isEmpty() && !bestaetigt) {
                throw new Abgelehnt(
                        HttpStatus.CONFLICT,
                        Text.von(
                                "verantwortung.ohneZugriff",
                                "anzahl",
                                ohneZugriff.size(),
                                "namen",
                                String.join(", ", ohneZugriff),
                                "ziel",
                                ziel.tabelle()));
            }
            speichere(ziel, id, neu);
            jdbc.sql("""
                            insert into protokoll (person_id, art, vorgang_id, vorher, nachher)
                            values (?, ?, ?, ?::jsonb, ?::jsonb)
                            """)
                    .params(ich, GEAENDERT, id, json.writeValueAsString(bisher), json.writeValueAsString(neu))
                    .update();
            return null;
        });
    }

    private void speichere(Ziel ziel, UUID id, Verantwortungsregel regel) {
        jdbc.sql("delete from verantwortung where " + ziel.spalte() + " = ?")
                .param(id)
                .update();
        jdbc.sql("insert into verantwortung (" + ziel.spalte() + ", person_id) select ?, unnest(?)")
                .params(id, regel.personen().toArray(UUID[]::new))
                .update();
        jdbc.sql("insert into verantwortung (" + ziel.spalte() + ", gruppe_id) select ?, unnest(?)")
                .params(id, regel.gruppen().toArray(UUID[]::new))
                .update();
    }

    private Map<UUID, Verantwortungsregel> regeln(Ziel ziel) {
        Map<UUID, Verantwortungsregel> regeln = new HashMap<>();
        jdbc.sql("""
                        select %1$s as ziel,
                               coalesce(array_agg(person_id) filter (where person_id is not null), '{}') as personen,
                               coalesce(array_agg(gruppe_id) filter (where gruppe_id is not null), '{}') as gruppen
                          from verantwortung where %1$s is not null group by %1$s
                        """.formatted(ziel.spalte())).query(satz -> {
            regeln.put(
                    satz.getObject("ziel", UUID.class),
                    new Verantwortungsregel(
                            Arrays.asList((UUID[]) satz.getArray("personen").getArray()),
                            Arrays.asList((UUID[]) satz.getArray("gruppen").getArray())));
        });
        return regeln;
    }

    /**
     * Bei einer Art zählt nur, was {@code ich} selbst sieht. Sonst verriete die Warnung, dass es weitere Dokumente
     * davon gibt.
     */
    private List<String> ohneZugriff(UUID ich, Ziel ziel, UUID id, Verantwortungsregel regel) {
        if (regel.equals(Verantwortungsregel.KEINE)) {
            return List.of();
        }
        String verborgen = ziel == Ziel.ORDNER
                ? """
                        exists (select from ordner o where o.id = :id and o.beschraenkt and not exists (
                          select from ordner_sichtbar s where s.ordner_id = o.id and s.person_id = p.id))
                        """
                : "exists (select from dokument d where d.dokumenttyp_id = :id and d.beschraenkt and "
                        + Dokumente.SICHTBAR + " and not " + jePerson(Dokumente.SICHTBAR) + ")";
        var abfrage = jdbc.sql("""
                        select p.name from person p
                         where p.aktiv and (p.id = any (:personen) or exists (
                                 select from gruppe_person g where g.person_id = p.id and g.gruppe_id = any (:gruppen)))
                           and\s""" + verborgen + " order by lower(p.name), p.id")
                .param("id", id)
                .param("personen", regel.personen().toArray(UUID[]::new))
                .param("gruppen", regel.gruppen().toArray(UUID[]::new));
        return (ziel == Ziel.ORDNER ? abfrage : abfrage.param("ich", ich))
                .query(String.class)
                .list();
    }

    /** Hält Gruppen bis zum Ende der Transaktion fest, damit sie niemand löscht. */
    private boolean gibtEs(Verantwortungsregel regel) {
        int gruppen = jdbc.sql("select id from gruppe where id = any (?) for key share")
                .param(regel.gruppen().toArray(UUID[]::new))
                .query(UUID.class)
                .list()
                .size();
        int personen = jdbc.sql("select id from person where id = any (?)")
                .param(regel.personen().toArray(UUID[]::new))
                .query(UUID.class)
                .list()
                .size();
        return gruppen == regel.gruppen().size() && personen == regel.personen().size();
    }

    /** Macht aus einer Bedingung für {@code ich} eine für jede Zeile aus {@code person p}. */
    static String jePerson(String bedingung) {
        return bedingung.replace(":ich", "p.id");
    }

    private <T> @Nullable T inTransaktion(Supplier<@Nullable T> arbeit) {
        return Zugriff.alsDienst(() -> transaktion.execute(status -> arbeit.get()));
    }
}
