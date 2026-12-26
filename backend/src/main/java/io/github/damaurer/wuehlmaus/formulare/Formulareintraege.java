package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.formulare.Formulare.Formular;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldart;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Formularfeld;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Was eine Person selbst in ein Formular geschrieben hat, in der Tabelle {@code formulareintrag}. Die App ändert daran nie
 * etwas von sich aus. Es gelten die Rechte des Aufrufers.
 */
@Component
class Formulareintraege {

    private static final int ZEICHEN_HOECHSTENS = 2_000;

    private final JdbcClient jdbc;

    Formulareintraege(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Nummern der Felder und was darin stehen soll. Leer heißt, das Feld bleibt leer. */
    Map<Integer, String> zu(UUID ich, Formular formular) {
        Map<Integer, String> eintraege = new HashMap<>();
        jdbc.sql("select nr, wert from formulareintrag where dokument_id = ? and person_id = ? and sha256 = ?")
                .params(formular.dokument(), ich, summe(formular))
                .query(satz -> {
                    eintraege.put(satz.getInt("nr"), satz.getString("wert"));
                });
        return eintraege;
    }

    /**
     * @param wert {@code null}, damit wieder gilt, was die App vorschlägt
     * @throws Abgelehnt wenn der Wert in dieses Feld nicht geht
     */
    void setze(UUID ich, Formular formular, int nr, @Nullable String wert) {
        String passend = wert == null ? null : pruefe(feld(formular, nr), wert);
        if (passend == null) {
            jdbc.sql("""
                            delete from formulareintrag
                             where dokument_id = ? and person_id = ? and sha256 = ? and nr = ?
                            """).params(formular.dokument(), ich, summe(formular), nr).update();
            return;
        }
        jdbc.sql("""
                        insert into formulareintrag (dokument_id, person_id, sha256, nr, wert) values (?, ?, ?, ?, ?)
                        on conflict (dokument_id, person_id, sha256, nr) do update
                          set wert = excluded.wert, geaendert_am = now()
                        """)
                .params(formular.dokument(), ich, summe(formular), nr, passend)
                .update();
    }

    private static Formularfeld feld(Formular formular, int nr) {
        return formular.inhalt().felder().stream()
                .filter(feld -> feld.nr() == nr)
                .findFirst()
                .orElseThrow(NichtGefunden::new);
    }

    private static String pruefe(Formularfeld feld, String wert) {
        return switch (feld.art()) {
            case UNTERSCHRIFT -> throw abgelehnt(Text.von("formular.fehler.unterschrift"));
            case ANKREUZEN -> wert.isEmpty() ? "" : Formularinhalt.ANGEKREUZT;
            case AUSWAHL -> {
                if (!wert.isEmpty() && !feld.optionen().contains(wert)) {
                    throw abgelehnt(Text.von("formular.fehler.auswahl"));
                }
                yield wert;
            }
            case TEXT -> {
                String sauber = wert.replaceAll("\\R", "\n").replaceAll("[\\p{Cntrl}&&[^\n]]", " ");
                String eines = (feld.mehrzeilig() ? sauber : sauber.replace('\n', ' ')).strip();
                int hoechstens = feld.laenge() == null ? ZEICHEN_HOECHSTENS : feld.laenge();
                if (eines.length() > Math.min(hoechstens, ZEICHEN_HOECHSTENS)) {
                    throw abgelehnt(Text.von("formular.fehler.zuLang", "hoechstens", hoechstens));
                }
                yield eines;
            }
        };
    }

    /** Ob ein gespeicherter Eintrag noch in das Feld passt. */
    static boolean gilt(Formularfeld feld, String wert) {
        return feld.art() != Feldart.AUSWAHL
                || wert.isEmpty()
                || feld.optionen().contains(wert);
    }

    private static byte[] summe(Formular formular) {
        return HexFormat.of().parseHex(formular.datei().sha256());
    }

    private static Abgelehnt abgelehnt(Text text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, text);
    }
}
