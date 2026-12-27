package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.personen.Konten.Mitglied;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Gruppen wie „Eltern“, für die sich Beschränkungen und Zuständigkeiten einstellen lassen. Wer danach welches
 * Dokument sieht, rechnet die Datenbank in derselben Transaktion aus. Wechselt selbst zu {@code Zugriff.alsDienst}.
 */
@Component
@PreAuthorize("hasRole('VERWALTER')")
public class Gruppen {

    /** @param mitglieder auch gesperrte, denn nach dem Entsperren gehören sie wieder dazu */
    public record Gruppe(UUID id, String name, List<Mitglied> mitglieder) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;

    Gruppen(JdbcClient jdbc, TransactionTemplate transaktion) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
    }

    /**
     * Zum Auswählen, wer etwas sehen darf. Das darf jede Person einstellen und muss dafür wissen, wer dazugehört.
     * Angemeldet ist sie, das prüft schon die Adresse.
     */
    @PreAuthorize("permitAll()")
    public List<Gruppe> zurWahl() {
        return alle();
    }

    public List<Gruppe> alle() {
        return alsDienst(() -> {
            Map<UUID, Gruppe> gruppen = new LinkedHashMap<>();
            jdbc.sql("""
                            select g.id, g.name, p.id as person_id, p.name as person
                              from gruppe g
                              left join gruppe_person m on m.gruppe_id = g.id
                              left join person p on p.id = m.person_id
                             order by lower(g.name), g.id, lower(p.name), p.id
                            """).query(satz -> {
                UUID id = satz.getObject("id", UUID.class);
                String name = satz.getString("name");
                Gruppe gruppe = gruppen.computeIfAbsent(id, neu -> new Gruppe(neu, name, new ArrayList<>()));
                UUID person = satz.getObject("person_id", UUID.class);
                if (person != null) {
                    gruppe.mitglieder().add(new Mitglied(person, satz.getString("person")));
                }
            });
            return List.copyOf(gruppen.values());
        });
    }

    public UUID legeAn(UUID ich, @Nullable String name, @Nullable List<UUID> mitglieder) {
        String gueltig = gueltig(name);
        return mitEindeutigemNamen(() -> {
            UUID id = jdbc.sql("insert into gruppe (name) values (?) returning id")
                    .param(gueltig)
                    .query(UUID.class)
                    .single();
            protokolliere(ich, "gruppe_angelegt", id, null, null, gueltig);
            nimmAuf(ich, id, gueltig, ohneDoppelte(mitglieder));
            return id;
        });
    }

    /**
     * Wirkt sofort auf alle Dokumente, für die eine Regel der Gruppe gilt.
     *
     * @param dazu und {@code weg} nennen nur, was sich ändert. Mit der ganzen Liste holte ein Verwalter
     *     versehentlich jemanden zurück, den ein anderer gerade entfernt hat
     */
    public void aendere(UUID ich, UUID id, @Nullable String name, @Nullable List<UUID> dazu, @Nullable List<UUID> weg) {
        String gueltig = gueltig(name);
        mitEindeutigemNamen(() -> {
            String bisher = finde(id);
            if (!bisher.equals(gueltig)) {
                jdbc.sql("update gruppe set name = ? where id = ?")
                        .params(gueltig, id)
                        .update();
                protokolliere(ich, "gruppe_umbenannt", id, null, bisher, gueltig);
            }
            for (UUID person : ohneDoppelte(weg)) {
                int entfernt = jdbc.sql("delete from gruppe_person where gruppe_id = ? and person_id = ?")
                        .params(id, person)
                        .update();
                if (entfernt > 0) {
                    protokolliere(ich, "gruppe_verlassen", id, person, gueltig, null);
                }
            }
            nimmAuf(ich, id, gueltig, ohneDoppelte(dazu));
            return null;
        });
    }

    /** Hängt noch eine Beschränkung oder Zuständigkeit an der Gruppe, lehnt die Datenbank ab. */
    public void loesche(UUID ich, UUID id) {
        try {
            alsDienst(() -> {
                String name = finde(id);
                jdbc.sql("delete from gruppe where id = ?").param(id).update();
                protokolliere(ich, "gruppe_geloescht", id, null, name, null);
                return null;
            });
        } catch (DataIntegrityViolationException e) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("gruppen.fehler.inVerwendung"));
        }
    }

    private void nimmAuf(UUID ich, UUID gruppe, String name, Set<UUID> personen) {
        for (UUID person : personen) {
            jdbc.sql("select id from person where id = ?")
                    .param(person)
                    .query(UUID.class)
                    .optional()
                    .orElseThrow(NichtGefunden::new);
            int neu = jdbc.sql("""
                            insert into gruppe_person (gruppe_id, person_id) values (?, ?) on conflict do nothing
                            """).params(gruppe, person).update();
            if (neu > 0) {
                protokolliere(ich, "gruppe_beigetreten", gruppe, person, null, name);
            }
        }
    }

    /**
     * Bis zum Ende der Transaktion ändert niemand sonst diese Gruppe oder stellt eine Regel für sie ein.
     *
     * @return ihr Name
     */
    private String finde(UUID id) {
        return jdbc.sql("select name from gruppe where id = ? for update")
                .param(id)
                .query(String.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    /** Die Id der Gruppe steht in {@code vorgang_id} und bleibt dort auch nach dem Löschen. */
    private void protokolliere(
            UUID ich,
            String art,
            UUID gruppe,
            @Nullable UUID betroffen,
            @Nullable String nameVorher,
            @Nullable String nameNachher) {
        jdbc.sql("""
                        insert into protokoll (person_id, art, vorgang_id, betroffene_person_id, vorher, nachher)
                        values (?, ?, ?, cast(? as uuid),
                                nullif(jsonb_build_object('gruppe', ?::text), '{"gruppe": null}'),
                                nullif(jsonb_build_object('gruppe', ?::text), '{"gruppe": null}'))
                        """)
                .params(ich, art, gruppe, betroffen, nameVorher, nameNachher)
                .update();
    }

    private static String gueltig(@Nullable String name) {
        return Konten.gueltig(name, Text.von("konto.fehler.nameLaenge", "hoechstens", Konten.NAME_HOECHSTENS));
    }

    private static Set<UUID> ohneDoppelte(@Nullable List<UUID> personen) {
        return personen == null ? Set.of() : new LinkedHashSet<>(personen);
    }

    private <T> T mitEindeutigemNamen(Supplier<T> arbeit) {
        try {
            return alsDienst(arbeit);
        } catch (DuplicateKeyException e) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("gruppen.fehler.nameVergeben"));
        }
    }

    private <T> T alsDienst(Supplier<T> arbeit) {
        return Zugriff.alsDienst(() -> transaktion.execute(status -> arbeit.get()));
    }
}
