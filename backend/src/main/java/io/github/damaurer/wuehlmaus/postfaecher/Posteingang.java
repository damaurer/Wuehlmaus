package io.github.damaurer.wuehlmaus.postfaecher;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Eingelesene E-Mails, auf die eine Person antworten kann: nur aus dem eigenen Postfach, solange es verbunden ist, und
 * nicht die, die sie selbst geschrieben hat.
 */
@Component
public class Posteingang {

    /**
     * @param postfach wo sie ankam. Nur von dort geht die Antwort hinaus
     * @param absender so, wie er in der Nachricht steht. Ob das stimmt, prüft niemand
     * @param adresse die des Absenders
     * @param empfaenger wohin die Antwort geht. Der Absender kann dafür eine andere Adresse nennen
     * @param text der Anfang. Fehlt, wenn ein Dokument daraus gelöscht ist
     * @param nachrichtId die Message-ID. Ohne sie erkennt kein Programm den Verlauf
     * @param verweise was in diesem Verlauf davor kam
     * @param dokumente die daraus entstanden sind, soweit die Person sie sieht
     */
    public record Empfangen(
            UUID id,
            UUID postfach,
            @Nullable String absender,
            @Nullable String adresse,
            String empfaenger,
            @Nullable String betreff,
            @Nullable Instant gesendetAm,
            @Nullable String text,
            @Nullable String nachrichtId,
            List<String> verweise,
            List<UUID> dokumente) {}

    private static final String ABFRAGE = """
            select e.id, e.postfach_id, e.absender, e.adresse, e.betreff, e.gesendet_am, i.text,
                   -- Vor V58 Eingelesenes hat keine Zeile in email_inhalt.
                   coalesce(i.nachricht_id, substring(e.nachricht_id from '^<[!-;=?-~]{1,250}>$')) as nachricht_id,
                   coalesce(i.antwort_an, e.adresse) as empfaenger, coalesce(i.verweise, '{}') as verweise,
                   array(select x.dokument_id from email_dokument x where x.email_id = e.id) as dokumente
              from email e join quelle q on q.id = e.postfach_id left join email_inhalt i on i.email_id = e.id
             where e.person_id = :ich and q.person_id = :ich and q.getrennt_am is null and e.ergebnis = 'aufgenommen'
               and coalesce(i.antwort_an, e.adresse) is not null and e.adresse is distinct from lower(q.name)
            """;

    private static final String NEUESTE_ZUERST = " order by e.gesendet_am desc nulls last, e.id desc limit 50";

    private final JdbcClient jdbc;

    Posteingang(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Empfangen> finde(UUID ich, UUID email) {
        return lies(jdbc.sql(ABFRAGE + " and e.id = :email").param("ich", ich).param("email", email)).stream()
                .findFirst();
    }

    /** Mit denen diese Dokumente kamen, neueste zuerst. */
    public List<Empfangen> zuDokumenten(UUID ich, Collection<UUID> dokumente) {
        return lies(jdbc.sql(ABFRAGE + """
                         and exists (select from email_dokument x where x.email_id = e.id
                                        and x.dokument_id = any (:dokumente))
                        """ + NEUESTE_ZUERST)
                .param("ich", ich)
                .param("dokumente", dokumente.toArray(UUID[]::new)));
    }

    /**
     * Neueste zuerst.
     *
     * @param woerter kommen alle in Absender, Betreff oder Titel, Absender und Kategorie der Dokumente
     *     daraus vor, auch als Teil eines Worts. Ohne sind
     *     es alle
     */
    public List<Empfangen> suche(UUID ich, List<String> woerter) {
        return lies(jdbc.sql(ABFRAGE + """
                         and not exists (
                           select from unnest(cast(:woerter as text[])) wort
                            where strpos(lower(concat_ws(' ', e.absender, e.adresse, e.betreff)), wort) = 0
                              and not exists (
                                select from email_dokument x join dokument d on d.id = x.dokument_id
                                  left join absender a on a.id = d.absender_id
                                  left join kategorie k on k.id = d.kategorie_id
                                 where x.email_id = e.id and strpos(lower(concat_ws(' ', d.titel, a.name, k.name)), wort) > 0))
                        """ + NEUESTE_ZUERST)
                .param("ich", ich)
                .param(
                        "woerter",
                        woerter.stream()
                                .map(wort -> wort.toLowerCase(Locale.GERMAN))
                                .toArray(String[]::new)));
    }

    private static List<Empfangen> lies(JdbcClient.StatementSpec abfrage) {
        return abfrage.query((satz, nr) -> {
                    var am = satz.getObject("gesendet_am", OffsetDateTime.class);
                    return new Empfangen(
                            satz.getObject("id", UUID.class),
                            satz.getObject("postfach_id", UUID.class),
                            satz.getString("absender"),
                            satz.getString("adresse"),
                            satz.getString("empfaenger"),
                            satz.getString("betreff"),
                            am == null ? null : am.toInstant(),
                            satz.getString("text"),
                            satz.getString("nachricht_id"),
                            List.of((String[]) satz.getArray("verweise").getArray()),
                            List.of((UUID[]) satz.getArray("dokumente").getArray()));
                })
                .list();
    }
}
