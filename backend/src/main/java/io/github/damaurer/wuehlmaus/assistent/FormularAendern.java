package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Aendern;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.formulare.Feldaenderung;
import io.github.damaurer.wuehlmaus.formulare.Feldaenderung.Gemeint;
import io.github.damaurer.wuehlmaus.formulare.OffeneFormulare;
import io.github.damaurer.wuehlmaus.formulare.OffeneFormulare.OffenesFormular;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdatenart;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Ändert eine Angabe in einem vorausgefüllten Formular: „Trag die neue IBAN ein“. Ohne Dokument ist das aus der vorigen
 * Antwort gemeint, sonst das einzige offene.
 */
@Component
class FormularAendern implements Aendern {

    private static final String BEISPIEL = "Trag die neue IBAN in Dokument 12 ein";

    private static final String WELCHE = "(?:(?<welche>neue[nrs]?|aktuelle[nrs]?|jetzige[nrs]?|richtige[nrs]?"
            + "|alte[nrs]?|frühere[nrs]?|vorige[nrs]?|vorherige[nrs]?|bisherige[nrs]?) )?";

    private static final List<Pattern> MUSTER = Auftrag.muster(
            Auftrag.BITTE
                    + "(?:trage?|setze?|schreibe?|füge?) (?:mir )?(?:dort |da |hier )?(?:bitte )?(?:dort |da |hier )?"
                    + "(?<wessen>die|den|das|eine|meine?n?) " + WELCHE + Angabenwort.SACHE
                    + "(?:[: ]+(?<wert>[^ :].*?))??(?: (?:in|ins) (?<was>.+?))? ein",
            Auftrag.BITTE + "(?:mir )?(?:dort |da |hier |bitte )?(?<wessen>die|den|das|eine|meine?n?) " + WELCHE
                    + Angabenwort.SACHE
                    + "(?:[: ]+(?<wert>[^ :].*?))??(?: (?:in|ins) (?<was>.+?))? ein(?:tragen|setzen)",
            Auftrag.BITTE + "(?:nimm|nehme|verwende|benutze) (?:mir )?(?:dort |da |hier |bitte )?"
                    + "(?<wessen>die|den|das|eine|meine?n?) " + WELCHE + Angabenwort.SACHE
                    + "(?<wert>)(?: (?:in|im|für) (?<was>.+?))?");

    private static final Pattern FRUEHER = Pattern.compile("(?iu)(alte|frühere|vorige|vorherige|bisherige).*");

    private static final Pattern DAS_FORMULAR = Pattern.compile("(?iu)(?:(?:das|dem|dieses|diesem) )?formular");

    private final Dokumente dokumente;
    private final OffeneFormulare formulare;
    private final Feldaenderung aenderung;

    FormularAendern(Dokumente dokumente, OffeneFormulare formulare, Feldaenderung aenderung) {
        this.dokumente = dokumente;
        this.formulare = formulare;
        this.aenderung = aenderung;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Trag die neue IBAN ein",
                BEISPIEL,
                "Trag die alte Anschrift ein",
                "Setz die Telefonnummer 030 23125 110 ins Formular ein",
                "Nimm die alte IBAN");
    }

    @Override
    public @Nullable Vorbereitung bereiteVor(Auftrag auftrag) {
        return MUSTER.stream()
                .map(muster -> muster.matcher(auftrag.text()))
                .filter(Matcher::matches)
                .findFirst()
                .map(treffer -> bereiteVor(auftrag, treffer))
                .orElse(null);
    }

    private @Nullable Vorbereitung bereiteVor(Auftrag auftrag, Matcher treffer) {
        String was = treffer.group("was");
        String wert = treffer.group("wert");
        boolean mitWert = wert != null && !wert.isEmpty();
        if (was == null && mitWert && treffer.group("wessen").toLowerCase().startsWith("mein")) {
            return null; // „Trag meine IBAN DE… ein“ gehört zu den eigenen Angaben.
        }
        boolean ohneBezug = was == null || DAS_FORMULAR.matcher(was).matches();
        List<Dokument> offene = formulare.liste(auftrag.ich(), Vorfilter.FUER_MICH).stream()
                .map(OffenesFormular::dokument)
                .toList();
        List<Dokument> gemeint = Dokumentbezug.aus(ohneBezug ? null : was).findeEigeneZuerst(dokumente, auftrag);
        if (ohneBezug) {
            List<Dokument> vorige = gemeint.stream()
                    .filter(dokument ->
                            offene.stream().anyMatch(eines -> eines.id().equals(dokument.id())))
                    .toList();
            gemeint = vorige.isEmpty() ? offene : vorige;
            if (gemeint.isEmpty()) {
                return new Vorbereitung(Text.von("chat.formular.keinOffenes"), null, List.of());
            }
        }
        if (gemeint.isEmpty()) {
            return new Vorbereitung(Dokumentbezug.unbekannt(BEISPIEL), null, List.of());
        }
        if (gemeint.size() > 1) {
            return new Vorbereitung(Dokumentbezug.welches(gemeint, BEISPIEL), null, Dokumentbezug.genannt(gemeint));
        }
        Dokument dokument = gemeint.getFirst();
        if (!formulare.istOffen(auftrag.ich(), dokument.nummer())) {
            return new Vorbereitung(
                    Text.von("chat.formular.nichtOffen", "titel", dokument.titel()), null, List.of(dokument));
        }
        Stammdatenart art = Angabenwort.art(treffer.group("sache"));
        String welche = treffer.group("welche");
        try {
            return new Vorbereitung(
                    Text.von("chat.vorbereitet"),
                    aenderung.plane(
                            auftrag.ich(),
                            dokument.nummer(),
                            art,
                            mitWert ? Dokumentbezug.ohneZitat(wert.strip()) : null,
                            welche != null && FRUEHER.matcher(welche).matches()
                                    ? Gemeint.FRUEHERER
                                    : Gemeint.AKTUELLER),
                    List.of(dokument));
        } catch (Abgelehnt e) {
            return new Vorbereitung(e.text(), null, List.of(dokument));
        }
    }
}
