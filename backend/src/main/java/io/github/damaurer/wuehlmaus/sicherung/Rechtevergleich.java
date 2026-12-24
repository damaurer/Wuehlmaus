package io.github.damaurer.wuehlmaus.sicherung;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Vergleicht, wer in zwei Datenbanken was darf: Zeilenschutz samt Regeln, Rechte an Tabellen, Spalten und Funktionen,
 * Besitzer und Auslöser. Von ihnen hängt ab, dass beschränkte Dokumente beschränkt bleiben.
 */
final class Rechtevergleich {

    private record Zeile(String objekt, String angabe) {}

    /** Ohne Rechte von Hand gilt die Voreinstellung. Beide Schreibweisen sollen gleich aussehen. */
    private static final String ABFRAGE = """
            with recht as (
              select 'r' as art, c.oid, a.* from pg_class c,
                     aclexplode(coalesce(relacl, acldefault(case relkind when 'S' then 's' else 'r' end::"char", relowner))) a
              union all
              select 'f', p.oid, a.* from pg_proc p, aclexplode(coalesce(proacl, acldefault('f', proowner))) a),
            rechte as (
              select art, oid, string_agg(concat_ws(' ', grantee::regrole, privilege_type, is_grantable), ', '
                                          order by grantee::regrole::text, privilege_type) as liste
                from recht group by art, oid)
            select relname::text as objekt,
                   concat_ws('; ', relkind, relowner::regrole, relrowsecurity, relforcerowsecurity, reloptions,
                             liste) as angabe
              from pg_class c left join rechte r on r.art = 'r' and r.oid = c.oid
             where relnamespace = 'public'::regnamespace and relkind in ('r', 'p', 'v', 'm', 'S')
               and not exists (select from pg_depend d where d.objid = c.oid and d.deptype = 'e')
            union all
            select c.relname::text, concat_ws('; ', 'Spalte', attname, a.attacl::text)
              from pg_attribute a join pg_class c on c.oid = attrelid
             where relnamespace = 'public'::regnamespace and a.attacl is not null
            union all
            select tablename::text, concat_ws('; ', 'Regel', policyname, permissive, roles, cmd, qual, with_check)
              from pg_policies where schemaname = 'public'
            union all
            select tgrelid::regclass::text, concat_ws('; ', 'Auslöser', tgenabled, pg_get_triggerdef(t.oid))
              from pg_trigger t where not tgisinternal
            union all
            select p.oid::regprocedure::text,
                   concat_ws('; ', 'Funktion', proowner::regrole, prosecdef, proconfig, md5(prosrc), liste)
              from pg_proc p left join rechte r on r.art = 'f' and r.oid = p.oid
             where pronamespace = 'public'::regnamespace
               and not exists (select from pg_depend d where d.objid = p.oid and d.deptype = 'e')
            """;

    private Rechtevergleich() {}

    /**
     * @param vorbild eine Datenbank, wie sie die Migrationen anlegen
     * @return Namen der Tabellen und Funktionen, bei denen etwas abweicht. Was es im Vorbild nicht gibt, zählt nicht
     */
    static Set<String> abweichungen(JdbcClient vorbild, JdbcClient geprueft) {
        Map<String, Set<String>> soll = lies(vorbild);
        Map<String, Set<String>> ist = lies(geprueft);
        return soll.entrySet().stream()
                .filter(objekt -> !objekt.getValue().equals(ist.get(objekt.getKey())))
                .map(Map.Entry::getKey)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static Map<String, Set<String>> lies(JdbcClient datenbank) {
        List<Zeile> zeilen = datenbank.sql(ABFRAGE).query(Zeile.class).list();
        return zeilen.stream()
                .collect(Collectors.groupingBy(Zeile::objekt, Collectors.mapping(Zeile::angabe, Collectors.toSet())));
    }
}
