package io.github.damaurer.wuehlmaus.formulare;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Absendernamen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Fassungen.Versandfassung;
import io.github.damaurer.wuehlmaus.dokumente.Schreibenart;
import io.github.damaurer.wuehlmaus.postfaecher.Postausgang;
import io.github.damaurer.wuehlmaus.postfaecher.Posteingang;
import io.github.damaurer.wuehlmaus.versand.Anhangpruefung;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Wohin ein Formular zurückgeht oder ein Schreiben zu einem Dokument. Was im Formular selbst steht, beweist nichts: Ein Fälscher schreibt dort seine eigene
 * Adresse hinein. Deshalb zählt zum Vergleich nur, was in früheren Dokumenten desselben Absenders steht. Was früher war,
 * entscheidet wie beim Konto auf Rechnungen die Nummer des Dokuments, denn ein Datum kann der Fälscher wählen.
 *
 * <p>Nur bei einer Kündigung zählt auch der Vertrag selbst. Er ist oft das erste Dokument, und wer dort eine falsche Adresse
 * hineinschreibt, hat nichts davon.
 */
@Component
public class Formularempfaenger implements Anhangpruefung {

    /**
     * @param herkunft woher die App die Adresse kennt
     * @param warnung was dagegen spricht. Fehlt, wenn sie zum Absender passt
     */
    public record Empfaengervorschlag(
            String adresse, List<Text> herkunft, @Nullable Text warnung) {}

    private record Fund(String adresse, Dokument dokument) {}

    private static final int VORSCHLAEGE_HOECHSTENS = 5;

    /** Die neuesten genügen. */
    private static final int FRUEHERE_HOECHSTENS = 200;

    /** Jeder Teil hat eine feste Höchstlänge, sonst rechnet es bei langen Texten ewig. */
    private static final Pattern ADRESSE = Pattern.compile("(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]{1,64}+@"
            + "(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,62})\\.){1,6}[A-Za-z]{2,24}(?![A-Za-z0-9-])");

    /** Dort kann jeder eine Adresse haben. Gleich ist dann nur dieselbe. */
    private static final Set<String> FREIE_ANBIETER = Set.of(
            "gmail.com",
            "googlemail.com",
            "gmx.de",
            "gmx.net",
            "gmx.at",
            "gmx.ch",
            "gmx.eu",
            "gmx.org",
            "gmx.info",
            "gmx.biz",
            "gmx.com",
            "web.de",
            "email.de",
            "mail.de",
            "mail.com",
            "t-online.de",
            "magenta.de",
            "freenet.de",
            "arcor.de",
            "vodafone.de",
            "vodafonemail.de",
            "1und1.de",
            "online.de",
            "outlook.de",
            "outlook.com",
            "hotmail.de",
            "hotmail.com",
            "live.de",
            "live.com",
            "msn.com",
            "yahoo.de",
            "yahoo.com",
            "ymail.com",
            "aol.de",
            "aol.com",
            "icloud.com",
            "me.com",
            "mac.com",
            "posteo.de",
            "posteo.net",
            "mailbox.org",
            "proton.me",
            "protonmail.com",
            "pm.me",
            "tutanota.com",
            "tutanota.de",
            "tuta.io",
            "tuta.com",
            "zoho.com",
            "yandex.com");

    private final JdbcClient jdbc;
    private final Dokumente dokumente;
    private final Posteingang posteingang;
    private final Formulare formulare;
    private final Formularerledigung erledigung;
    private final Unterschriftsregeln regeln;

    Formularempfaenger(
            JdbcClient jdbc,
            Dokumente dokumente,
            Posteingang posteingang,
            Formulare formulare,
            Formularerledigung erledigung,
            Unterschriftsregeln regeln) {
        this.jdbc = jdbc;
        this.dokumente = dokumente;
        this.posteingang = posteingang;
        this.formulare = formulare;
        this.erledigung = erledigung;
        this.regeln = regeln;
    }

    /** Was zum Absender passt, zuerst. Danach, was im Formular steht. Läuft mit {@code Zugriff.alsPerson}. */
    List<Empfaengervorschlag> vorschlaege(UUID ich, Dokument dokument) {
        return vorschlaege(ich, dokument, null);
    }

    /**
     * Wie für ein Formular, aber für ein Schreiben zu diesem Dokument. Läuft mit {@code Zugriff.alsPerson}.
     *
     * @param schreiben fehlt bei einem Formular
     */
    public List<Empfaengervorschlag> vorschlaege(UUID ich, Dokument dokument, @Nullable Schreibenart schreiben) {
        Map<String, List<Text>> herkunft = new LinkedHashMap<>();
        Set<String> eigene = eigene(ich);
        jdbc.sql("select nr, text from seite where dokument_id = ? and text like '%@%' order by nr")
                .param(dokument.id())
                .query(satz -> {
                    for (String adresse : adressen(satz.getString("text"))) {
                        merke(
                                herkunft,
                                adresse,
                                schreiben == null
                                        ? Text.von("formular.empfaenger.formular", "seite", satz.getInt("nr"))
                                        : Text.von("schreiben.empfaenger.dokument", "seite", satz.getInt("nr")));
                    }
                });
        for (var email : posteingang.zuDokumenten(ich, List.of(dokument.id()))) {
            merke(
                    herkunft,
                    email.empfaenger(),
                    schreiben == null ? Text.von("formular.empfaenger.email") : Text.von("schreiben.empfaenger.email"));
        }
        List<Fund> fruehere = belege(ich, dokument, schreiben);
        for (Fund fund : fruehere) {
            // Was im Dokument selbst steht, ist oben schon gemerkt.
            if (fund.dokument().id().equals(dokument.id())) {
                continue;
            }
            merke(
                    herkunft,
                    fund.adresse(),
                    Text.von(
                            "formular.empfaenger.dokument",
                            "titel",
                            fund.dokument().titel()));
        }
        return herkunft.entrySet().stream()
                .filter(eine -> !eigene.contains(eine.getKey()))
                .map(eine -> new Empfaengervorschlag(
                        eine.getKey(), eine.getValue(), warnung(eine.getKey(), dokument, fruehere, schreiben)))
                .sorted(Comparator.comparing(vorschlag -> vorschlag.warnung() != null))
                .limit(VORSCHLAEGE_HOECHSTENS)
                .toList();
    }

    private static void merke(Map<String, List<Text>> herkunft, String adresse, Text woher) {
        Postausgang.adresse(adresse)
                .map(gueltige -> gueltige.toLowerCase(Locale.ROOT))
                .ifPresent(gueltige -> {
                    List<Text> bisher = herkunft.computeIfAbsent(gueltige, neu -> new ArrayList<>());
                    // Aus früheren Dokumenten genügt das neueste.
                    if (bisher.stream().noneMatch(einer -> einer.schluessel().equals(woher.schluessel()))) {
                        bisher.add(woher);
                    }
                });
    }

    @Override
    public List<Text> warnungen(UUID ich, String empfaenger, Versandfassung fassung) {
        Dokument dokument = fassung.dokument();
        List<Text> warnungen = new ArrayList<>();
        Text fremd = warnung(empfaenger, dokument, belege(ich, dokument, fassung.schreiben()), fassung.schreiben());
        if (fremd != null) {
            warnungen.add(fremd);
        }
        if (fassung.schreiben() != null) {
            return warnungen;
        }
        formulare.zu(dokument.id()).ifPresent(formular -> {
            if (regeln.verlangtOriginal(formular)) {
                warnungen.add(Text.von("versand.warnung.original", "titel", dokument.titel()));
            }
            // Liegt die Fassung schon beim Original, ist es natürlich erledigt.
            if (fassung.entwurf()
                    && erledigung.zu(dokument.id(), formular.datei().sha256()).isPresent()) {
                warnungen.add(Text.von("versand.warnung.erledigt", "titel", dokument.titel()));
            }
        });
        return warnungen;
    }

    private static @Nullable Text warnung(
            String adresse, Dokument dokument, List<Fund> fruehere, @Nullable Schreibenart schreiben) {
        if (dokument.absender() == null) {
            return Text.von("versand.warnung.ohneAbsender", "adresse", adresse, "titel", dokument.titel());
        }
        if (fruehere.isEmpty()) {
            return schreiben == null
                    ? Text.von("versand.warnung.ungeprueft", "adresse", adresse, "absender", dokument.absender())
                    : Text.von(
                            "versand.warnung.ungeprueftZuSchreiben",
                            "adresse",
                            adresse,
                            "absender",
                            dokument.absender());
        }
        if (fruehere.stream().anyMatch(fund -> passt(adresse, fund.adresse()))) {
            return null;
        }
        String bekannt = fruehere.getFirst().adresse();
        String quelle = fruehere.getFirst().dokument().titel();
        return schreiben == null
                ? Text.von(
                        "versand.warnung.fremd",
                        "adresse",
                        adresse,
                        "absender",
                        dokument.absender(),
                        "bekannt",
                        bekannt,
                        "quelle",
                        quelle)
                : Text.von(
                        "versand.warnung.fremdZuSchreiben",
                        "adresse",
                        adresse,
                        "absender",
                        dokument.absender(),
                        "bekannt",
                        bekannt,
                        "quelle",
                        quelle);
    }

    /** Dieselbe Adresse oder eine derselben Firma oder Behörde, auch unter einer Unterdomain. */
    static boolean passt(String adresse, String bekannte) {
        if (adresse.equalsIgnoreCase(bekannte)) {
            return true;
        }
        String eine = domain(adresse);
        String andere = domain(bekannte);
        return !FREIE_ANBIETER.contains(eine)
                && !FREIE_ANBIETER.contains(andere)
                && (eine.equals(andere) || eine.endsWith("." + andere) || andere.endsWith("." + eine));
    }

    private static String domain(String adresse) {
        return adresse.substring(adresse.lastIndexOf('@') + 1).toLowerCase(Locale.ROOT);
    }

    static List<String> adressen(String text) {
        return ADRESSE.matcher(text)
                .results()
                .map(treffer -> treffer.group().replaceFirst("^\\.+", ""))
                .distinct()
                .toList();
    }

    /**
     * Aus Dokumenten, die vor dem Formular und nicht mit derselben E-Mail kamen, das neueste zuerst. Andere Formulare und
     * was mit ihnen kam, zählen nicht: Sonst machte eine Fälschung die nächste glaubwürdig. Bei einer Kündigung kommt der
     * Vertrag dazu.
     */
    private List<Fund> belege(UUID ich, Dokument dokument, @Nullable Schreibenart schreiben) {
        if (dokument.absender() == null) {
            return List.of();
        }
        List<UUID> ids = jdbc.sql("""
                        select d.id from dokument d join absender a on a.id = d.absender_id
                         where %s = %s and %s <> '' and (:mitDiesem and d.id = :dokument or d.nummer < :nummer
                           and not exists (select from formular f where f.dokument_id = d.id)
                           and not exists (select from email_dokument e join email_dokument f on f.email_id = e.email_id
                                            where e.dokument_id = d.id and (f.dokument_id = :dokument
                                              or exists (select from formular x where x.dokument_id = f.dokument_id))))
                         order by d.nummer desc limit :hoechstens
                        """.formatted(
                                Absendernamen.vergleichbar("a.name"),
                                Absendernamen.vergleichbar("cast(:absender as text)"),
                                Absendernamen.vergleichbar("a.name")))
                .param("mitDiesem", schreiben == Schreibenart.KUENDIGUNG)
                .param("nummer", dokument.nummer())
                .param("absender", dokument.absender())
                .param("dokument", dokument.id())
                .param("hoechstens", FRUEHERE_HOECHSTENS)
                .query(UUID.class)
                .list();
        // Der Zeilenschutz lässt nichts anderes durch. Er soll aber nur das zweite Netz sein.
        Map<UUID, Dokument> sichtbar = ids.isEmpty()
                ? Map.of()
                : dokumente.finde(ich, ids).stream().collect(Collectors.toMap(Dokument::id, Function.identity()));
        if (sichtbar.isEmpty()) {
            return List.of();
        }
        List<Fund> funde = new ArrayList<>();
        for (var email : posteingang.zuDokumenten(ich, sichtbar.keySet())) {
            for (UUID id : email.dokumente()) {
                if (email.adresse() != null && sichtbar.containsKey(id)) {
                    funde.add(new Fund(email.adresse(), sichtbar.get(id)));
                }
            }
        }
        jdbc.sql("""
                        select dokument_id, text from seite where dokument_id = any (?) and text like '%@%'
                         order by dokument_id, nr
                        """).param(array(sichtbar.keySet())).query(satz -> {
            Dokument quelle = sichtbar.get(satz.getObject("dokument_id", UUID.class));
            adressen(satz.getString("text")).forEach(adresse -> funde.add(new Fund(adresse, quelle)));
        });
        Set<String> eigene = eigene(ich);
        return funde.stream()
                .filter(fund -> !eigene.contains(fund.adresse().toLowerCase(Locale.ROOT)))
                .sorted(Comparator.comparing((Fund fund) -> fund.dokument().nummer())
                        .reversed())
                .toList();
    }

    private static UUID[] array(Collection<UUID> ids) {
        return ids.toArray(UUID[]::new);
    }

    /** In Briefen steht oft auch die Adresse der Person selbst. */
    private Set<String> eigene(UUID ich) {
        return jdbc.sql("""
                        select lower(name) from quelle where person_id = :ich and art = 'postfach'
                        union select lower(wert) from stammdatum where person_id = :ich and art = 'email'
                        """).param("ich", ich).query(String.class).set();
    }
}
