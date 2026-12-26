package io.github.damaurer.wuehlmaus.zugaenge;

import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.zugaenge.Hauptschluessel.Unbrauchbar;
import io.github.damaurer.wuehlmaus.zugaenge.Hauptschluessel.Verschluesselt;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.AEADBadTagException;
import javax.crypto.SecretKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Die einzige Stelle, die Passwörter und Schlüssel für fremde Dienste speichert und herausgibt.
 *
 * <p>Andere Tabellen merken sich nur die Id. Nur mit {@code Zugriff.alsDienst}: Die Personenrolle hat
 * keine Rechte an der Tabelle. Fehlt der Hauptschlüssel, läuft die Anwendung weiter, nur Speichern
 * und Lesen werden mit {@link IllegalStateException} abgelehnt. {@link #hinweis()} sagt dann, was zu
 * tun ist.
 */
@Component
public class Zugaenge implements SmartInitializingSingleton {

    private static final Logger LOG = LoggerFactory.getLogger(Zugaenge.class);

    /** Was gegen {@link #hinweis()} hilft. */
    public enum Abhilfe {
        /** Es gibt noch keine Schlüsseldatei und nichts, was ein neuer Schlüssel unlesbar machte. */
        ANLEGEN,
        /** Die Datei ist da, das Backend darf sie nur nicht lesen. */
        RECHTE,
        VON_HAND
    }

    private record Zeile(UUID id, Verschluesselt wert) {}

    private final JdbcClient jdbc;
    private final Path datei;
    private final Set<UUID> unlesbar = ConcurrentHashMap.newKeySet();

    private volatile Hauptschluessel schluessel;
    private volatile Text problem;
    private volatile Abhilfe abhilfe = Abhilfe.VON_HAND;

    Zugaenge(JdbcClient jdbc, @Value("${wuehlmaus.hauptschluessel}") Path datei) {
        this.jdbc = jdbc;
        this.datei = datei;
    }

    /** Liest den Hauptschlüssel und stellt alles auf dessen neueste Version um, bevor Anfragen kommen. */
    @Override
    public void afterSingletonsInstantiated() {
        Zugriff.alsDienst(() -> {
            List<Zeile> zeilen = jdbc.sql("select id, geheimnis, nonce, schluessel_version from zugang")
                    .query((satz, nummer) -> new Zeile(
                            satz.getObject("id", UUID.class),
                            new Verschluesselt(
                                    satz.getBytes("geheimnis"),
                                    satz.getBytes("nonce"),
                                    satz.getInt("schluessel_version"))))
                    .list();
            try {
                schluessel = Hauptschluessel.lies(datei);
                stelleUm(zeilen);
            } catch (Unbrauchbar e) {
                abhilfe = abhilfe(e, !zeilen.isEmpty());
                problem = e.text().dann(anleitung(e));
            }
            return null;
        });
        hinweis().ifPresent(text -> LOG.warn("Zugangsdaten sind nicht oder nicht alle zu gebrauchen: {}", text));
    }

    /** Was mit dem Hauptschlüssel nicht stimmt und was dagegen hilft, ohne geheime Werte. */
    public Optional<Text> hinweis() {
        if (problem != null) {
            return Optional.of(problem);
        }
        return unlesbar.isEmpty()
                ? Optional.empty()
                : Optional.of(Text.von("zugang.unlesbar", "anzahl", unlesbar.size()));
    }

    /** Gilt nur, solange es einen {@link #hinweis()} gibt. */
    public Abhilfe abhilfe() {
        return abhilfe;
    }

    public UUID speichere(Geheimnis geheimnis) {
        Hauptschluessel aktuell = schluessel();
        UUID id = jdbc.sql("select uuidv7()").query(UUID.class).single();
        Verschluesselt wert = aktuell.verschluessele(id, geheimnis);
        jdbc.sql("insert into zugang (id, geheimnis, nonce, schluessel_version) values (?, ?, ?, ?)")
                .params(id, wert.geheimnis(), wert.nonce(), wert.schluesselVersion())
                .update();
        return id;
    }

    /** Geht auch, wenn sich das bisherige Geheimnis nicht mehr lesen lässt. */
    public void ersetze(UUID id, Geheimnis geheimnis) {
        Verschluesselt wert = schluessel().verschluessele(id, geheimnis);
        int geaendert = jdbc.sql("update zugang set geheimnis = ?, nonce = ?, schluessel_version = ? where id = ?")
                .params(wert.geheimnis(), wert.nonce(), wert.schluesselVersion(), id)
                .update();
        if (geaendert == 0) {
            throw new NichtGefunden();
        }
        unlesbar.remove(id);
    }

    /** Ob {@link #lies} gelingen kann. Geht mit jeder Rolle. */
    public boolean lesbar(UUID id) {
        return schluessel != null && !unlesbar.contains(id);
    }

    /**
     * Zugangsdaten nur für den Aufruf des fremden Dienstes, nie für die Oberfläche. Eine Unterschrift bekommt nur die Person,
     * der sie gehört.
     */
    public Geheimnis lies(UUID id) {
        Hauptschluessel aktuell = schluessel();
        Verschluesselt wert = jdbc.sql("select geheimnis, nonce, schluessel_version from zugang where id = ?")
                .param(id)
                .query((satz, nummer) -> new Verschluesselt(
                        satz.getBytes("geheimnis"), satz.getBytes("nonce"), satz.getInt("schluessel_version")))
                .optional()
                .orElseThrow(NichtGefunden::new);
        try {
            return aktuell.entschluessele(id, wert);
        } catch (AEADBadTagException e) {
            throw new IllegalStateException("Das Geheimnis passt nicht zum Hauptschlüssel.", e);
        }
    }

    public void loesche(UUID id) {
        jdbc.sql("delete from zugang where id = ?").param(id).update();
        unlesbar.remove(id);
    }

    /**
     * Ein Schlüssel für etwas anderes als Zugangsdaten, etwa die Sicherung. Er entsteht aus der neuesten Version des
     * Hauptschlüssels und ist für denselben Zweck immer gleich.
     *
     * @return leer, wenn der Hauptschlüssel fehlt oder unbrauchbar ist
     */
    public Optional<SecretKey> ableitung(String zweck) {
        return Optional.ofNullable(schluessel).map(aktuell -> aktuell.ableitung(zweck));
    }

    /**
     * Wie {@link #ableitung(String)}, für jede Version des Hauptschlüssels eine, die neueste zuerst. Nur für Befehle am
     * Gerät, die ohne die Anwendung laufen.
     *
     * @return leer, wenn die Datei fehlt oder unbrauchbar ist
     */
    public static List<SecretKey> ableitungen(Path datei, String zweck) {
        try {
            return Hauptschluessel.lies(datei).ableitungen(zweck);
        } catch (Unbrauchbar e) {
            return List.of();
        }
    }

    private Hauptschluessel schluessel() {
        if (schluessel == null) {
            throw new IllegalStateException("Der Hauptschlüssel fehlt oder ist unbrauchbar.");
        }
        return schluessel;
    }

    private void stelleUm(List<Zeile> zeilen) {
        int umgestellt = 0;
        for (Zeile zeile : zeilen) {
            if (!schluessel.passtZu(zeile.id(), zeile.wert())) {
                unlesbar.add(zeile.id());
            } else if (zeile.wert().schluesselVersion() != schluessel.aktuelleVersion()) {
                ersetze(zeile.id(), lies(zeile.id()));
                umgestellt++;
            }
        }
        if (umgestellt > 0) {
            LOG.info("Zugangsdaten auf Hauptschlüssel {} umgestellt: {}", schluessel.aktuelleVersion(), umgestellt);
        }
    }

    private static Abhilfe abhilfe(Unbrauchbar fehler, boolean schonZugangsdaten) {
        if (fehler.fehlt() && !schonZugangsdaten) {
            return Abhilfe.ANLEGEN;
        }
        return fehler.verweigert() ? Abhilfe.RECHTE : Abhilfe.VON_HAND;
    }

    private Text anleitung(Unbrauchbar fehler) {
        if (!fehler.fehlt()) {
            return Text.von("zugang.abhilfe.pruefen");
        }
        return abhilfe != Abhilfe.ANLEGEN
                ? Text.von("zugang.abhilfe.zurueckspielen")
                : Text.von("zugang.abhilfe.anlegen");
    }
}
