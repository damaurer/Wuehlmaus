package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Protokoll.Aenderung;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Nichts;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Notizstand;
import io.github.damaurer.wuehlmaus.dokumente.Verschieben.Besitz;
import java.text.Normalizer;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Notizen: Wissen, zu dem es keine Datei gibt. Eine Notiz ist ein Dokument mit einer Zeile in {@code notiz}. Wem sie
 * gehört, wer sie sieht und wie sie gefunden wird, regelt deshalb dasselbe wie bei allen Dokumenten.
 *
 * <p>Ändern darf sie, wer sie sieht. Löschen darf nur, wem sie gehört oder wer sie geschrieben hat. Gelöschte sieht
 * niemand mehr, die Person selbst kann sie noch 30 Tage zurückholen.
 */
@Component
public class Notizen {

    /** Steht auch in V42__notiz.sql. */
    static final int HOECHSTENS = 4000;

    private static final int TITEL_HOECHSTENS = 80;

    private static final String KATEGORIE = "Sonstiges";

    private record Stand(String text, boolean titelVonHand) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Dokumente dokumente;
    private final Kategorien kategorien;
    private final Ordnerschema schema;
    private final Zuordnungen zuordnungen;
    private final Protokoll protokoll;
    private final ApplicationEventPublisher ereignisse;

    Notizen(
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Dokumente dokumente,
            Kategorien kategorien,
            Ordnerschema schema,
            Zuordnungen zuordnungen,
            Protokoll protokoll,
            ApplicationEventPublisher ereignisse) {
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.dokumente = dokumente;
        this.kategorien = kategorien;
        this.schema = schema;
        this.zuordnungen = zuordnungen;
        this.protokoll = protokoll;
        this.ereignisse = ereignisse;
    }

    /** @return die Nummer der neuen Notiz */
    public long legeAn(UUID ich, @Nullable String text, Besitz besitz) {
        UUID id = UUID.randomUUID();
        String geprueft = pruefe(text);
        return Zugriff.alsDienst(() -> transaktion.execute(status -> legeAn(ich, id, geprueft, besitz)));
    }

    /**
     * @param bisher so stand sie da, als die Person zu schreiben begann. Lautet sie inzwischen anders, bleibt sie so
     */
    public void aendere(UUID ich, long nummer, @Nullable String bisher, @Nullable String text) {
        UUID notiz = finde(ich, nummer).id();
        String neu = pruefe(text);
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            aendere(ich, notiz, bisher == null ? "" : bisher, neu, null);
            return null;
        }));
    }

    public void loesche(UUID ich, long nummer) {
        UUID notiz = finde(ich, nummer).id();
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            loesche(ich, notiz, null);
            return null;
        }));
    }

    /** Holt zurück, was die Person selbst gelöscht hat. Alles andere Gelöschte gibt es für sie nicht. */
    public void stelleWiederHer(UUID ich, long nummer) {
        Optional<UUID> geloescht =
                Zugriff.alsDienst(() -> jdbc.sql("select id from dokument where nummer = ? and geloescht_von = ?")
                        .params(nummer, ich)
                        .query(UUID.class)
                        .optional());
        if (geloescht.isEmpty()) {
            dokumente.finde(ich, nummer);
            throw nichtGeloescht();
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            stelleWiederHer(ich, geloescht.get());
            return null;
        }));
    }

    /** Wirft {@link Abgelehnt}, wenn es ein Dokument mit Datei ist. */
    private Dokument finde(UUID ich, long nummer) {
        Dokument dokument = dokumente.finde(ich, nummer);
        if (dokument.notiz() == null) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("notiz.fehler.keineNotiz"));
        }
        return dokument;
    }

    // Ab hier läuft alles in einer Transaktion mit Zugriff.alsDienst und prüft die Rechte selbst.

    @Transactional(propagation = Propagation.MANDATORY)
    long legeAn(UUID ich, UUID id, String text, Besitz besitz) {
        UUID person = besitz.person();
        if (person != null
                && !jdbc.sql("select exists (select from person where id = ?)")
                        .param(person)
                        .query(Boolean.class)
                        .single()) {
            throw new NichtGefunden();
        }
        UUID kategorie = kategorien.finde(KATEGORIE).orElseThrow();
        // Erst der Ordner, dann das Dokument, sonst können sich zwei Vorgänge gegenseitig blockieren.
        UUID ordner = schema.ordner(person, kategorie, null);
        long nummer = jdbc.sql("insert into dokument (id, titel, eingeliefert_von) values (?, ?, ?) returning nummer")
                .params(id, titel(text), ich)
                .query(Long.class)
                .single();
        jdbc.sql("insert into notiz (dokument_id, text) values (?, ?)")
                .params(id, text)
                .update();
        zuordnungen.speichereOrt(
                ich, id, ordner, person == null ? List.of() : List.of(person), person == null, kategorie, null);
        // Damit gibt es etwas, wohin sich ein späteres Verschieben zurücknehmen lässt.
        jdbc.sql("""
                        insert into zuordnung (dokument_id, ordner_id, zustand, unsicher, teilweise_gelesen, gruende,
                                               von_hand, person_id, entschieden_am)
                        values (?, ?, 'bestaetigt', false, false, '[]', true, ?, now())
                        """).params(id, ordner, ich).update();
        if (dokumente.finde(ich, List.of(id)).isEmpty()) {
            // Der Ordner der anderen Person ist beschränkt.
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("notiz.fehler.nichtSichtbar"));
        }
        protokolliere(ich, Verlaufsarten.NOTIZ_ANGELEGT, id);
        ereignisse.publishEvent(new NotizGespeichert(id, text));
        return nummer;
    }

    /** @param nimmtZurueck Eintrag im Protokoll, {@code null}, wenn es nicht darum geht, etwas zurückzunehmen */
    @Transactional(propagation = Propagation.MANDATORY)
    void aendere(UUID ich, UUID notiz, String bisher, String neu, @Nullable UUID nimmtZurueck) {
        Stand stand = sperre(ich, notiz);
        if (!stand.text().equals(bisher)) {
            throw inzwischenGeaendert();
        }
        if (stand.text().equals(neu)) {
            return;
        }
        jdbc.sql("update notiz set text = ? where dokument_id = ?")
                .params(neu, notiz)
                .update();
        if (!stand.titelVonHand()) {
            jdbc.sql("update dokument set titel = ? where id = ?")
                    .params(titel(neu), notiz)
                    .update();
        }
        protokoll.schreibe(new Aenderung(
                ich,
                Verlaufsarten.NOTIZ_GEAENDERT,
                notiz,
                null,
                new Notizstand(bisher),
                new Notizstand(neu),
                nimmtZurueck));
        ereignisse.publishEvent(new NotizGespeichert(notiz, neu));
    }

    /** @param text so muss sie noch lauten, {@code null}, wenn es darauf nicht ankommt */
    @Transactional(propagation = Propagation.MANDATORY)
    void loesche(UUID ich, UUID notiz, @Nullable String text) {
        Stand stand = sperre(ich, notiz);
        if (text != null && !text.equals(stand.text())) {
            throw inzwischenGeaendert();
        }
        if (!darfLoeschen(ich, notiz)) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("notiz.fehler.fremde"));
        }
        protokolliere(ich, Verlaufsarten.NOTIZ_GELOESCHT, notiz);
        jdbc.sql("update dokument set geloescht_am = now(), geloescht_von = ? where id = ?")
                .params(ich, notiz)
                .update();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void stelleWiederHer(UUID ich, UUID notiz) {
        int zurueck = jdbc.sql("""
                        update dokument set geloescht_am = null, geloescht_von = null
                         where id = ? and geloescht_von = ?
                        """).params(notiz, ich).update();
        if (zurueck == 0) {
            throw nichtGeloescht();
        }
        protokolliere(ich, Verlaufsarten.NOTIZ_WIEDERHERGESTELLT, notiz);
    }

    boolean darfLoeschen(UUID ich, UUID notiz) {
        return jdbc.sql("""
                        select d.gemeinsam or d.eingeliefert_von = :ich or exists (
                                 select from dokument_besitzer b where b.dokument_id = d.id and b.person_id = :ich)
                          from dokument d where d.id = :notiz
                        """)
                .param("ich", ich)
                .param("notiz", notiz)
                .query(Boolean.class)
                .single();
    }

    boolean lautetNoch(UUID notiz, String text) {
        return jdbc.sql("select exists (select from notiz where dokument_id = ? and text = ?)")
                .params(notiz, text)
                .query(Boolean.class)
                .single();
    }

    private Stand sperre(UUID ich, UUID notiz) {
        return jdbc.sql("""
                        select n.text, d.titel_von_hand from dokument d join notiz n on n.dokument_id = d.id
                         where d.id = :notiz and
                        """ + Dokumente.SICHTBAR + " for no key update of d")
                .param("notiz", notiz)
                .param("ich", ich)
                .query(Stand.class)
                .optional()
                .orElseThrow(NichtGefunden::new);
    }

    private void protokolliere(UUID ich, String art, UUID notiz) {
        protokoll.schreibe(new Aenderung(ich, art, notiz, null, null, new Nichts(), null));
    }

    private static Abgelehnt inzwischenGeaendert() {
        return new Abgelehnt(HttpStatus.CONFLICT, Text.von("notiz.fehler.inzwischenGeaendert"));
    }

    private static Abgelehnt nichtGeloescht() {
        return new Abgelehnt(HttpStatus.CONFLICT, Text.von("notiz.fehler.nichtGeloescht"));
    }

    /** Der Text ohne Steuerzeichen und ohne Leerraum an den Enden, Absätze bleiben. */
    static String pruefe(@Nullable String eingabe) {
        String text = eingabe == null
                ? ""
                : Normalizer.normalize(eingabe, Normalizer.Form.NFC)
                        .replace("\r\n", "\n")
                        .replaceAll("[\\p{Cntrl}&&[^\n\t]]", " ")
                        .strip();
        if (text.isEmpty() || text.codePointCount(0, text.length()) > HOECHSTENS) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("notiz.fehler.laenge", "hoechstens", HOECHSTENS));
        }
        return text;
    }

    /** Die erste Zeile, gekürzt an einem Wortende. */
    static String titel(String text) {
        String zeile =
                text.lines().findFirst().orElseThrow().replaceAll("\\s+", " ").strip();
        if (zeile.length() <= TITEL_HOECHSTENS) {
            return zeile.replaceAll("(?<=[^.])\\.$", "");
        }
        int ende = zeile.lastIndexOf(' ', TITEL_HOECHSTENS);
        if (ende < TITEL_HOECHSTENS / 2) {
            ende = zeile.offsetByCodePoints(0, zeile.codePointCount(0, TITEL_HOECHSTENS));
        }
        return zeile.substring(0, ende).replaceAll("[ ,;:.–-]+$", "") + " …";
    }
}
