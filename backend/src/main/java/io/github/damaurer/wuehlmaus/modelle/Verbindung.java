package io.github.damaurer.wuehlmaus.modelle;

import com.openai.client.OpenAIClient;
import com.openai.client.OpenAIClientAsync;
import com.openai.core.RequestOptions;
import com.openai.core.Timeout;
import com.openai.models.models.Model;
import io.github.damaurer.wuehlmaus.modelle.Heimnetz.Lage;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.http.okhttp.OpenAiHttpClientBuilderCustomizer;
import org.springframework.ai.openai.http.okhttp.SpringAiOpenAiHttpClient;
import org.springframework.ai.openai.setup.OpenAiSetup;

/** Der Weg zum Server des eingestellten LLM. */
final class Verbindung {

    /** Der Rechner liegt inzwischen außerhalb des Heimnetzes, und niemand hat dem zugestimmt. */
    static final class NichtImHeimnetz extends IOException {}

    /** Auf einem Gerät ohne Grafikkarte dauert eine Antwort Minuten. */
    private static final Duration ANTWORT_HOECHSTENS = Duration.ofMinutes(5);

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

    /** @param schluessel leer, wenn der Server keinen braucht */
    Verbindung(URI adresse, String modell, String schluessel, boolean ausserhalbBestaetigt) {
        this.adresse = adresse;
        this.modell = modell;
        List<OpenAiHttpClientBuilderCustomizer> anpassungen =
                ausserhalbBestaetigt ? List.of() : List.of(Verbindung::nurImHeimnetz);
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
                null,
                null,
                ObservationRegistry.NOOP,
                null,
                anpassungen);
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
                ANTWORT_HOECHSTENS,
                0,
                null,
                null,
                ObservationRegistry.NOOP,
                null,
                anpassungen);
    }

    /** Ein Name kann später auf einen anderen Rechner zeigen, deshalb zählt jeder Aufruf neu. */
    private static void nurImHeimnetz(SpringAiOpenAiHttpClient.Builder client) {
        client.interceptor(kette -> {
            if (Heimnetz.lage(kette.request().url().host()) == Lage.AUSSERHALB) {
                throw new NichtImHeimnetz();
            }
            return kette.proceed(kette.request());
        });
    }

    URI adresse() {
        return adresse;
    }

    /** Welche Modelle der Server nennt. Antwortet schnell oder gar nicht und belastet das LLM nicht. */
    List<String> modelle() {
        return client.models().list(KURZ).data().stream().map(Model::id).toList();
    }

    ChatModel chatModell(boolean zusatzangaben) {
        return OpenAiChatModel.builder()
                .openAiClient(client)
                .openAiClientAsync(asyncClient)
                .options(angaben(zusatzangaben).build())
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
