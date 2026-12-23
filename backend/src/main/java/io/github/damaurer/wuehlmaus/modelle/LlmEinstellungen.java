package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.modelle.Einstellung.Schritt;
import io.github.damaurer.wuehlmaus.modelle.Llm.Stand;
import io.github.damaurer.wuehlmaus.modelle.Llm.Zustand;
import io.github.damaurer.wuehlmaus.zugaenge.Ausgang;
import io.github.damaurer.wuehlmaus.zugaenge.Geheimnis;
import io.github.damaurer.wuehlmaus.zugaenge.Lage;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Was der Verwalter am LLM einstellen kann. Wechselt selbst zu {@code Zugriff.alsDienst}. */
@Component
public class LlmEinstellungen {

    private static final String NUR_VERWALTER = "hasRole('VERWALTER')";
    private static final int ADRESSE_HOECHSTENS = 500;
    private static final int MODELL_HOECHSTENS = 200;
    private static final Pattern SCHLUESSEL = Pattern.compile("[\\x21-\\x7e]{1,1000}");

    /** @param problem was dagegen spricht, das LLM zu benutzen, und was zu prüfen ist */
    record Uebersicht(
            Zustand zustand,
            @Nullable String problem,
            @Nullable Angaben angaben,
            boolean testLaeuft,
            @Nullable Instant getestetAm,
            List<Schritt> schritte) {}

    /** Der Schlüssel selbst verlässt das Backend nur in Richtung des LLM. */
    record Angaben(String adresse, String modell, boolean schluesselHinterlegt, boolean ausserhalbBestaetigt) {}

    private final Speicher speicher;
    private final Llm llm;
    private final Zugaenge zugaenge;
    private final Ausgang ausgang;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;

    LlmEinstellungen(
            Speicher speicher,
            Llm llm,
            Zugaenge zugaenge,
            Ausgang ausgang,
            JdbcClient jdbc,
            TransactionTemplate transaktion) {
        this.speicher = speicher;
        this.llm = llm;
        this.zugaenge = zugaenge;
        this.ausgang = ausgang;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
    }

    @PreAuthorize(NUR_VERWALTER)
    Uebersicht uebersicht() {
        Stand stand = llm.stand();
        Einstellung einstellung = stand.einstellung() != null
                ? stand.einstellung()
                : Zugriff.alsDienst(speicher::lies).orElse(null);
        if (einstellung == null) {
            return new Uebersicht(Zustand.NICHT_EINGESTELLT, null, null, false, null, List.of());
        }
        Angaben angaben = new Angaben(
                einstellung.adresse().toString(),
                einstellung.modell(),
                einstellung.zugang() != null,
                einstellung.ausserhalbBestaetigt());
        if (stand.laufend() != null) {
            return new Uebersicht(stand.zustand(), stand.problem(), angaben, true, null, stand.laufend());
        }
        var test = einstellung.test();
        return new Uebersicht(
                stand.zustand(),
                stand.problem(),
                angaben,
                false,
                test == null ? null : test.am(),
                test == null ? List.of() : test.schritte());
    }

    /**
     * Speichert und testet das LLM. Ob es erreichbar ist, spielt beim Speichern keine Rolle.
     *
     * <p>Liegt die Adresse nicht im Heimnetz, lehnt der Aufruf mit 409 ab, bis {@code
     * ausserhalbBestaetigt} gesetzt ist.
     *
     * @param schluessel ohne Angabe gilt der hinterlegte weiter, aber nur für denselben Server
     */
    @PreAuthorize(NUR_VERWALTER)
    public void speichere(
            UUID ich,
            @Nullable String adresse,
            @Nullable String modell,
            @Nullable String schluessel,
            boolean ausserhalbBestaetigt) {
        URI ziel = bereinige(adresse);
        String name = modell == null ? "" : modell.strip();
        if (name.isEmpty() || name.length() > MODELL_HOECHSTENS) {
            throw passtNicht("Der Modellname braucht 1 bis " + MODELL_HOECHSTENS + " Zeichen.");
        }
        String geheim = schluessel == null ? "" : schluessel.strip();
        if (!geheim.isEmpty() && !SCHLUESSEL.matcher(geheim).matches()) {
            throw passtNicht("Der Schlüssel darf nur Buchstaben, Ziffern und Satzzeichen ohne Leerzeichen enthalten.");
        }
        Lage lage = ausgang.lage(ziel.getHost());
        if (lage != Lage.HEIMNETZ && !ausserhalbBestaetigt) {
            throw ausserhalb(lage, ziel);
        }
        aendere(() -> {
            Einstellung bisher = speicher.lies().orElse(null);
            UUID zugang = bisher == null ? null : bisher.zugang();
            if (!geheim.isEmpty()) {
                zugang = hinterlege(zugang, new Geheimnis(geheim));
            } else if (zugang != null && !gleicherServer(bisher.adresse(), ziel)) {
                zugaenge.loesche(zugang);
                zugang = null;
            }
            Einstellung neu = new Einstellung(ziel, name, zugang, lage != Lage.HEIMNETZ, null);
            speicher.schreibe(neu);
            protokolliere(ich, "llm_eingestellt", neu);
        });
    }

    @PreAuthorize(NUR_VERWALTER)
    public void entferne(UUID ich) {
        aendere(() -> {
            Einstellung bisher = speicher.lies().orElseThrow(NichtGefunden::new);
            speicher.loesche();
            if (bisher.zugang() != null) {
                zugaenge.loesche(bisher.zugang());
            }
            protokolliere(ich, "llm_entfernt", bisher);
        });
    }

    /** Startet den Verbindungstest. Ergebnisse stehen nach und nach in {@link #uebersicht()}. */
    @PreAuthorize(NUR_VERWALTER)
    public void teste() {
        llm.teste();
    }

    private void aendere(Runnable arbeit) {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            speicher.sperre();
            arbeit.run();
            return null;
        }));
        ausgang.aktualisiere();
        llm.neuEingestellt();
    }

    private UUID hinterlege(@Nullable UUID zugang, Geheimnis geheimnis) {
        try {
            if (zugang == null) {
                return zugaenge.speichere(geheimnis);
            }
            zugaenge.ersetze(zugang, geheimnis);
            return zugang;
        } catch (IllegalStateException e) {
            throw new Abgelehnt(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Schlüssel nicht gespeichert",
                    "Ohne Hauptschlüssel lässt sich kein Schlüssel speichern. Unter „Zustand“ steht, was zu tun ist.");
        }
    }

    private void protokolliere(UUID ich, String art, Einstellung einstellung) {
        jdbc.sql("""
                        insert into protokoll (person_id, art, nachher)
                        values (?, ?, jsonb_build_object('adresse', ?::text, 'modell', ?::text, 'ausserhalb', ?::boolean))
                        """)
                .params(
                        ich,
                        art,
                        einstellung.adresse().toString(),
                        einstellung.modell(),
                        einstellung.ausserhalbBestaetigt())
                .update();
    }

    /** Ergänzt, was in der Praxis gern fehlt: {@code 192.168.178.20:11434} genügt. */
    static URI bereinige(@Nullable String eingabe) {
        String text = eingabe == null ? "" : eingabe.strip();
        if (text.isEmpty() || text.length() > ADRESSE_HOECHSTENS) {
            throw passtNicht("Die Adresse braucht 1 bis " + ADRESSE_HOECHSTENS + " Zeichen.");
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
            String pfad = uri.getPath().replaceFirst("/+$", "").replaceFirst("/chat/completions$", "");
            return new URI(
                    art,
                    null,
                    uri.getHost().toLowerCase(Locale.ROOT),
                    uri.getPort(),
                    pfad.isEmpty() ? "/v1" : pfad,
                    null,
                    null);
        } catch (URISyntaxException e) {
            throw adresseUngueltig();
        }
    }

    private static boolean gleicherServer(URI eine, URI andere) {
        return eine.getScheme().equals(andere.getScheme())
                && eine.getRawAuthority().equals(andere.getRawAuthority());
    }

    private static Abgelehnt adresseUngueltig() {
        return passtNicht("Die Adresse sieht zum Beispiel so aus: http://192.168.178.20:11434");
    }

    private static Abgelehnt passtNicht(String text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, "Angabe passt nicht", text);
    }

    private static Abgelehnt ausserhalb(Lage lage, URI ziel) {
        String text = lage == Lage.UNBEKANNT
                ? "Ob diese Adresse in deinem Heimnetz liegt, lässt sich nicht feststellen, denn der Name ist nicht"
                        + " bekannt. Liegt sie außerhalb, gehen Textstellen aus deinen Dokumenten dorthin."
                : "Diese Adresse liegt außerhalb deines Heimnetzes. Textstellen aus deinen Dokumenten und deine"
                        + " Fragen gehen dann dorthin, auch Sensibles wie eine Steuernummer.";
        return new Abgelehnt(
                HttpStatus.CONFLICT,
                "Außerhalb des Heimnetzes",
                ziel.getScheme().equals("http") ? text + " Mit http sind sie unterwegs nicht verschlüsselt." : text);
    }
}
