package io.github.damaurer.wuehlmaus.assistent;

import static java.util.stream.Collectors.toMap;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Aendern;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Umhaengen;
import io.github.damaurer.wuehlmaus.fakten.Umhaengen.Inhaber;
import io.github.damaurer.wuehlmaus.fakten.Umhaengen.Wem;
import io.github.damaurer.wuehlmaus.personen.Konten;
import io.github.damaurer.wuehlmaus.personen.Konten.Mitglied;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Ordnet die Nummer, die die App zuletzt genannt hat, jemand anderem zu. */
@Component
class NummerUmhaengen implements Aendern {

    private static final String BEISPIEL = "Die IBAN gehört niemandem von uns.";

    private static final String NUMMER = "(?:" + Faktfrage.SACHE + "|nummer)";
    private static final String DIE_NUMMER = "(?:die|diese|meine|unsere) (?<sache>" + NUMMER + ")";
    private static final String NEIN = "(?:nein|halt|stopp|falsch)?[,.!:]? ?";
    /** Leitet ein, wem sie stattdessen gehört. */
    private static final String SONDERN = "[,;.:–-]* (?:sondern |denn )?(?:(?:die|sie|das|diese|es|die " + NUMMER
            + ") (?:gehört|ist) |(?:gehört|ist) )?";

    /** Nennen die Nummer ausdrücklich. Fehlt {@code wem}, fragt die App nach. */
    private static final List<Pattern> NUMMER_GENANNT = Auftrag.muster(
            NEIN + "(?:das|dies|die|sie) ist (?:aber |doch |gar )?nicht (?:meine|unsere|die von mir|die meine|[^ ,]+)"
                    + " (?<sache>" + NUMMER + ")(?:" + SONDERN + "(?<wem>.+))?",
            NEIN + DIE_NUMMER + " gehört (?:aber |doch |gar )?nicht (?:zu )?[^ ,]+(?:,? sondern (?<wem>.+))?",
            NEIN + DIE_NUMMER + " ist (?:aber |doch |gar )?nicht (?:meine|unsere|von mir|von uns)(?:" + SONDERN
                    + "(?<wem>.+))?",
            NEIN + DIE_NUMMER + " gehört (?<wem>(?!(?:aber |doch |gar )?nicht ).+)",
            Auftrag.BITTE + "(?:ordne|weise) (?:bitte )?" + DIE_NUMMER + " (?:bitte )?(?<wem>.+) zu");

    /** „Die gehört Max“ bezieht sich nur nach einer Antwort mit einer Nummer darauf. */
    private static final List<Pattern> NUR_DANACH = Auftrag.muster(
            NEIN + "(?:die|sie|diese) gehört (?:aber |doch |gar )?nicht (?:zu )?[^ ,]+(?:,? sondern (?<wem>.+))?",
            NEIN + "(?:die|sie|diese) gehört (?<wem>(?!(?:aber |doch |gar )?nicht ).+)");

    /** Kann auch etwas anderes heißen und gilt nur mit einer bekannten Person. */
    private static final List<Pattern> MIT_PERSON = Auftrag.muster(
            NEIN + "(?:das|dies) ist (?:aber |doch )?die (?<sache>" + NUMMER + ") (?<wem>(?:von|vom|des|der) .+)",
            NEIN + "(?:das|dies) ist (?:aber |doch )?(?<wem>[^ ,]+) (?<sache>" + NUMMER + ")");

    private static final Pattern UEBERALL = Pattern.compile(
            ",? (?:überall|in allen dokumenten|auch in (?:den |allen )?anderen dokumenten)$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern NIEMAND =
            Pattern.compile("(?:.* )?(?:niemand(?:em|en)?|jemand(?:em)? ander\\w+|keine[mr]? von uns)(?: .*)?");
    private static final Pattern BESITZER =
            Pattern.compile("(?:den|dem|der|die)? ?besitzer(?:n|in|innen)?(?: (?:des|vom|von dem) dokuments?)?");
    private static final Pattern BEGLEITER = Pattern.compile("^(?:(?:von|vom|zu|zum|zur|an|für|die|der|dem|den) )+");
    private static final Pattern ICH = Pattern.compile("mir|mich|ich|mein|meine");
    private static final Pattern ALLE = Pattern.compile("(?:uns )?allen(?: zusammen)?");
    private static final Pattern BEIDE = Pattern.compile("(?:uns )?beiden(?: zusammen)?");
    /** Wer so genannt ist, hat vielleicht ein Konto. Unter welchem Namen, weiß die App nicht. */
    private static final Pattern VERWANDT = Pattern.compile("(?:.* )?(?:frau|mann|ehe\\w+|partner\\w*|sohn|tochter"
            + "|kind\\w*|mutter|mama|vater|papa|eltern|bruder|schwester|oma|opa|freund\\w*|uns)(?: .*)?");
    /** „dem Vermieter“, „der Firma Nagel“ */
    private static final Pattern FREMD =
            Pattern.compile("(?:dem|der|den|des|vom|zum|zur|einem|einer|meinem|meiner|unserem|unserer) .+");

    private static final int HOECHSTENS = 300;

    /**
     * @param sache wie die Nummer in der Nachricht heißt, fehlt bei „die gehört …“
     * @param wem fehlt, wenn nur dasteht, wem sie nicht gehört
     */
    private record Wunsch(@Nullable String sache, @Nullable String wem, boolean nurMitPerson) {}

    private final Faktenauskunft fakten;
    private final Umhaengen umhaengen;
    private final Konten konten;

    NummerUmhaengen(Faktenauskunft fakten, Umhaengen umhaengen, Konten konten) {
        this.fakten = fakten;
        this.umhaengen = umhaengen;
        this.konten = konten;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                BEISPIEL,
                "Das ist nicht meine IBAN, die gehört dem Vermieter",
                "Nein, das ist nicht meine Steuernummer!",
                "Die Steuernummer gehört nicht mir, sondern Max",
                "Ordne die Nummer Erika zu");
    }

    /** Ob es um eine Nummer geht und nicht um das Dokument, in dem sie steht. */
    static boolean meint(Auftrag auftrag) {
        Wunsch wunsch = wunsch(auftrag);
        return wunsch != null && !wunsch.nurMitPerson();
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        Wunsch wunsch = wunsch(auftrag);
        if (wunsch == null) {
            return null;
        }
        Inhaber neu = wunsch.wem() == null ? null : inhaber(auftrag.ich(), wunsch.wem());
        if (wunsch.nurMitPerson() && (neu == null || neu.wem() != Wem.PERSONEN)) {
            return null;
        }
        Fund fund = gemeint(auftrag, wunsch.sache());
        if (fund == null) {
            return new Vorbereitung(Text.von("chat.umhaengen.welche"), null, List.of());
        }
        if (neu == null) {
            List<String> namen =
                    konten.mitglieder().stream().map(Mitglied::name).toList();
            return new Vorbereitung(
                    Text.von("chat.umhaengen.wem", "beispiel", BEISPIEL, "personen", String.join(", ", namen)),
                    null,
                    List.of());
        }
        try {
            return new Vorbereitung(
                    Text.von("chat.vorbereitet"),
                    umhaengen.plane(
                            auftrag.ich(),
                            fund,
                            neu,
                            UEBERALL.matcher(auftrag.text()).find(),
                            "„" + auftrag.text() + ", überall“"),
                    List.of(fund.dokument()));
        } catch (Abgelehnt e) {
            return new Vorbereitung(e.text(), null, List.of(fund.dokument()));
        }
    }

    private static @Nullable Wunsch wunsch(Auftrag auftrag) {
        if (auftrag.text().length() > HOECHSTENS) {
            return null;
        }
        String text = UEBERALL.matcher(auftrag.text()).replaceFirst("");
        for (Pattern muster : NUMMER_GENANNT) {
            Matcher treffer = muster.matcher(text);
            if (treffer.matches()) {
                return new Wunsch(treffer.group("sache"), treffer.group("wem"), false);
            }
        }
        if (!auftrag.genannte().isEmpty()) {
            for (Pattern muster : NUR_DANACH) {
                Matcher treffer = muster.matcher(text);
                if (treffer.matches()) {
                    return new Wunsch(null, treffer.group("wem"), false);
                }
            }
        }
        for (Pattern muster : MIT_PERSON) {
            Matcher treffer = muster.matcher(text);
            if (treffer.matches()) {
                return new Wunsch(treffer.group("sache"), treffer.group("wem"), true);
            }
        }
        return null;
    }

    /** @return {@code null}, wenn die App zuletzt keine oder mehrere solche Nummern genannt hat */
    private @Nullable Fund gemeint(Auftrag auftrag, @Nullable String sache) {
        if (auftrag.genannte().size() != 1) {
            return null;
        }
        Fund fund = fakten.fund(auftrag.ich(), auftrag.genannte().getFirst().angabe());
        Faktfrage genannt = sache == null ? null : Faktfrage.aus(sache);
        return fund == null
                        || genannt != null && genannt.art() != fund.kennung().art()
                ? null
                : fund;
    }

    /** @return {@code null}, wenn nicht sicher ist, wer gemeint ist */
    private @Nullable Inhaber inhaber(UUID ich, String wem) {
        Map<UUID, String> personen = konten.mitglieder().stream().collect(toMap(Mitglied::id, Mitglied::name));
        String text = wem.toLowerCase(Locale.GERMAN)
                .replaceAll("[^\\p{L}\\p{N}'’&,-]+", " ")
                .strip();
        if (NIEMAND.matcher(text).matches()) {
            return new Inhaber(Wem.NIEMAND);
        }
        if (BESITZER.matcher(text).matches()) {
            return new Inhaber(Wem.BESITZER);
        }
        if (ALLE.matcher(text).matches()
                || personen.size() == 2 && BEIDE.matcher(text).matches()) {
            return new Inhaber(Wem.PERSONEN, List.copyOf(personen.keySet()));
        }
        Map<String, UUID> namen = Ortsangabe.namen(personen);
        List<UUID> genannt = new ArrayList<>();
        boolean unbekannt = false;
        for (String teil : text.split(" und |\\s*[,&]\\s*")) {
            String name = BEGLEITER.matcher(teil.strip()).replaceFirst("");
            UUID person = ICH.matcher(name).matches() ? ich : person(namen, name);
            if (person == null) {
                unbekannt = true;
            } else {
                genannt.add(person);
            }
        }
        if (!unbekannt) {
            return new Inhaber(Wem.PERSONEN, genannt);
        }
        return genannt.isEmpty()
                        && FREMD.matcher(text).matches()
                        && !VERWANDT.matcher(text).matches()
                ? new Inhaber(Wem.NIEMAND)
                : null;
    }

    /** Auch im Genitiv, zum Beispiel „Annas“ oder „Max'“. */
    private static @Nullable UUID person(Map<String, UUID> namen, String wort) {
        UUID genau = namen.get(wort);
        return genau != null ? genau : namen.get(wort.replaceFirst("(?:['’]s?|s)$", ""));
    }
}
