package io.github.damaurer.wuehlmaus.personen;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWT;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.function.UnaryOperator;

/** Ein erfundener Anmeldedienst, der auch falsche Antworten gibt. Mit einem echten prüft {@link KeycloakTest}. */
class Probedienst implements AutoCloseable {

    enum Unterschrift {
        RICHTIG,
        FREMDER_SCHLUESSEL,
        KEINE,
        /** Mit dem Geheimnis der Wühlmaus statt mit dem Schlüssel des Dienstes. */
        GEHEIMNIS
    }

    static final String KENNUNG = "wuehlmaus";
    static final String GEHEIMNIS = "ein-erfundenes-geheimnis-mit-mehr-als-32-zeichen";

    private final HttpServer server;
    private final RSAKey schluessel;
    private final RSAKey fremder;

    /** Was in der nächsten Anfrage an die Anmeldeseite stand. */
    String nonce = "";

    String person = "";
    Unterschrift unterschrift = Unterschrift.RICHTIG;
    UnaryOperator<JWTClaimsSet.Builder> aendere = angaben -> angaben;
    String fehler = "";
    String aussteller;
    String tokenAdresse;
    boolean ausgefallen;
    /** Womit der Code zuletzt eingetauscht wurde. */
    String letzterTausch = "";

    String letztesToken = "";

    Probedienst() {
        try {
            schluessel = new RSAKeyGenerator(2048).keyID("eins").generate();
            fremder = new RSAKeyGenerator(2048).keyID("eins").generate();
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        aussteller = adresse();
        tokenAdresse = adresse() + "/token";
        server.createContext("/", this::antworte);
        server.start();
    }

    String adresse() {
        return "http://localhost:" + server.getAddress().getPort() + "/dienst";
    }

    void setzeZurueck() {
        unterschrift = Unterschrift.RICHTIG;
        aendere = angaben -> angaben;
        fehler = "";
        aussteller = adresse();
        tokenAdresse = adresse() + "/token";
        ausgefallen = false;
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void antworte(HttpExchange anfrage) throws IOException {
        try (anfrage) {
            if (ausgefallen) {
                sende(anfrage, 503, "{}");
                return;
            }
            switch (anfrage.getRequestURI().getPath()) {
                case "/dienst/.well-known/openid-configuration" ->
                    sende(anfrage, 200, """
                            {"issuer": "%s", "authorization_endpoint": "%s/auth", "token_endpoint": "%s",
                             "jwks_uri": "%s/schluessel", "subject_types_supported": ["public"],
                             "response_types_supported": ["code"], "id_token_signing_alg_values_supported": ["RS256"]}
                            """.formatted(aussteller, adresse(), tokenAdresse, adresse()));
                case "/dienst/schluessel" -> sende(anfrage, 200, new JWKSet(schluessel.toPublicJWK()).toString());
                case "/dienst/token" -> {
                    letzterTausch = new String(anfrage.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    if (!fehler.isEmpty()) {
                        sende(anfrage, 400, "{\"error\": \"" + fehler + "\"}");
                        return;
                    }
                    letztesToken = token().serialize();
                    sende(
                            anfrage,
                            200,
                            "{\"access_token\": \"a\", \"token_type\": \"Bearer\", \"id_token\": \"" + letztesToken
                                    + "\"}");
                }
                default -> sende(anfrage, 404, "{}");
            }
        } catch (JOSEException e) {
            throw new IOException(e);
        }
    }

    private JWT token() throws JOSEException {
        Instant jetzt = Instant.now();
        JWTClaimsSet angaben = aendere.apply(new JWTClaimsSet.Builder()
                        .issuer(adresse())
                        .subject(person)
                        .audience(KENNUNG)
                        .claim("nonce", nonce)
                        .issueTime(Date.from(jetzt))
                        .expirationTime(Date.from(jetzt.plusSeconds(300))))
                .build();
        return switch (unterschrift) {
            case KEINE -> new PlainJWT(angaben);
            case GEHEIMNIS -> {
                var token = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), angaben);
                token.sign(new MACSigner(GEHEIMNIS));
                yield token;
            }
            case RICHTIG, FREMDER_SCHLUESSEL -> {
                var token = new SignedJWT(
                        new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("eins").build(), angaben);
                token.sign(new RSASSASigner(unterschrift == Unterschrift.RICHTIG ? schluessel : fremder));
                yield token;
            }
        };
    }

    private static void sende(HttpExchange anfrage, int status, String inhalt) throws IOException {
        byte[] bytes = inhalt.getBytes(StandardCharsets.UTF_8);
        anfrage.getResponseHeaders().set("Content-Type", "application/json");
        anfrage.sendResponseHeaders(status, bytes.length);
        anfrage.getResponseBody().write(bytes);
    }
}
