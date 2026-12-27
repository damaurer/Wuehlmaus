package io.github.damaurer.wuehlmaus.modelle;

import com.openai.client.OpenAIClient;
import com.openai.client.OpenAIClientAsync;
import com.openai.core.RequestOptions;
import com.openai.core.Timeout;
import com.openai.models.embeddings.EmbeddingCreateParams;
import com.openai.models.models.Model;
import io.micrometer.observation.ObservationRegistry;
import java.net.Proxy;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.setup.OpenAiSetup;

/** Der Weg zu einem Server mit OpenAI-kompatibler Schnittstelle. */
final class Verbindung {

    /** Auf einem Gerät ohne Grafikkarte dauert eine Antwort Minuten. */
    private static final Duration ANTWORT_HOECHSTENS = Duration.ofMinutes(5);

    /**
     * Fortlaufende Antworten dürfen länger dauern, solange Text kommt. Ob noch welcher kommt, prüft, wer sie
     * liest.
     */
    private static final Duration FORTLAUFEND_HOECHSTENS = Duration.ofMinutes(30);

    private static final RequestOptions KURZ = RequestOptions.builder()
            .timeout(Timeout.builder()
                    .connect(Duration.ofSeconds(3))
                    .request(Duration.ofSeconds(5))
                    .build())
            .build();

    private final URI adresse;
    private final String modell;
    private final OpenAIClient client;
    private final OpenAIClientAsync asyncClient;

    /**
     * @param schluessel leer, wenn der Server keinen braucht
     * @param weg der Ausgang, er lässt nur das eingestellte Ziel durch, auch wenn der Server weiterleitet
     */
    Verbindung(URI adresse, String modell, String schluessel, Proxy weg) {
        this.adresse = adresse;
        this.modell = modell;
        String ziel = adresse.toString();
        client = OpenAiSetup.setupSyncClient(
                ziel,
                schluessel,
                null,
                null,
                null,
                null,
                false,
                false,
                modell,
                ANTWORT_HOECHSTENS,
                0,
                weg,
                null,
                ObservationRegistry.NOOP,
                null,
                List.of());
        asyncClient = OpenAiSetup.setupAsyncClient(
                ziel,
                schluessel,
                null,
                null,
                null,
                null,
                false,
                false,
                modell,
                FORTLAUFEND_HOECHSTENS,
                0,
                weg,
                null,
                ObservationRegistry.NOOP,
                null,
                List.of());
    }

    URI adresse() {
        return adresse;
    }

    /** Welche Modelle der Server nennt. Antwortet schnell oder gar nicht und belastet das LLM nicht. */
    List<String> modelle() {
        return client.models().list(KURZ).data().stream().map(Model::id).toList();
    }

    /** Wartet auf die Antwort, auch wenn der Server gerade anderes rechnet. */
    float[] vektor(String text) {
        return vektor(text, RequestOptions.none());
    }

    /** Wartet nur Sekunden, etwa weil jemand vor dem Bildschirm sitzt. */
    float[] vektorSchnell(String text) {
        return vektor(text, KURZ);
    }

    private float[] vektor(String text, RequestOptions angaben) {
        List<Float> werte = client.embeddings()
                .create(
                        EmbeddingCreateParams.builder()
                                .model(modell)
                                .input(text)
                                .build(),
                        angaben)
                .data()
                .getFirst()
                .embedding();
        float[] ergebnis = new float[werte.size()];
        for (int i = 0; i < ergebnis.length; i++) {
            ergebnis[i] = werte.get(i);
        }
        return ergebnis;
    }

    /** {@code stream} benutzt den Client für fortlaufende Antworten, {@code call} den anderen. */
    ChatModel chatModell(boolean zusatzangaben) {
        return chatModell(angaben(zusatzangaben).build());
    }

    ChatModel chatModell(OpenAiChatOptions angaben) {
        return OpenAiChatModel.builder()
                .openAiClient(client)
                .openAiClientAsync(asyncClient)
                .options(angaben)
                .build();
    }

    /**
     * Ohne langes Nachdenken antworten Modelle auf langsamen Geräten um ein Vielfaches schneller. Nicht
     * jeder Server nimmt diese Angabe an, das findet der Verbindungstest heraus.
     */
    OpenAiChatOptions.Builder angaben(boolean zusatzangaben) {
        OpenAiChatOptions.Builder angaben = OpenAiChatOptions.builder().model(modell);
        return zusatzangaben ? angaben.reasoningEffort("none").temperature(0.0) : angaben;
    }
}
