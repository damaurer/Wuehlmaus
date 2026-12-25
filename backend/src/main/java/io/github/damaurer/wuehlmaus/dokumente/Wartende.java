package io.github.damaurer.wuehlmaus.dokumente;

import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Zählt Dokumente, für die noch Arbeit auf ein LLM wartet. Nur mit {@code Zugriff.alsDienst}. */
@Component
public class Wartende {

    private final JdbcClient jdbc;

    Wartende(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @return je Art von Auftrag die Zahl der Dokumente, die diese Person sehen darf. Ohne solche fehlt die Art */
    public Map<String, Long> aufDasLlm(UUID ich) {
        record Zeile(String art, long anzahl) {}
        return jdbc
                .sql("""
                        select a.art, count(distinct d.id) as anzahl
                          from auftrag a join dokument d on d.id = (a.angaben ->> 'dokument')::uuid
                         where a.braucht_llm and a.zustand in ('bereit', 'laeuft') and
                        """ + Dokumente.SICHTBAR + " group by a.art")
                .param("ich", ich)
                .query(Zeile.class)
                .list()
                .stream()
                .collect(Collectors.toMap(Zeile::art, Zeile::anzahl));
    }
}
