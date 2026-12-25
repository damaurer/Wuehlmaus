package io.github.damaurer.wuehlmaus.postfaecher;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.neuigkeiten.Neuigkeitenquelle;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Sagt einmal, dass die älteren E-Mails eines Postfachs gelesen sind und was daraus kam. Die Dokumente selbst stehen
 * nicht unter den neuen, es können Tausende sein.
 */
@Component
@Order(4)
class NachgeholtePostfaecher implements Neuigkeitenquelle {

    private record Fertig(String adresse, long dokumente, OffsetDateTime am) {}

    private final JdbcClient jdbc;

    NachgeholtePostfaecher(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String art() {
        return "aeltere_emails";
    }

    @Override
    public Optional<Meldung> meldung(UUID ich, Instant seit) {
        List<Fertig> fertige = jdbc.sql("select * from nachgeholte_postfaecher(?) order by am desc")
                .param(seit.atOffset(ZoneOffset.UTC))
                .query(Fertig.class)
                .list();
        if (fertige.isEmpty()) {
            return Optional.empty();
        }
        long dokumente = fertige.stream().mapToLong(Fertig::dokumente).sum();
        Text text = fertige.size() == 1
                ? Text.von("neuigkeit.aeltereEmails", "name", fertige.getFirst().adresse(), "anzahl", dokumente)
                : Text.von("neuigkeit.aeltereEmails.mehrere", "postfaecher", fertige.size(), "anzahl", dokumente);
        return Optional.of(new Meldung(text, "/quellen", fertige.getFirst().am().toInstant()));
    }
}
