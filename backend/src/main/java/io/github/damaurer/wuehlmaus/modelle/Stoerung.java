package io.github.damaurer.wuehlmaus.modelle;

import com.openai.errors.OpenAIInvalidDataException;
import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIServiceException;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.zugaenge.Ausgang;
import java.io.InterruptedIOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.OptionalInt;
import java.util.function.Predicate;
import java.util.stream.Stream;
import javax.net.ssl.SSLException;

/** Macht aus einem gescheiterten Aufruf einen Satz, der sagt, was zu prüfen ist. */
final class Stoerung {

    private Stoerung() {}

    static OptionalInt status(Throwable fehler) {
        return fehler instanceof OpenAIServiceException antwort
                ? OptionalInt.of(antwort.statusCode())
                : OptionalInt.empty();
    }

    /** Die Verbindung kam nicht zustande oder riss ab, der Server hat nichts geantwortet. */
    static boolean ohneAntwort(Throwable fehler) {
        return fehler instanceof OpenAIIoException;
    }

    /** Der Server hat geantwortet, aber mit einem Fehler oder mit etwas Unverständlichem. */
    static boolean vomServer(Throwable fehler) {
        return fehler instanceof OpenAIServiceException || fehler instanceof OpenAIInvalidDataException;
    }

    /**
     * So sieht es aus, wenn der Rechner schläft: Niemand meldet sich, oder sein Name ist unbekannt. Weist jemand die
     * Verbindung ab, ist er wach, und nur das LLM läuft nicht.
     */
    static boolean schweigt(Throwable fehler) {
        return ohneAntwort(fehler)
                && !steckt(fehler, f -> Ausgang.abgelehnt(f) || Ausgang.abgewiesen(f) || f instanceof SSLException);
    }

    static Text text(Throwable fehler, URI adresse) {
        if (status(fehler).isPresent()) {
            return zuStatus(status(fehler).getAsInt());
        }
        if (fehler instanceof OpenAIInvalidDataException) {
            return Text.von("llm.stoerung.keinLlm");
        }
        if (steckt(fehler, Ausgang::abgelehnt)) {
            return Text.von("llm.stoerung.nichtErlaubt");
        }
        if (steckt(fehler, f -> f instanceof UnknownHostException || Ausgang.unbekannt(f))) {
            return Text.von("llm.stoerung.nameUnbekannt");
        }
        if (steckt(fehler, SSLException.class::isInstance)) {
            return Text.von("llm.stoerung.verschluesselung");
        }
        if (steckt(fehler, InterruptedIOException.class::isInstance)) {
            return Text.von("llm.stoerung.zuLangsam");
        }
        if (ohneAntwort(fehler)) {
            Text text = Text.von("llm.stoerung.nichtErreichbar");
            return selbst(adresse) ? text.dann(Text.von("llm.stoerung.selbst", "rechner", adresse.getHost())) : text;
        }
        return Text.von("llm.stoerung.unerwartet");
    }

    private static Text zuStatus(int status) {
        return switch (status) {
            case 401, 403 -> Text.von("llm.stoerung.schluessel");
            case 404 -> Text.von("llm.stoerung.modellUnbekannt");
            case 429 -> Text.von("llm.stoerung.kontingent");
            case 503 -> Text.von("llm.stoerung.laedtNoch");
            default -> Text.von("llm.stoerung.fehler", "status", Integer.toString(status));
        };
    }

    /** Zeigt auf das Gerät selbst, im Betrieb also in einen Container der Wühlmaus. */
    private static boolean selbst(URI adresse) {
        try {
            return InetAddress.getByName(adresse.getHost()).isLoopbackAddress();
        } catch (UnknownHostException e) {
            return false;
        }
    }

    private static boolean steckt(Throwable fehler, Predicate<Throwable> art) {
        return Stream.iterate(fehler, f -> f != null, Throwable::getCause).anyMatch(art);
    }
}
