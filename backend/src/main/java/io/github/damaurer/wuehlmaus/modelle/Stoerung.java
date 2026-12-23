package io.github.damaurer.wuehlmaus.modelle;

import com.openai.errors.OpenAIInvalidDataException;
import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIServiceException;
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

    static String text(Throwable fehler, URI adresse) {
        if (status(fehler).isPresent()) {
            return zuStatus(status(fehler).getAsInt());
        }
        if (fehler instanceof OpenAIInvalidDataException) {
            return "Unter der Adresse antwortet etwas, aber kein LLM mit OpenAI-kompatibler Schnittstelle.";
        }
        if (steckt(fehler, Ausgang::abgelehnt)) {
            return "Der Weg zum LLM führt zu einem Ziel, das nicht erlaubt ist. Entweder liegt die Adresse inzwischen"
                    + " außerhalb des Heimnetzes, oder der Server leitet auf einen anderen weiter. Dorthin wurde"
                    + " nichts geschickt. Prüfe die Adresse und speichere sie neu.";
        }
        if (steckt(fehler, f -> f instanceof UnknownHostException || Ausgang.unbekannt(f))) {
            return "Der Name in der Adresse ist nicht bekannt. Nimm die IP-Adresse des Geräts.";
        }
        if (steckt(fehler, SSLException.class::isInstance)) {
            return "Die verschlüsselte Verbindung kommt nicht zustande. Prüfe, ob die Adresse mit https beginnen"
                    + " muss und ob das Zertifikat gültig ist.";
        }
        if (steckt(fehler, InterruptedIOException.class::isInstance)) {
            return "Der Server antwortet nicht rechtzeitig. Prüfe, ob das Gerät eingeschaltet und nicht überlastet"
                    + " ist.";
        }
        if (ohneAntwort(fehler)) {
            return "Unter der Adresse ist kein LLM erreichbar. Prüfe, ob das Gerät eingeschaltet ist, ob der Port"
                    + " stimmt und ob der Server Verbindungen von anderen Geräten annimmt."
                    + (selbst(adresse)
                            ? " „" + adresse.getHost() + "“ meint hier die Wühlmaus selbst. Läuft das LLM auf"
                                    + " demselben Gerät, nimm host.docker.internal."
                            : "");
        }
        return "Der Server antwortet anders als erwartet.";
    }

    private static String zuStatus(int status) {
        return switch (status) {
            case 401, 403 -> "Der Server nimmt den Schlüssel nicht an oder verlangt einen.";
            case 404 -> "Der Server kennt dieses Modell oder diese Adresse nicht.";
            case 429 ->
                "Der Server nimmt gerade keine Anfragen mehr an, zum Beispiel weil ein Kontingent" + " verbraucht ist.";
            case 503 -> "Der Server ist noch nicht bereit. Vermutlich lädt er gerade das Modell.";
            default -> "Der Server lehnt Anfragen mit dem Fehler " + status + " ab.";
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
