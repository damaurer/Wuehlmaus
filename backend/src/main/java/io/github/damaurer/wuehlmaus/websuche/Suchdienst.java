package io.github.damaurer.wuehlmaus.websuche;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.websuche.Websucheinstellung.Anbieter;
import io.github.damaurer.wuehlmaus.zugaenge.Ausgang;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Spricht mit SearXNG oder Brave Search. Hinaus gehen der Suchtext, Sprache und Land und sonst nichts. */
@Component
class Suchdienst {

    /**
     * Nur Text. Bilder und Symbole der Seiten fehlen, ihr Laden verriete dort, wer sucht.
     *
     * @param auszug was der Suchdienst über die Seite schreibt, manchmal leer
     */
    record Webtreffer(String titel, String adresse, String auszug) {}

    /** Die Suche ging nicht. */
    static final class Suchfehler extends Exception {

        private final transient Text text;

        Suchfehler(Text text) {
            super(text.schluessel());
            this.text = text;
        }

        Text text() {
            return text;
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(Suchdienst.class);

    static final int TREFFER_HOECHSTENS = 8;

    private static final int TITEL_HOECHSTENS = 200;
    private static final int AUSZUG_HOECHSTENS = 400;
    private static final int ADRESSE_HOECHSTENS = 2_000;
    private static final int ANTWORT_HOECHSTENS = 4 * 1024 * 1024;

    /** SearXNG wartet selbst auf mehrere Suchmaschinen. */
    private static final Duration GEDULD = Duration.ofSeconds(20);

    private final OkHttpClient client;
    private final JsonMapper json;

    Suchdienst(Ausgang ausgang, JsonMapper json) {
        this.json = json;
        client = new OkHttpClient.Builder()
                .proxy(ausgang.proxy())
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .callTimeout(GEDULD)
                .readTimeout(GEDULD)
                .build();
    }

    /** @param schluessel leer, wenn der Anbieter keinen braucht */
    List<Webtreffer> suche(Anbieter anbieter, URI adresse, String schluessel, String suchtext) throws Suchfehler {
        Request anfrage = switch (anbieter) {
            case SEARXNG ->
                new Request.Builder()
                        .url(url(adresse)
                                .addPathSegment("search")
                                .addQueryParameter("q", suchtext)
                                .addQueryParameter("format", "json")
                                .addQueryParameter("language", "de")
                                .build())
                        .build();
            case BRAVE ->
                new Request.Builder()
                        .url(url(adresse)
                                .addQueryParameter("q", suchtext)
                                .addQueryParameter("count", Integer.toString(TREFFER_HOECHSTENS))
                                .addQueryParameter("country", "DE")
                                .addQueryParameter("search_lang", "de")
                                .addQueryParameter("text_decorations", "false")
                                .build())
                        .header("X-Subscription-Token", schluessel)
                        .build();
        };
        try (Response antwort = client.newCall(anfrage).execute()) {
            if (!antwort.isSuccessful()) {
                LOG.warn("Der Suchdienst antwortet mit {}", antwort.code());
                throw new Suchfehler(abgelehnt(anbieter, antwort.code()));
            }
            return lies(
                    anbieter, json.readTree(antwort.peekBody(ANTWORT_HOECHSTENS).bytes()));
        } catch (JacksonException e) {
            throw new Suchfehler(Text.von("websuche.stoerung.unerwartet"));
        } catch (IOException e) {
            // Ohne die Adresse der Anfrage, darin steht der Suchtext.
            LOG.warn("Der Suchdienst ist nicht zu erreichen: {}", e.getClass().getSimpleName());
            throw new Suchfehler(nichtErreichbar(e));
        }
    }

    private static HttpUrl.Builder url(URI adresse) {
        return Objects.requireNonNull(HttpUrl.get(adresse)).newBuilder();
    }

    private static List<Webtreffer> lies(Anbieter anbieter, JsonNode antwort) throws Suchfehler {
        JsonNode ergebnisse = anbieter == Anbieter.BRAVE ? antwort.at("/web/results") : antwort.at("/results");
        if (!antwort.isObject() || anbieter == Anbieter.SEARXNG && !ergebnisse.isArray()) {
            throw new Suchfehler(Text.von("websuche.stoerung.unerwartet"));
        }
        List<Webtreffer> treffer = new ArrayList<>();
        for (JsonNode ergebnis : ergebnisse) {
            String adresse = ergebnis.path("url").asString("");
            if (treffer.size() < TREFFER_HOECHSTENS && istWebseite(adresse)) {
                String titel = text(ergebnis.path("title").asString(""), TITEL_HOECHSTENS);
                String auszug = ergebnis.path(anbieter == Anbieter.BRAVE ? "description" : "content")
                        .asString("");
                treffer.add(
                        new Webtreffer(titel.isEmpty() ? adresse : titel, adresse, text(auszug, AUSZUG_HOECHSTENS)));
            }
        }
        // Dann haben die Suchmaschinen hinter SearXNG abgelehnt. „Nichts gefunden“ wäre falsch.
        if (treffer.isEmpty() && !antwort.path("unresponsive_engines").isEmpty()) {
            throw new Suchfehler(Text.von("websuche.stoerung.suchmaschinen"));
        }
        return treffer;
    }

    /** Alles andere, etwa {@code javascript:}, wird nie ein Link. */
    private static boolean istWebseite(String adresse) {
        if (adresse.length() > ADRESSE_HOECHSTENS) {
            return false;
        }
        try {
            URI uri = new URI(adresse);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null
                    && uri.getRawUserInfo() == null;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private static String text(String roh, int hoechstens) {
        String text = HtmlUtils.htmlUnescape(roh.replaceAll("<[^<>]{0,200}>", ""))
                .replaceAll("[\\p{Cntrl}\\s]+", " ")
                .strip();
        return text.length() <= hoechstens
                ? text
                : text.substring(0, text.offsetByCodePoints(0, text.codePointCount(0, hoechstens - 1))) + "…";
    }

    private static Text abgelehnt(Anbieter anbieter, int status) {
        return switch (status) {
            case 401, 403, 422 ->
                anbieter == Anbieter.BRAVE
                        ? Text.von("websuche.stoerung.schluessel")
                        : status == 403
                                ? Text.von("websuche.stoerung.jsonFehlt")
                                : Text.von("websuche.stoerung.fehler", "status", status);
            case 402, 429 -> Text.von("websuche.stoerung.kontingent");
            default -> Text.von("websuche.stoerung.fehler", "status", status);
        };
    }

    private static Text nichtErreichbar(IOException fehler) {
        for (Throwable ursache = fehler; ursache != null; ursache = ursache.getCause()) {
            if (Ausgang.abgelehnt(ursache)) {
                return Text.von("websuche.stoerung.nichtErlaubt");
            }
        }
        return fehler instanceof InterruptedIOException
                ? Text.von("websuche.stoerung.zuLangsam")
                : Text.von("websuche.stoerung.nichtErreichbar");
    }
}
