package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.personen.Anbieter.Gestoert;
import io.github.damaurer.wuehlmaus.personen.Anbieter.Probe;
import io.github.damaurer.wuehlmaus.personen.Anbieter.Unglaubwuerdig;
import java.net.URI;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Anmelden über den fremden Anmeldedienst und Verknüpfen des eigenen Kontos damit. Wechselt selbst zu {@code
 * Zugriff.alsDienst}.
 *
 * <p>Konten, Rollen und Sitzungen bleiben die der Wühlmaus. Der Dienst sagt nur, wer da ist.
 */
@Component
class Anbieteranmeldung {

    /** Wie es ausging. Die Oberfläche bekommt es als Angabe {@code anbieter} hinter dem Fragezeichen. */
    enum Befund {
        ANGEMELDET(""),
        VERKNUEPFT("verknuepft"),
        /** Zu dieser Person beim Dienst gehört hier kein Konto. */
        UNBEKANNT("unbekannt"),
        GESPERRT("gesperrt"),
        /** Beim Dienst abgebrochen oder dort nicht erlaubt. */
        ABGEBROCHEN("abgebrochen"),
        /** Die Antwort gehört zu keiner offenen Anmeldung dieses Browsers. */
        ABGELAUFEN("abgelaufen"),
        UNGLAUBWUERDIG("ungueltig"),
        GESTOERT("gestoert"),
        /** Mit derselben Person beim Dienst ist schon ein anderes Konto verknüpft. */
        VERGEBEN("vergeben"),
        /** Wer verknüpfen wollte, ist inzwischen nicht mehr angemeldet. */
        ABGEMELDET("abgemeldet");

        private final String name;

        Befund(String name) {
            this.name = name;
        }
    }

    /**
     * @param sitzung der Wert für das Sitzungscookie, nur nach einer Anmeldung
     * @param ziel Seite der Wühlmaus, die der Browser danach öffnet
     */
    record Ergebnis(Befund befund, @Nullable String sitzung, String ziel) {}

    /** Was der Dienst zurückschickt. Alles davon kann auch jemand anderes geschickt haben. */
    record Antwort(
            @Nullable String state,
            @Nullable String code,
            @Nullable String fehler,
            @Nullable String aussteller) {}

    /** @param browser gehört ins Cookie: Nur derselbe Browser darf die Antwort bringen */
    record Beginn(URI adresse, String browser) {}

    /** @param verknuepfen die Sitzung, die ihr Konto verknüpfen will. Fehlt beim Anmelden */
    private record Vorgang(
            Probe probe, String browser, @Nullable String verknuepfen, String ziel, Instant gueltigBis) {}

    private static final Logger LOG = LoggerFactory.getLogger(Anbieteranmeldung.class);
    private static final SecureRandom ZUFALL = new SecureRandom();
    static final Duration FRIST = Duration.ofMinutes(10);
    /** Beginnen darf jeder im Heimnetz. Mehr offene Vorgänge verdrängen die ältesten. */
    private static final int OFFENE_HOECHSTENS = 1000;

    private static final int ZIEL_HOECHSTENS = 500;
    private static final String EINSTELLUNGEN = "/einstellungen";

    private final Anbieter anbieter;
    private final Konten konten;
    private final PersonRepository personen;
    private final Sitzungen sitzungen;
    private final Passwoerter passwoerter;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Clock uhr;

    /** Nach dem {@code state}. Ein Neustart vergisst sie, dann beginnt die Person noch einmal. */
    private final Map<String, Vorgang> offene = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Vorgang> aeltester) {
            return size() > OFFENE_HOECHSTENS;
        }
    };

    Anbieteranmeldung(
            Anbieter anbieter,
            Konten konten,
            PersonRepository personen,
            Sitzungen sitzungen,
            Passwoerter passwoerter,
            JdbcClient jdbc,
            TransactionTemplate transaktion,
            Clock uhr) {
        this.anbieter = anbieter;
        this.konten = konten;
        this.personen = personen;
        this.sitzungen = sitzungen;
        this.passwoerter = passwoerter;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
        this.uhr = uhr;
    }

    /**
     * @param browser was schon im Cookie steht, sonst bräche ein zweiter Tab die Anmeldung im ersten ab
     * @param ziel Seite, die danach erscheint
     */
    Beginn beginneAnmeldung(@Nullable String browser, @Nullable String ziel, boolean erneut) throws Gestoert {
        return beginne(browser, null, eigeneSeite(ziel), erneut);
    }

    /** Verlangt das Passwort: Eine offen liegen gelassene Sitzung soll keinen dauerhaften Zugang verschaffen. */
    Beginn beginneVerknuepfung(UUID ich, String sitzung, @Nullable String passwort) throws Gestoert {
        Person person = alsDienst(() -> personen.findById(ich)).orElseThrow(NichtGefunden::new);
        if (!passwoerter.passt(person, person.anmeldename(), passwort)) {
            throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("anbieter.fehler.passwort"));
        }
        return beginne(null, sitzung, EINSTELLUNGEN, false);
    }

    private Beginn beginne(@Nullable String browser, @Nullable String verknuepfen, String ziel, boolean erneut)
            throws Gestoert {
        String state = zufall();
        var vorgang = new Vorgang(
                new Probe(zufall(), zufall()),
                browser != null && browser.matches("[A-Za-z0-9_-]{43}") ? browser : zufall(),
                verknuepfen,
                ziel,
                uhr.instant().plus(FRIST));
        URI adresse = anbieter.anmeldeseite(state, vorgang.probe(), erneut);
        synchronized (offene) {
            offene.put(state, vorgang);
        }
        return new Beginn(adresse, vorgang.browser());
    }

    /** Jede Antwort zählt nur einmal, auch eine, die scheitert. */
    Ergebnis beende(Antwort antwort, @Nullable String browser) {
        Vorgang vorgang;
        synchronized (offene) {
            vorgang = antwort.state() == null ? null : offene.remove(antwort.state());
        }
        if (vorgang == null
                || browser == null
                || !MessageDigest.isEqual(browser.getBytes(), vorgang.browser().getBytes())
                || uhr.instant().isAfter(vorgang.gueltigBis())) {
            return new Ergebnis(Befund.ABGELAUFEN, null, mitBefund("/", Befund.ABGELAUFEN));
        }
        String sitzung = null;
        Befund befund;
        try {
            if (!anbieter.istAussteller(antwort.aussteller())) {
                befund = Befund.UNGLAUBWUERDIG;
            } else if (antwort.fehler() != null
                    || antwort.code() == null
                    || antwort.code().isBlank()) {
                befund = Befund.ABGEBROCHEN;
            } else {
                String kennung = anbieter.pruefe(antwort.code(), vorgang.probe());
                if (vorgang.verknuepfen() != null) {
                    befund = verknuepfe(vorgang.verknuepfen(), kennung);
                } else {
                    Person person = finde(kennung).orElse(null);
                    sitzung = person == null
                            ? null
                            : alsDienst(() -> sitzungen.beginne(person)).orElse(null);
                    befund = person == null ? Befund.UNBEKANNT : sitzung == null ? Befund.GESPERRT : Befund.ANGEMELDET;
                }
            }
        } catch (Gestoert e) {
            befund = Befund.GESTOERT;
        } catch (Unglaubwuerdig e) {
            LOG.warn("Eine Anmeldung über den Anmeldedienst ist abgelehnt: {}", e.getMessage());
            befund = Befund.UNGLAUBWUERDIG;
        }
        return new Ergebnis(befund, sitzung, mitBefund(vorgang.ziel(), befund));
    }

    /** Wohin es geht, wenn der Dienst schon am Anfang fehlt. */
    String gestoert(@Nullable String ziel) {
        return mitBefund(eigeneSeite(ziel), Befund.GESTOERT);
    }

    /** Seit wann das Konto verknüpft ist. */
    Optional<Instant> verknuepftAm(UUID ich) {
        return alsDienst(
                        () -> jdbc.sql("select verknuepft_am from anbieterkonto where person_id = ? and aussteller = ?")
                                .params(ich, aussteller())
                                .query(OffsetDateTime.class)
                                .optional())
                .map(OffsetDateTime::toInstant);
    }

    void meldeAb(String sitzung) {
        konten.meldeAb(sitzung);
    }

    void trenne(UUID ich) {
        alsDienst(() -> {
            if (loese(jdbc, ich)) {
                protokolliere(ich, "anbieter_getrennt");
            }
            return null;
        });
    }

    /** Auch, wenn das Passwort zurückgesetzt wird: Sonst bliebe einem Eindringling dieser Weg offen. */
    static boolean loese(JdbcClient jdbc, UUID person) {
        return jdbc.sql("delete from anbieterkonto where person_id = ?")
                        .param(person)
                        .update()
                > 0;
    }

    /** Die Sitzung muss noch gelten. Abmelden, Sperren und Zurücksetzen brechen das Verknüpfen also ab. */
    private Befund verknuepfe(String sitzung, String kennung) {
        Angemeldet ich = konten.zuSitzung(sitzung).orElse(null);
        if (ich == null || ich.passwortVorlaeufig()) {
            return Befund.ABGEMELDET;
        }
        try {
            alsDienst(() -> {
                jdbc.sql("""
                                insert into anbieterkonto (person_id, aussteller, kennung) values (?, ?, ?)
                                on conflict (person_id) do update
                                   set aussteller = excluded.aussteller, kennung = excluded.kennung, verknuepft_am = now()
                                """).params(ich.id(), aussteller(), kennung).update();
                protokolliere(ich.id(), "anbieter_verknuepft");
                return null;
            });
            return Befund.VERKNUEPFT;
        } catch (DuplicateKeyException e) {
            return Befund.VERGEBEN;
        }
    }

    private Optional<Person> finde(String kennung) {
        return alsDienst(() -> jdbc.sql("select person_id from anbieterkonto where aussteller = ? and kennung = ?")
                .params(aussteller(), kennung)
                .query(UUID.class)
                .optional()
                .flatMap(personen::findById));
    }

    private String aussteller() {
        return anbieter.einstellung().orElseThrow().adresse().toString();
    }

    private void protokolliere(UUID ich, String art) {
        jdbc.sql("insert into protokoll (person_id, art, betroffene_person_id) values (?, ?, ?)")
                .params(ich, art, ich)
                .update();
    }

    /** Nur Seiten der Wühlmaus. {@code //fremd.example} wäre für den Browser eine andere Adresse. */
    private static String eigeneSeite(@Nullable String ziel) {
        return ziel != null
                        && ziel.length() <= ZIEL_HOECHSTENS
                        && ziel.matches("/(?!/)[A-Za-z0-9._~!$&'()*+,;=:@%/?-]*")
                ? ziel
                : "/";
    }

    private static String mitBefund(String ziel, Befund befund) {
        return befund.name.isEmpty() ? ziel : ziel + (ziel.contains("?") ? "&" : "?") + "anbieter=" + befund.name;
    }

    private static String zufall() {
        byte[] zufall = new byte[32];
        ZUFALL.nextBytes(zufall);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(zufall);
    }

    private <T> T alsDienst(Supplier<T> arbeit) {
        return Zugriff.alsDienst(() -> transaktion.execute(status -> arbeit.get()));
    }
}
