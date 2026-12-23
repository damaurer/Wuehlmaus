package io.github.damaurer.wuehlmaus.modelle;

import io.github.damaurer.wuehlmaus.modelle.Einstellung.Art;
import io.github.damaurer.wuehlmaus.modelle.Einstellung.Ergebnis;
import io.github.damaurer.wuehlmaus.modelle.Einstellung.Schritt;
import io.github.damaurer.wuehlmaus.modelle.Einstellung.Test;
import io.github.damaurer.wuehlmaus.modelle.Textlaenge.Befund;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.function.FunctionToolCallback;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Findet heraus, was mit einem Server geht. Alle Texte darin sind erfunden. */
final class Verbindungstest {

    private static final int ANTWORT_TOKEN = 2000;

    private static final String SCHEMA = """
            {"type": "object",
             "properties": {"brief_datum": {"type": "string", "pattern": "^[0-9]{4}-[0-9]{2}-[0-9]{2}$"},
                            "brief_betrag": {"type": "number"}},
             "required": ["brief_datum", "brief_betrag"], "additionalProperties": false}""";
    private static final String PARAMETER = """
            {"type": "object", "properties": {"nummer": {"type": "integer"}}, "required": ["nummer"]}""";

    private static final JsonMapper JSON = new JsonMapper();

    private final Verbindung verbindung;
    private final Consumer<Schritt> melde;
    private final Duration geduld;
    private final List<Schritt> schritte = new ArrayList<>();

    private boolean zusatzangaben = true;

    /** @param geduld so lange darf das Messen der Textlänge höchstens dauern */
    Verbindungstest(Verbindung verbindung, Consumer<Schritt> melde, Duration geduld) {
        this.verbindung = verbindung;
        this.melde = melde;
        this.geduld = geduld;
    }

    Test fuehreAus() {
        int textlaenge = 0;
        if (pruefeAntwort()) {
            pruefeFormat();
            pruefeFunktionen();
            textlaenge = pruefeTextlaenge();
        }
        return new Test(Instant.now(), zusatzangaben, textlaenge, List.copyOf(schritte));
    }

    private boolean pruefeAntwort() {
        String frage = "Antworte nur mit dem Wort: bereit";
        long beginn = System.nanoTime();
        try {
            AssistantMessage antwort;
            try {
                antwort = nachricht(frage(frage, angaben(ANTWORT_TOKEN)));
            } catch (RuntimeException e) {
                int status = Stoerung.status(e).orElse(0);
                if (status != 400 && status != 422) {
                    throw e;
                }
                zusatzangaben = false;
                beginn = System.nanoTime();
                antwort = nachricht(frage(frage, angaben(ANTWORT_TOKEN)));
            }
            if (text(antwort).isBlank()) {
                fertig(Art.ANTWORT, Ergebnis.FEHLT, "Der Server ist erreichbar, aber das Modell antwortet nicht.");
                return false;
            }
            long sekunden =
                    Math.max(1, Duration.ofNanos(System.nanoTime() - beginn).toSeconds());
            fertig(
                    Art.ANTWORT,
                    Ergebnis.GUT,
                    "Das Modell antwortet. Die erste Antwort kam nach %d %s."
                            .formatted(sekunden, sekunden == 1 ? "Sekunde" : "Sekunden"));
            return true;
        } catch (RuntimeException e) {
            fertig(Art.ANTWORT, Ergebnis.FEHLT, Stoerung.text(e, verbindung.adresse()) + bekannteModelle(e));
            return false;
        }
    }

    private String bekannteModelle(RuntimeException fehler) {
        if (Stoerung.status(fehler).orElse(0) != 404) {
            return "";
        }
        try {
            List<String> namen = verbindung.modelle();
            return namen.isEmpty()
                    ? " Er hat noch kein Modell."
                    : " Er nennt: " + namen.stream().limit(10).collect(Collectors.joining(", ")) + ".";
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** Die Frage erwähnt das Format nicht. Hält sich die Antwort daran, hat der Server es erzwungen. */
    private void pruefeFormat() {
        versuche(
                Art.FORMAT,
                () -> {
                    JsonNode werte = JSON.readTree(text(nachricht(frage(
                            "Ein Brief vom 3. November 2025 nennt 487,36 Euro. Von wann ist er, und um wie viel geht es?",
                            angaben(ANTWORT_TOKEN).outputSchema(SCHEMA)))));
                    return werte.path("brief_datum").asString("").matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")
                            && werte.path("brief_betrag").isNumber();
                },
                "Antworten kommen im verlangten Format.",
                "Antworten halten sich nicht an ein verlangtes Format. Damit kann die Wühlmaus Dokumente nicht"
                        + " verlässlich einordnen. Versuche es mit einem anderen Modell oder einem neueren Server.");
    }

    private void pruefeFunktionen() {
        var suche = FunctionToolCallback.<Object, String>builder("dokument_suchen", eingabe -> "")
                .description("Sucht ein Dokument nach seiner Nummer")
                .inputSchema(PARAMETER)
                .inputType(Object.class)
                .build();
        versuche(
                Art.FUNKTIONEN,
                () -> nachricht(frage(
                                "Suche das Dokument mit der Nummer 4711.",
                                angaben(ANTWORT_TOKEN).toolCallbacks(List.of(suche))))
                        .getToolCalls()
                        .stream()
                        .anyMatch(aufruf -> aufruf.name().equals("dokument_suchen")
                                && JSON.readTree(aufruf.arguments())
                                                .path("nummer")
                                                .asInt(0)
                                        == 4711),
                "Das LLM kann Funktionen der Wühlmaus aufrufen.",
                "Das LLM ruft keine Funktionen auf. Damit lässt sich im Chat nichts auslösen. Versuche es mit einem"
                        + " anderen Modell. Bei llama.cpp hilft oft die Angabe --jinja.");
    }

    /** Kleine Modelle greifen manchmal daneben, deshalb gilt auch der zweite Versuch. */
    private void versuche(Art art, BooleanSupplier versuch, String gut, String fehlt) {
        for (int i = 0; i < 2; i++) {
            try {
                if (versuch.getAsBoolean()) {
                    fertig(art, Ergebnis.GUT, gut);
                    return;
                }
            } catch (JacksonException e) {
                // Kein JSON, also nicht im verlangten Format.
            } catch (RuntimeException e) {
                if (Stoerung.ohneAntwort(e)) {
                    fertig(
                            art,
                            Ergebnis.FEHLT,
                            "Das ließ sich nicht prüfen. " + Stoerung.text(e, verbindung.adresse()));
                    return;
                }
            }
        }
        fertig(art, Ergebnis.FEHLT, fehlt);
    }

    private int pruefeTextlaenge() {
        Befund befund = new Textlaenge(this::liesText, geduld).miss();
        Ergebnis ergebnis = befund.token() == 0
                ? Ergebnis.FEHLT
                : befund.token() < Textlaenge.EMPFOHLEN ? Ergebnis.EINGESCHRAENKT : Ergebnis.GUT;
        fertig(Art.TEXTLAENGE, ergebnis, Textlaenge.text(befund));
        return befund.token();
    }

    private Textlaenge.Antwort liesText(String text) {
        ChatResponse antwort =
                verbindung.chatModell(zusatzangaben).call(frage(text, angaben(zusatzangaben ? 40 : ANTWORT_TOKEN)));
        Integer token = antwort.getMetadata().getUsage().getPromptTokens();
        return new Textlaenge.Antwort(text(nachricht(antwort)), token == null ? 0 : token);
    }

    private OpenAiChatOptions.Builder angaben(int hoechstens) {
        OpenAiChatOptions.Builder angaben = verbindung.angaben(zusatzangaben);
        // Die neuere Angabe verlangen einige Anbieter, ältere Server im Heimnetz kennen nur maxTokens.
        return zusatzangaben ? angaben.maxTokens(hoechstens) : angaben.maxCompletionTokens(hoechstens);
    }

    private static Prompt frage(String text, OpenAiChatOptions.Builder angaben) {
        return new Prompt(text, angaben.build());
    }

    private AssistantMessage nachricht(Prompt frage) {
        return nachricht(verbindung.chatModell(zusatzangaben).call(frage));
    }

    private static AssistantMessage nachricht(ChatResponse antwort) {
        return antwort.getResult() == null
                ? new AssistantMessage("")
                : antwort.getResult().getOutput();
    }

    private static String text(AssistantMessage nachricht) {
        return nachricht.getText() == null ? "" : nachricht.getText();
    }

    private void fertig(Art art, Ergebnis ergebnis, String text) {
        Schritt schritt = new Schritt(art, ergebnis, text);
        schritte.add(schritt);
        melde.accept(schritt);
    }
}
