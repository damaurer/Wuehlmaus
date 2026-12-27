package io.github.damaurer.wuehlmaus.websuche;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.websuche.Websucheinstellung.Anbieter;
import io.github.damaurer.wuehlmaus.zugaenge.Ausgang;
import io.github.damaurer.wuehlmaus.zugaenge.Geheimnis;
import io.github.damaurer.wuehlmaus.zugaenge.Lage;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Was der Verwalter an der Websuche einstellen kann. Wechselt selbst zu {@code Zugriff.alsDienst}. */
@Component
class Websucheinstellungen {

    private static final String NUR_VERWALTER = "hasRole('VERWALTER')";
    private static final String BEISPIEL = "http://websuche:8080";
    private static final int ADRESSE_HOECHSTENS = 500;
    private static final Pattern SCHLUESSEL = Pattern.compile("[\\x21-\\x7e]{1,1000}");

    /** Wie die Suchen der letzten 30 Tage ausgingen, die Probesuchen des Verwalters eingeschlossen. */
    record Verlaesslichkeit(int suchen, int mitTreffern, int ohneTreffer, int gescheitert) {}

    /**
     * @param anbieter fehlt, solange die Websuche nicht eingerichtet ist
     * @param adresse nur bei der eigenen Suche
     */
    record Websuchuebersicht(
            @Nullable Anbieter anbieter,
            @Nullable String adresse,
            boolean schluesselHinterlegt,
            Verlaesslichkeit verlaesslichkeit) {}

    private final Websuchspeicher speicher;
    private final Websuchergebnisse ergebnisse;
    private final Zugaenge zugaenge;
    private final Ausgang ausgang;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;

    Websucheinstellungen(
            Websuchspeicher speicher,
            Websuchergebnisse ergebnisse,
            Zugaenge zugaenge,
            Ausgang ausgang,
            JdbcClient jdbc,
            TransactionTemplate transaktion) {
        this.speicher = speicher;
        this.ergebnisse = ergebnisse;
        this.zugaenge = zugaenge;
        this.ausgang = ausgang;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
    }

    @PreAuthorize(NUR_VERWALTER)
    Websuchuebersicht uebersicht() {
        return Zugriff.alsDienst(() -> {
            Websucheinstellung einstellung = speicher.lies().orElse(null);
            return einstellung == null
                    ? new Websuchuebersicht(null, null, false, ergebnisse.verlaesslichkeit())
                    : new Websuchuebersicht(
                            einstellung.anbieter(),
                            einstellung.adresse() == null
                                    ? null
                                    : einstellung.adresse().toString(),
                            einstellung.zugang() != null,
                            ergebnisse.verlaesslichkeit());
        });
    }

    /**
     * Schickt noch nichts an den Suchdienst.
     *
     * @param schluessel ohne Angabe gilt der hinterlegte weiter
     * @param bestaetigt ohne das lehnt der Aufruf mit 409 ab, wenn der Suchdienst außerhalb des Heimnetzes steht
     */
    @PreAuthorize(NUR_VERWALTER)
    void speichere(
            UUID ich,
            @Nullable Anbieter anbieter,
            @Nullable String adresse,
            @Nullable String schluessel,
            boolean bestaetigt) {
        if (anbieter == null) {
            throw passtNicht(Text.von("websuche.fehler.anbieter"));
        }
        URI ziel = anbieter == Anbieter.SEARXNG ? bereinige(adresse) : null;
        String geheim = anbieter == Anbieter.SEARXNG || schluessel == null ? "" : schluessel.strip();
        if (!geheim.isEmpty() && !SCHLUESSEL.matcher(geheim).matches()) {
            throw passtNicht(Text.von("llm.fehler.schluesselZeichen"));
        }
        boolean ausserhalb = ziel == null || ausgang.lage(ziel.getHost()) != Lage.HEIMNETZ;
        if (ausserhalb && !bestaetigt) {
            throw new Abgelehnt(
                    HttpStatus.CONFLICT,
                    ziel == null
                            ? Text.von("websuche.fehler.ausserhalbBrave")
                            : Text.von("websuche.fehler.ausserhalb", "beispiel", BEISPIEL));
        }
        aendere(() -> {
            Websucheinstellung bisher = speicher.lies().orElse(null);
            UUID zugang = bisher == null ? null : bisher.zugang();
            if (ziel != null && zugang != null) {
                zugaenge.loesche(zugang);
                zugang = null;
            } else if (!geheim.isEmpty()) {
                zugang = hinterlege(zugang, new Geheimnis(geheim));
            } else if (ziel == null && zugang == null) {
                throw passtNicht(Text.von("websuche.fehler.schluesselFehlt"));
            }
            Websucheinstellung neu = new Websucheinstellung(anbieter, ziel, zugang, ausserhalb);
            speicher.schreibe(neu);
            protokolliere(ich, "websuche_eingestellt", neu);
        });
    }

    @PreAuthorize(NUR_VERWALTER)
    void entferne(UUID ich) {
        aendere(() -> {
            Websucheinstellung bisher = speicher.lies().orElseThrow(NichtGefunden::new);
            speicher.loesche();
            if (bisher.zugang() != null) {
                zugaenge.loesche(bisher.zugang());
            }
            protokolliere(ich, "websuche_entfernt", bisher);
        });
    }

    private void aendere(Runnable arbeit) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            speicher.sperre();
            arbeit.run();
            return null;
        }));
        ausgang.aktualisiere();
    }

    private UUID hinterlege(@Nullable UUID zugang, Geheimnis geheimnis) {
        try {
            if (zugang == null) {
                return zugaenge.speichere(geheimnis);
            }
            zugaenge.ersetze(zugang, geheimnis);
            return zugang;
        } catch (IllegalStateException e) {
            throw new Abgelehnt(HttpStatus.SERVICE_UNAVAILABLE, Text.von("llm.fehler.ohneHauptschluessel"));
        }
    }

    private void protokolliere(UUID ich, String art, Websucheinstellung einstellung) {
        jdbc.sql("""
                        insert into protokoll (person_id, art, nachher)
                        values (?, ?, jsonb_build_object('anbieter', ?::text, 'adresse', ?::text))
                        """)
                .params(
                        ich,
                        art,
                        einstellung.anbieter().gespeichert(),
                        speicher.adresse(einstellung).toString())
                .update();
    }

    /** {@code 192.168.178.20:8080} genügt, und die Adresse der Suchseite geht auch. */
    static URI bereinige(@Nullable String eingabe) {
        String text = eingabe == null ? "" : eingabe.strip();
        if (text.isEmpty() || text.length() > ADRESSE_HOECHSTENS) {
            throw adresseUngueltig();
        }
        try {
            URI uri = new URI(text.contains("://") ? text : "http://" + text);
            String art = uri.getScheme().toLowerCase(Locale.ROOT);
            if (uri.getHost() == null
                    || !(art.equals("http") || art.equals("https"))
                    || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null) {
                throw adresseUngueltig();
            }
            String pfad = uri.getPath().replaceFirst("(?:/search)?/*$", "");
            return new URI(art, null, uri.getHost().toLowerCase(Locale.ROOT), uri.getPort(), pfad, null, null);
        } catch (URISyntaxException e) {
            throw adresseUngueltig();
        }
    }

    private static Abgelehnt adresseUngueltig() {
        return passtNicht(Text.von("llm.fehler.adresseUngueltig", "beispiel", BEISPIEL));
    }

    private static Abgelehnt passtNicht(Text text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, text);
    }
}
