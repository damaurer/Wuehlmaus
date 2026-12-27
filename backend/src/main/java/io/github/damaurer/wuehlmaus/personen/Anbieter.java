package io.github.damaurer.wuehlmaus.personen;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.Resource;
import com.nimbusds.oauth2.sdk.AuthorizationCode;
import com.nimbusds.oauth2.sdk.AuthorizationCodeGrant;
import com.nimbusds.oauth2.sdk.OAuth2Error;
import com.nimbusds.oauth2.sdk.ParseException;
import com.nimbusds.oauth2.sdk.ResponseType;
import com.nimbusds.oauth2.sdk.Scope;
import com.nimbusds.oauth2.sdk.TokenRequest;
import com.nimbusds.oauth2.sdk.TokenResponse;
import com.nimbusds.oauth2.sdk.auth.ClientAuthentication;
import com.nimbusds.oauth2.sdk.auth.ClientAuthenticationMethod;
import com.nimbusds.oauth2.sdk.auth.ClientSecretBasic;
import com.nimbusds.oauth2.sdk.auth.ClientSecretPost;
import com.nimbusds.oauth2.sdk.auth.Secret;
import com.nimbusds.oauth2.sdk.http.HTTPRequest;
import com.nimbusds.oauth2.sdk.http.HTTPResponse;
import com.nimbusds.oauth2.sdk.id.ClientID;
import com.nimbusds.oauth2.sdk.id.State;
import com.nimbusds.oauth2.sdk.pkce.CodeChallengeMethod;
import com.nimbusds.oauth2.sdk.pkce.CodeVerifier;
import com.nimbusds.openid.connect.sdk.AuthenticationRequest;
import com.nimbusds.openid.connect.sdk.Nonce;
import com.nimbusds.openid.connect.sdk.OIDCTokenResponse;
import com.nimbusds.openid.connect.sdk.OIDCTokenResponseParser;
import com.nimbusds.openid.connect.sdk.Prompt;
import com.nimbusds.openid.connect.sdk.op.OIDCProviderMetadata;
import com.nimbusds.openid.connect.sdk.validators.IDTokenValidator;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.zugaenge.Ausgang;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLException;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Spricht mit dem fremden Anmeldedienst, wenn beim Start einer angegeben ist, siehe {@link Anbietereinstellung}.
 * Ohne Angaben gibt es keine Verbindung.
 *
 * <p>Ein eigener Thread sieht nach, ob der Dienst da ist, damit der Verwalter eine falsche Angabe bemerkt, bevor
 * sich jemand anmeldet. Hinaus gehen nur Kennung und Geheimnis der Wühlmaus und der einmalige Code einer Anmeldung.
 */
@Component
public class Anbieter implements SmartLifecycle {

    /** Der Dienst ist gerade nicht zu gebrauchen. Der Grund steht im {@link #hinweis()}. */
    static final class Gestoert extends Exception {

        private Gestoert(Text hinweis) {
            super(hinweis.schluessel());
        }
    }

    /** Die Antwort des Dienstes ist nicht zu glauben. */
    static final class Unglaubwuerdig extends Exception {

        private Unglaubwuerdig(String grund) {
            super(grund);
        }
    }

    /** Was von einer Antwort übrig bleiben muss, um sie zu prüfen. */
    record Probe(String nonce, String pkce) {}

    private record Dienst(OIDCProviderMetadata angaben, JWKSource<SecurityContext> schluessel) {}

    private static final Logger LOG = LoggerFactory.getLogger(Anbieter.class);
    private static final Duration GEDULD = Duration.ofSeconds(10);
    private static final int ANTWORT_HOECHSTENS = 1024 * 1024;
    private static final int KENNUNG_HOECHSTENS = 255;

    /** Nur Verfahren, bei denen allein der Dienst unterschreiben kann, also ohne HS256 und ohne „none“. */
    private static final Set<JWSAlgorithm> VERFAHREN = Set.of(
            JWSAlgorithm.RS256,
            JWSAlgorithm.RS384,
            JWSAlgorithm.RS512,
            JWSAlgorithm.PS256,
            JWSAlgorithm.PS384,
            JWSAlgorithm.PS512,
            JWSAlgorithm.ES256,
            JWSAlgorithm.ES384,
            JWSAlgorithm.ES512);

    private final @Nullable Anbietereinstellung einstellung;
    private final @Nullable Text angabenfehler;
    private final OkHttpClient client;
    private final Duration pause;

    private volatile @Nullable Thread thread;
    private volatile @Nullable Dienst dienst;
    private volatile @Nullable Text stoerung;
    /** Merkt nur ein Versuch, sich anzumelden. Deshalb verschwindet es erst mit einem, der gelingt. */
    private volatile @Nullable Text ablehnung;

    Anbieter(Environment umgebung, Ausgang ausgang, @Value("${wuehlmaus.anbieter.nachsehen}") Duration pause) {
        Anbietereinstellung.Gelesen gelesen = Anbietereinstellung.lies(umgebung);
        einstellung = gelesen.einstellung();
        angabenfehler = gelesen.fehler();
        this.pause = pause;
        client = new OkHttpClient.Builder()
                .proxy(ausgang.proxy())
                .followRedirects(false)
                .followSslRedirects(false)
                .callTimeout(GEDULD)
                .build();
    }

    Optional<Anbietereinstellung> einstellung() {
        return Optional.ofNullable(einstellung);
    }

    /** Warum sich niemand über den Dienst anmelden kann, für den Verwalter. */
    public Optional<Text> hinweis() {
        return Optional.ofNullable(angabenfehler != null ? angabenfehler : stoerung != null ? stoerung : ablehnung);
    }

    /**
     * Wohin der Browser zum Anmelden geht.
     *
     * @param erneut der Dienst fragt auch dann nach dem Passwort, wenn dort noch jemand angemeldet ist
     */
    URI anmeldeseite(String state, Probe probe, boolean erneut) throws Gestoert {
        Anbietereinstellung angaben = eingestellt();
        var anfrage = new AuthenticationRequest.Builder(
                        ResponseType.CODE, new Scope("openid"), new ClientID(angaben.kennung()), angaben.ruecksprung())
                .endpointURI(dienst().angaben().getAuthorizationEndpointURI())
                .state(new State(state))
                .nonce(new Nonce(probe.nonce()))
                .codeChallenge(new CodeVerifier(probe.pkce()), CodeChallengeMethod.S256);
        if (erneut) {
            anfrage.prompt(new Prompt(Prompt.Type.LOGIN));
        }
        return anfrage.build().toURI();
    }

    /** Nennt eine Antwort ihren Absender, muss es dieser Dienst sein (RFC 9207). */
    boolean istAussteller(@Nullable String aussteller) {
        Dienst bekannt = dienst;
        return aussteller == null
                || bekannt != null
                        && aussteller.equals(bekannt.angaben().getIssuer().getValue());
    }

    /**
     * Tauscht den Code aus der Antwort ein und prüft das Token dazu: Unterschrift, Aussteller, Empfänger, Ablauf und
     * ob es zu genau dieser Anmeldung gehört. Das Token bleibt hier und wird nirgends gespeichert.
     *
     * @return die feste Kennung der Person beim Dienst
     */
    String pruefe(String code, Probe probe) throws Gestoert, Unglaubwuerdig {
        Anbietereinstellung angaben = eingestellt();
        Dienst jetzt = dienst();
        try {
            TokenResponse antwort = OIDCTokenResponseParser.parse(tauscheEin(jetzt, code, probe));
            if (!antwort.indicatesSuccess()) {
                String fehler = antwort.toErrorResponse().getErrorObject().getCode();
                if (OAuth2Error.INVALID_CLIENT.getCode().equals(fehler)
                        || OAuth2Error.UNAUTHORIZED_CLIENT.getCode().equals(fehler)) {
                    ablehnung = Text.von("anbieter.stoerung.zugangsdaten");
                    throw new Gestoert(ablehnung);
                }
                throw new Unglaubwuerdig("Der Anmeldedienst nimmt den Code nicht an");
            }
            var token = ((OIDCTokenResponse) antwort.toSuccessResponse())
                    .getOIDCTokens()
                    .getIDToken();
            var pruefer = new IDTokenValidator(
                    jetzt.angaben().getIssuer(),
                    new ClientID(angaben.kennung()),
                    new JWSVerificationKeySelector<>(VERFAHREN, jetzt.schluessel()),
                    null);
            String kennung = pruefer.validate(token, new Nonce(probe.nonce()))
                    .getSubject()
                    .getValue();
            if (kennung.length() > KENNUNG_HOECHSTENS) {
                throw new Unglaubwuerdig("Die Kennung ist zu lang");
            }
            ablehnung = null;
            return kennung;
        } catch (IOException e) {
            throw new Gestoert(merke(ursache(e)));
        } catch (BadJOSEException e) {
            throw new Unglaubwuerdig("Das Token gilt nicht: " + e.getClass().getSimpleName());
        } catch (com.nimbusds.jose.JOSEException e) {
            // Vor allem, wenn sich die Schlüssel des Dienstes nicht laden lassen.
            throw new Gestoert(merke(ursache(e)));
        } catch (ParseException e) {
            throw new Unglaubwuerdig("Die Antwort ist nicht zu lesen");
        }
    }

    private HTTPResponse tauscheEin(Dienst jetzt, String code, Probe probe) throws IOException, ParseException {
        Anbietereinstellung angaben = eingestellt();
        HTTPRequest anfrage = new TokenRequest.Builder(
                        jetzt.angaben().getTokenEndpointURI(),
                        ausweis(jetzt.angaben()),
                        new AuthorizationCodeGrant(
                                new AuthorizationCode(code), angaben.ruecksprung(), new CodeVerifier(probe.pkce())))
                .build()
                .toHTTPRequest();
        var gesendet = new Request.Builder()
                .url(anfrage.getURL())
                .header("Accept", "application/json")
                .post(RequestBody.create(
                        String.valueOf(anfrage.getBody()), MediaType.get("application/x-www-form-urlencoded")));
        if (anfrage.getAuthorization() != null) {
            gesendet.header("Authorization", anfrage.getAuthorization());
        }
        try (Response antwort = client.newCall(gesendet.build()).execute()) {
            if (antwort.code() >= 500) {
                throw new Statusfehler(antwort.code());
            }
            var ergebnis = new HTTPResponse(antwort.code());
            String art = antwort.header("Content-Type");
            if (art != null) {
                ergebnis.setContentType(art);
            }
            ergebnis.setBody(antwort.peekBody(ANTWORT_HOECHSTENS).string());
            return ergebnis;
        }
    }

    private ClientAuthentication ausweis(OIDCProviderMetadata angaben) {
        var kennung = new ClientID(eingestellt().kennung());
        var geheimnis = new Secret(eingestellt().geheimnis());
        List<ClientAuthenticationMethod> arten = angaben.getTokenEndpointAuthMethods();
        return arten != null
                        && !arten.contains(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                        && arten.contains(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                ? new ClientSecretPost(kennung, geheimnis)
                : new ClientSecretBasic(kennung, geheimnis);
    }

    private Anbietereinstellung eingestellt() {
        if (einstellung == null) {
            throw new IllegalStateException("Es ist kein Anmeldedienst angegeben");
        }
        return einstellung;
    }

    private Dienst dienst() throws Gestoert {
        Dienst bekannt = dienst;
        // Nach einer Störung lieber noch einmal nachsehen, sonst landet der Browser auf einer Seite, die nicht lädt.
        return bekannt != null && stoerung == null ? bekannt : lade();
    }

    /** Holt, was der Dienst über sich sagt. Bei einer Störung gilt weiter, was er zuletzt gesagt hat. */
    private synchronized Dienst lade() throws Gestoert {
        Anbietereinstellung angaben = eingestellt();
        try {
            var gelesen = OIDCProviderMetadata.parse(hole(angaben.adresse() + "/.well-known/openid-configuration"));
            Text fehler = pruefeAngaben(angaben, gelesen);
            if (fehler != null) {
                dienst = null;
                throw new Gestoert(merke(fehler));
            }
            Dienst bisher = dienst;
            Dienst neu = new Dienst(
                    gelesen,
                    bisher != null && bisher.angaben().getJWKSetURI().equals(gelesen.getJWKSetURI())
                            ? bisher.schluessel()
                            : schluessel(gelesen.getJWKSetURI()));
            dienst = neu;
            if (stoerung != null || bisher == null) {
                LOG.info("Der Anmeldedienst ist bereit");
            }
            stoerung = null;
            return neu;
        } catch (IOException e) {
            throw new Gestoert(merke(ursache(e)));
        } catch (ParseException e) {
            throw new Gestoert(merke(Text.von("anbieter.stoerung.keinDienst")));
        }
    }

    /** Alles, womit das Backend selbst spricht, muss unter der angegebenen Adresse liegen. Mehr lässt der Ausgang nicht zu. */
    private static @Nullable Text pruefeAngaben(Anbietereinstellung angaben, OIDCProviderMetadata gelesen) {
        String aussteller = gelesen.getIssuer().getValue();
        if (!aussteller.replaceFirst("/$", "").equals(angaben.adresse().toString())) {
            return Text.von("anbieter.stoerung.andererAussteller", "aussteller", aussteller);
        }
        URI seite = gelesen.getAuthorizationEndpointURI();
        if (seite == null || gelesen.getTokenEndpointURI() == null || gelesen.getJWKSetURI() == null) {
            return Text.von("anbieter.stoerung.keinDienst");
        }
        for (URI ziel : List.of(gelesen.getTokenEndpointURI(), gelesen.getJWKSetURI())) {
            if (!gleicherRechner(ziel, angaben.adresse())) {
                return Text.von("anbieter.stoerung.andererRechner", "rechner", String.valueOf(ziel.getHost()));
            }
        }
        return "https".equalsIgnoreCase(seite.getScheme()) || gleicherRechner(seite, angaben.adresse())
                ? null
                : Text.von("anbieter.stoerung.andererRechner", "rechner", String.valueOf(seite.getHost()));
    }

    private static boolean gleicherRechner(URI einer, URI anderer) {
        return einer.getScheme() != null
                && einer.getScheme().equalsIgnoreCase(anderer.getScheme())
                && anderer.getHost().equalsIgnoreCase(einer.getHost())
                && port(einer) == port(anderer);
    }

    private static int port(URI adresse) {
        return adresse.getPort() != -1 ? adresse.getPort() : "https".equalsIgnoreCase(adresse.getScheme()) ? 443 : 80;
    }

    /** Merkt sich die Schlüssel und lädt sie neu, wenn ein Token einen unbekannten nennt, aber nicht beliebig oft. */
    private JWKSource<SecurityContext> schluessel(URI adresse) throws IOException {
        return JWKSourceBuilder.create(adresse.toURL(), url -> new Resource(hole(url.toString()), "application/json"))
                .refreshAheadCache(false)
                .build();
    }

    private String hole(String adresse) throws IOException {
        var anfrage = new Request.Builder()
                .url(adresse)
                .header("Accept", "application/json")
                .build();
        try (Response antwort = client.newCall(anfrage).execute()) {
            if (!antwort.isSuccessful()) {
                throw new Statusfehler(antwort.code());
            }
            return antwort.peekBody(ANTWORT_HOECHSTENS).string();
        }
    }

    private static final class Statusfehler extends IOException {

        private final int status;

        Statusfehler(int status) {
            super("Status " + status);
            this.status = status;
        }
    }

    private static Text ursache(Throwable fehler) {
        for (Throwable ursache = fehler; ursache != null; ursache = ursache.getCause()) {
            if (Ausgang.abgelehnt(ursache)) {
                return Text.von("anbieter.stoerung.nurMitHttps");
            }
            if (ursache instanceof SSLException) {
                return Text.von("anbieter.stoerung.zertifikat");
            }
            if (ursache instanceof Statusfehler antwort && antwort.status < 500) {
                return Text.von("anbieter.stoerung.keinDienst");
            }
        }
        return Text.von("anbieter.stoerung.nichtErreichbar");
    }

    private Text merke(Text neu) {
        Text bisher = stoerung;
        if (bisher == null || !bisher.schluessel().equals(neu.schluessel())) {
            LOG.warn("Der Anmeldedienst ist nicht zu gebrauchen: {}", neu.schluessel());
        }
        stoerung = neu;
        return neu;
    }

    @Override
    public synchronized void start() {
        if (thread == null && einstellung != null) {
            thread = Thread.ofVirtual().name("anbieter").unstarted(this::laufe);
            thread.start();
        }
    }

    @Override
    public void stop() {
        Thread bisher = thread;
        thread = null;
        if (bisher != null) {
            bisher.interrupt();
        }
        client.dispatcher().cancelAll();
    }

    @Override
    public boolean isRunning() {
        return thread != null;
    }

    private void laufe() {
        while (thread == Thread.currentThread()) {
            try {
                lade();
            } catch (Gestoert e) {
                LOG.debug("Der Anmeldedienst ist gestört");
            }
            try {
                TimeUnit.MILLISECONDS.sleep(pause.toMillis());
            } catch (InterruptedException e) {
                return;
            }
        }
    }
}
