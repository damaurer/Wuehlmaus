package io.github.damaurer.wuehlmaus.datenbank;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@Import(Datenbankcontainer.class)
class MigrationTest {

    @Autowired
    private Flyway flyway;

    @Autowired
    private PostgreSQLContainer datenbank;

    @Test
    void bautEineLeereDatenbankVollstaendigAuf() {
        assertThat(flyway.info().applied()).isNotEmpty();
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(besitzer("wuehlmaus")
                        .sql("select extname from pg_extension")
                        .query(String.class)
                        .list())
                .contains("vector", "pg_trgm", "unaccent");
    }

    @Test
    void stelltEineAeltereDatenbankUmUndBehaeltDieDaten() {
        // Eigene Datenbank auf demselben Server: Die Rollen sind hier schon vorhanden.
        besitzer("wuehlmaus").sql("create database aelter").update();
        JdbcClient aelter = besitzer("aelter");
        flywayFuer("aelter").target("2").load().migrate();
        aelter.sql(
                        "insert into person (anmeldename, name, passwort_hash, rolle) values ('erika', 'Erika', 'hash', 'nutzer')")
                .update();
        assertThat(gibtEsProtokoll(aelter)).isFalse();
        flywayFuer("aelter").target("9").load().migrate();
        aelter.sql("insert into dokument (titel) values ('Schon da')").update();

        flywayFuer("aelter").load().migrate();

        assertThat(gibtEsProtokoll(aelter)).isTrue();
        assertThat(aelter.sql("select name from person").query(String.class).list())
                .containsExactly("Erika");
        assertThat(aelter.sql(
                                "select count(*) from auftrag join dokument on angaben ->> 'dokument' = dokument.id::text")
                        .query(Long.class)
                        .single())
                .as("Auch der Text vorhandener Dokumente wird gelesen")
                .isEqualTo(1);
    }

    /** Was die App vor V25 gesagt hat, bleibt als deutscher Satz lesbar. */
    @Test
    void behaeltFertigeSaetzeVonFrueher() {
        besitzer("wuehlmaus").sql("create database saetze").update();
        JdbcClient saetze = besitzer("saetze");
        flywayFuer("saetze").target("24").load().migrate();
        saetze.sql("""
                with p as (insert into person (anmeldename, name, passwort_hash, rolle)
                             values ('erika', 'Erika', 'hash', 'nutzer') returning id),
                     g as (insert into gespraech (person_id, titel) select id, 'Titel' from p returning id),
                     n as (insert into nachricht (gespraech_id, rolle, text, zustand, hinweis, auftrag)
                             select id, r, t, 'fertig', h, a from g,
                               (values ('person', 'Benenne es um', null, true),
                                       ('wuehlmaus', 'Vorbereitet.', null, true),
                                       ('wuehlmaus', 'Vom LLM.', 'Unvollständig.', false)) as v (r, t, h, a)
                             returning id, text)
                insert into aktion (person_id, nachricht_id, art, angaben, vorschau, dokumente, gueltig_bis)
                  select p.id, n.id, 'umbenennen', '{}', '{"titel": "Umbenennen", "aenderungen":
                    [{"was": "Titel", "vorher": "A", "nachher": "B"}]}', '{}', now()
                    from p, n where n.text = 'Vorbereitet.'
                """).update();

        flywayFuer("saetze").load().migrate();

        assertThat(saetze.sql("select text from nachricht order by text")
                        .query(String.class)
                        .list())
                .hasSize(3)
                .contains("Benenne es um", "Vom LLM.")
                .anyMatch(text -> text.contains("allgemein.wortlaut") && text.contains("Vorbereitet."));
        assertThat(saetze.sql("select hinweis -> 'werte' ->> 'text' from nachricht where hinweis is not null")
                        .query(String.class)
                        .single())
                .isEqualTo("Unvollständig.");
        assertThat(saetze.sql("""
                                select concat_ws('|', vorschau #>> '{titel,werte,text}',
                                  vorschau #>> '{aenderungen,0,was,werte,text}',
                                  vorschau #>> '{aenderungen,0,vorher,werte,text}',
                                  vorschau #>> '{aenderungen,0,nachher,werte,text}')
                                  from aktion""").query(String.class).single()).isEqualTo("Umbenennen|Titel|A|B");
    }

    @Test
    void jedeTabelleHatZeilenschutz() {
        assertThat(besitzer("wuehlmaus").sql("""
                                select relname from pg_class
                                 where relnamespace = 'public'::regnamespace and relkind in ('r', 'p')
                                   and not relrowsecurity and relname <> 'flyway_schema_history'
                                """).query(String.class).list()).isEmpty();
    }

    @Test
    void sucheFindetDeutscheFormenUndUmlaute() {
        assertThat(passt("Die Verträge für das Haus in Köln", "Vertrag Häuser")).isTrue();
        assertThat(passt("Rechnung von Herrn Müller", "muller")).isTrue();
        assertThat(passt("Straße gesperrt", "strasse")).isTrue();
        assertThat(passt("Rechnung Auto", "Rechnung für das Auto")).isTrue();
        assertThat(passt("Rechnung Auto", "Rechnung Fahrrad")).isFalse();
    }

    private boolean passt(String text, String frage) {
        return besitzer("wuehlmaus")
                .sql("select to_tsvector('deutsch', ?) @@ websearch_to_tsquery('deutsch', ?)")
                .params(text, frage)
                .query(Boolean.class)
                .single();
    }

    private static boolean gibtEsProtokoll(JdbcClient jdbc) {
        return jdbc.sql("select to_regclass('protokoll') is not null")
                .query(Boolean.class)
                .single();
    }

    private FluentConfiguration flywayFuer(String name) {
        return Flyway.configure().dataSource(quelle(name));
    }

    private JdbcClient besitzer(String name) {
        return JdbcClient.create(quelle(name));
    }

    private DriverManagerDataSource quelle(String name) {
        String adresse = datenbank.getJdbcUrl().replace("/wuehlmaus", "/" + name);
        return new DriverManagerDataSource(adresse, datenbank.getUsername(), datenbank.getPassword());
    }
}
