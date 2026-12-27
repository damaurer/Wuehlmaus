package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Chatvorrang;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Sagt dem Programm auf dem LLM-PC, ob dieser wach bleiben soll. Von selbst merkt ein PC nicht, dass sein LLM
 * gerade rechnet: Für seinen Energiesparplan zählt nur, ob jemand an Maus und Tastatur sitzt.
 */
@Component
class Wachhalten {

    private static final SecureRandom ZUFALL = new SecureRandom();

    private final Llm llm;
    private final Weckdienst weckdienst;
    private final Weckspeicher speicher;
    private final Auftraege auftraege;
    private final Chatvorrang vorrang;
    private final Clock uhr;

    /** Was vor einem Neustart des Backends war, weiß niemand mehr. Deshalb beginnt der Nachlauf mit ihm neu. */
    private Instant zuletztGebraucht;

    private @Nullable Instant gemeldet;

    Wachhalten(
            Llm llm,
            Weckdienst weckdienst,
            Weckspeicher speicher,
            Auftraege auftraege,
            Chatvorrang vorrang,
            Clock uhr) {
        this.llm = llm;
        this.weckdienst = weckdienst;
        this.speicher = speicher;
        this.auftraege = auftraege;
        this.vorrang = vorrang;
        this.uhr = uhr;
        zuletztGebraucht = uhr.instant();
        // Eine kurze Antwort kann zwischen zwei Fragen des Programms beginnen und enden.
        vorrang.beiEnde(this::vermerkeGebraucht);
    }

    /** @param schluessel womit sich das Programm ausweist */
    boolean gebraucht(@Nullable String schluessel) {
        String gueltig = Zugriff.alsDienst(speicher::programm).orElse(null);
        if (gueltig == null || schluessel == null || !gleich(gueltig, kennung(schluessel))) {
            throw new Abgelehnt(HttpStatus.UNAUTHORIZED, Text.von("llmPc.fehler.schluessel"));
        }
        if (arbeitet()) {
            vermerkeGebraucht();
        }
        Weckeinstellung einstellung = Zugriff.alsDienst(speicher::lies).orElse(null);
        synchronized (this) {
            Instant jetzt = uhr.instant();
            gemeldet = jetzt;
            return einstellung != null && jetzt.isBefore(zuletztGebraucht.plus(einstellung.nachlauf()));
        }
    }

    /** Wann das Programm zuletzt gefragt hat. */
    synchronized @Nullable Instant gemeldet() {
        return gemeldet;
    }

    synchronized void neuesProgramm() {
        gemeldet = null;
    }

    static String neuerSchluessel() {
        byte[] zufall = new byte[16];
        ZUFALL.nextBytes(zufall);
        return HexFormat.of().formatHex(zufall);
    }

    static String kennung(String schluessel) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256").digest(schluessel.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Antwortet das LLM nicht, obwohl der PC wach ist, soll wartende Arbeit ihn nicht für immer wach halten. */
    private boolean arbeitet() {
        return vorrang.gilt()
                || weckdienst.faehrtHoch()
                || llm.bereit() && Zugriff.alsDienst(auftraege::arbeitFuerDasLlm);
    }

    private synchronized void vermerkeGebraucht() {
        zuletztGebraucht = uhr.instant();
    }

    private static boolean gleich(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
