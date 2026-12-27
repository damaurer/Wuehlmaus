package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Für Tests aller Module: legt Personen, Gruppen, Ordner und Dokumente mit Beschränkungen an. */
public final class Testdokumente {

    private final JdbcClient jdbc;

    public Testdokumente(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public UUID person(String name) {
        return neu("""
                insert into person (anmeldename, name, passwort_hash, rolle)
                values (gen_random_uuid()::text, ?, 'hash', 'nutzer') returning id
                """, name);
    }

    public UUID gruppe(UUID... mitglieder) {
        UUID gruppe = neu("insert into gruppe (name) values (gen_random_uuid()::text) returning id");
        for (UUID person : mitglieder) {
            aendere("insert into gruppe_person (gruppe_id, person_id) values (?, ?)", gruppe, person);
        }
        return gruppe;
    }

    /** @param eltern {@code null} für die oberste Ebene */
    public UUID ordner(@Nullable UUID eltern) {
        return neu("insert into ordner (eltern_id, name) values (?, gen_random_uuid()::text) returning id", eltern);
    }

    /** @param ordner {@code null} für den Eingang */
    public UUID dokument(@Nullable UUID ordner, @Nullable UUID eingeliefertVon) {
        UUID dokument = neu("""
                insert into dokument (titel, ordner_id, eingeliefert_von)
                values ('Dokument ' || gen_random_uuid(), ?, ?) returning id
                """, ordner, eingeliefertVon);
        if (eingeliefertVon != null) {
            aendere("insert into dokument_neu (dokument_id, person_id) values (?, ?)", dokument, eingeliefertVon);
        }
        return dokument;
    }

    /** Danach haben nur diese Personen Zugriff, bei keiner Angabe niemand. */
    public void beschraenkeOrdner(UUID ordner, UUID... personen) {
        aendere("update ordner set beschraenkt_selbst = true where id = ?", ordner);
        for (UUID person : personen) {
            aendere("insert into zugriff (ordner_id, person_id) values (?, ?)", ordner, person);
        }
    }

    /** Danach haben nur diese Personen Zugriff, bei keiner Angabe niemand. */
    public void beschraenkeDokument(UUID dokument, UUID... personen) {
        aendere("update dokument set beschraenkt_selbst = true where id = ?", dokument);
        for (UUID person : personen) {
            aendere("insert into zugriff (dokument_id, person_id) values (?, ?)", dokument, person);
        }
    }

    /** Je Name ein Ort im vorigen, der erste ganz oben. */
    public UUID ort(String... namen) {
        UUID ort = null;
        for (String name : namen) {
            ort = neu("insert into ort (eltern_id, name, art) values (?, ?, 'sonstiges') returning id", ort, name);
        }
        return Objects.requireNonNull(ort);
    }

    public long nummer(UUID dokument) {
        return Zugriff.alsDienst(() -> jdbc.sql("select nummer from dokument where id = ?")
                .param(dokument)
                .query(Long.class)
                .single());
    }

    public int aendere(String befehl, @Nullable Object... werte) {
        return Zugriff.alsDienst(() -> jdbc.sql(befehl).params(werte).update());
    }

    public UUID neu(String befehl, @Nullable Object... werte) {
        return Zugriff.alsDienst(
                () -> jdbc.sql(befehl).params(werte).query(UUID.class).single());
    }
}
