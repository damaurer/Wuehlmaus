package io.github.damaurer.wuehlmaus.notfall;

import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.notfall.Notfalleintraege.Einrichtung;
import io.github.damaurer.wuehlmaus.notfall.Notfalleintraege.Kandidat;
import io.github.damaurer.wuehlmaus.notfall.Notfalleintraege.Stand;
import io.github.damaurer.wuehlmaus.notfall.Notfalleintraege.Wunsch;
import io.github.damaurer.wuehlmaus.notfall.Notfallregeln.Urteil;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben;
import io.github.damaurer.wuehlmaus.stammdaten.AktuelleAngaben.Angabenwert;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdatenart;
import io.github.damaurer.wuehlmaus.texte.Seitenansicht;
import io.github.damaurer.wuehlmaus.texte.Seitenansicht.Inhalt;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertragsstamm;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Was Angehörige im Notfall brauchen, je Person ihr Teil. Die App stellt ihn bei jedem Lesen aus den Dokumenten zusammen,
 * die die Person sehen darf. Gespeichert ist nur, was sie dazu gesagt hat.
 */
@Component
public class Notfallmappen {

    public enum Eintragszustand {
        /** Die Person hat es aufgenommen */
        AUFGENOMMEN,
        /** Die App hat es von selbst aufgenommen */
        GESAMMELT,
        /** Vielleicht gehört es dazu, das entscheidet die Person */
        VORGESCHLAGEN,
        /** Gehört dazu, ist aber beschränkt, und die Person hat es nicht eigens eingeschaltet */
        ZURUECKGEHALTEN,
        AUSGESCHLOSSEN
    }

    /**
     * @param name wie es in der Mappe heißt, bei Verträgen deren Name
     * @param nummer des Vertrags oder des Kontos. Fehlt, wenn keine feststeht oder sie nur aus Zurückgehaltenem kommt,
     *     ebenso {@code imMonat}
     * @param beschraenkt nicht alle in der Wühlmaus sehen das Dokument
     * @param kopie es liegt der Mappe bei
     * @param neueres Nummer eines neueren Dokuments derselben Art, wenn die Person dieses selbst aufgenommen hat
     */
    public record Notfalleintrag(
            Dokument dokument,
            Notfallthema thema,
            Eintragszustand zustand,
            String name,
            @Nullable String nummer,
            @Nullable BigDecimal imMonat,
            boolean beschraenkt,
            boolean kopie,
            @Nullable Long neueres) {}

    /** @param ungeprueft von einem Bild abgelesen */
    public record Personenangabe(Stammdatenart art, String wert, boolean ungeprueft) {}

    /** @param eintraege in der Mappe, ohne Vorschläge und Zurückgehaltenes */
    public record Themenliste(Notfallthema thema, List<Notfalleintrag> eintraege) {}

    /**
     * @param eingerichtet sonst ist alles andere leer
     * @param zugangsdaten wo sie liegen, nie sie selbst
     * @param haushalt der Teil steht auch in der Mappe des Haushalts
     * @param themen nur solche mit Einträgen
     */
    public record Notfallmappe(
            boolean eingerichtet,
            @Nullable String zugangsdaten,
            @Nullable String hinweise,
            boolean haushalt,
            List<Personenangabe> angaben,
            List<Themenliste> themen,
            List<Notfalleintrag> vorschlaege,
            List<Notfalleintrag> zurueckgehaltene,
            List<Notfalleintrag> ausgeschlossene) {

        static final Notfallmappe KEINE =
                new Notfallmappe(false, null, null, false, List.of(), List.of(), List.of(), List.of(), List.of());

        /** Wie viele Einträge in der Mappe sind. */
        public int anzahl() {
            return themen.stream().mapToInt(liste -> liste.eintraege().size()).sum();
        }
    }

    /**
     * Was für ein einzelnes Dokument gilt.
     *
     * @param zustand fehlt, wenn es nicht hineinzugehören scheint, ebenso {@code thema}
     * @param erlaubt ob die Person es überhaupt aufnehmen kann. Was nur anderen gehört, nehmen diese selbst auf
     */
    record Eintragsauskunft(
            boolean eingerichtet,
            @Nullable Eintragszustand zustand,
            @Nullable Notfallthema thema,
            boolean kopie,
            boolean beschraenkt,
            boolean erlaubt) {}

    /**
     * Mehrere Dokumente, von denen in der Mappe nur eines steht, zum Beispiel die Auszüge eines Kontos.
     *
     * @param mitglieder das neueste zuerst
     */
    private record Gruppe(Urteil urteil, @Nullable Vertragsstamm vertrag, List<Kandidat> mitglieder) {}

    static final int KOPIE_SEITEN = 20;
    static final int KOPIEN_SEITEN = 60;

    /** Danach gibt es das Konto vielleicht nicht mehr. */
    private static final int MONATE_OHNE_AUSZUG = 24;

    private static final int TEXT_HOECHSTENS = 2000;

    /** Ohne Steuernummer und Ausweisnummer: Sie helfen Angehörigen nicht, Fremden aber schon. */
    private static final List<Stammdatenart> ANGABEN = List.of(
            Stammdatenart.GEBURTSDATUM,
            Stammdatenart.GEBURTSORT,
            Stammdatenart.ANSCHRIFT,
            Stammdatenart.TELEFON,
            Stammdatenart.KRANKENVERSICHERTENNUMMER,
            Stammdatenart.SOZIALVERSICHERUNGSNUMMER,
            Stammdatenart.STEUER_ID,
            Stammdatenart.IBAN);

    private final Notfalleintraege eintraege;
    private final Dokumente dokumente;
    private final Vertraege vertraege;
    private final AktuelleAngaben angaben;
    private final Seitenansicht ansicht;
    private final Clock uhr;

    Notfallmappen(
            Notfalleintraege eintraege,
            Dokumente dokumente,
            Vertraege vertraege,
            AktuelleAngaben angaben,
            Seitenansicht ansicht,
            Clock uhr) {
        this.eintraege = eintraege;
        this.dokumente = dokumente;
        this.vertraege = vertraege;
        this.angaben = angaben;
        this.ansicht = ansicht;
        this.uhr = uhr;
    }

    /** Der Teil dieser Person. Läuft mit ihren Rechten. */
    public Notfallmappe zeige(UUID ich) {
        Optional<Einrichtung> einrichtung = eintraege.einrichtung(ich);
        if (einrichtung.isEmpty()) {
            return Notfallmappe.KEINE;
        }
        List<Notfalleintrag> alle = eintraege(ich);
        Map<Notfallthema, List<Notfalleintrag>> jeThema = new EnumMap<>(Notfallthema.class);
        alle.stream()
                .filter(eintrag -> eintrag.zustand() == Eintragszustand.AUFGENOMMEN
                        || eintrag.zustand() == Eintragszustand.GESAMMELT)
                .forEach(eintrag -> jeThema.computeIfAbsent(eintrag.thema(), thema -> new ArrayList<>())
                        .add(eintrag));
        return new Notfallmappe(
                true,
                einrichtung.get().zugangsdaten(),
                einrichtung.get().hinweise(),
                einrichtung.get().haushalt(),
                angaben(ich),
                jeThema.entrySet().stream()
                        .map(eines -> new Themenliste(eines.getKey(), eines.getValue()))
                        .toList(),
                mit(alle, Eintragszustand.VORGESCHLAGEN),
                mit(alle, Eintragszustand.ZURUECKGEHALTEN),
                mit(alle, Eintragszustand.AUSGESCHLOSSEN));
    }

    /** Richtet die Mappe ein oder ändert, was für sie als Ganzes gilt. */
    void richteEin(UUID ich, @Nullable String zugangsdaten, @Nullable String hinweise, boolean haushalt) {
        eintraege.richteEin(ich, new Einrichtung(bereinigt(zugangsdaten), bereinigt(hinweise), haushalt));
    }

    void loeseAuf(UUID ich) {
        eintraege.loeseAuf(ich);
    }

    /** Wirft {@link io.github.damaurer.wuehlmaus.api.NichtGefunden}, wenn die Person das Dokument nicht sehen darf. */
    Eintragsauskunft zu(UUID ich, long nummer) {
        Dokument dokument = dokumente.finde(ich, nummer);
        boolean eingerichtet = eintraege.einrichtung(ich).isPresent();
        Kandidat eines = kandidat(ich, dokument);
        Optional<Notfalleintrag> eintrag = eingerichtet
                ? eintraege(ich).stream()
                        .filter(e -> e.dokument().id().equals(dokument.id()))
                        .findFirst()
                : Optional.empty();
        return new Eintragsauskunft(
                eingerichtet,
                eintrag.map(Notfalleintrag::zustand).orElse(null),
                eintrag.map(Notfalleintrag::thema).orElse(null),
                eines.stand().kopie(),
                eines.beschraenkt(),
                !eines.fremdes() && (!eines.beschraenkt() || eines.eigenes()));
    }

    /**
     * @param thema {@code null} für das, was die App erkennt
     * @param beschraenktes auch wenn das Dokument beschränkt ist. Ohne das lehnt die App ein solches ab
     */
    void entscheide(
            UUID ich, long nummer, Wunsch wunsch, @Nullable Notfallthema thema, boolean kopie, boolean beschraenktes) {
        Dokument dokument = dokumente.finde(ich, nummer);
        Kandidat eines = kandidat(ich, dokument);
        if (wunsch == Wunsch.AUFNEHMEN) {
            if (eines.fremdes() || eines.beschraenkt() && !eines.eigenes()) {
                throw abgelehnt(HttpStatus.FORBIDDEN, Text.von("notfall.fehler.fremd"));
            }
            if (eines.beschraenkt() && !beschraenktes) {
                throw abgelehnt(HttpStatus.BAD_REQUEST, Text.von("notfall.fehler.beschraenkt"));
            }
            if (kopie && !eines.stand().kopie()) {
                pruefeKopie(ich, dokument);
            }
        }
        // Wird es erst später beschränkt, soll es nicht still in der Mappe bleiben.
        eintraege.setze(ich, dokument.id(), new Stand(wunsch, thema, kopie, eines.beschraenkt() && beschraenktes));
    }

    /** Lieber gleich ablehnen, als später still etwas weglassen. */
    private void pruefeKopie(UUID ich, Dokument dokument) {
        Inhalt inhalt = ansicht.inhalt(ich, dokument.nummer());
        if (inhalt.ergebnis() == null || inhalt.seiten() == 0) {
            throw abgelehnt(HttpStatus.BAD_REQUEST, Text.von("notfall.fehler.kopieLeer"));
        }
        if (inhalt.seiten() > KOPIE_SEITEN || inhalt.unvollstaendig()) {
            throw abgelehnt(HttpStatus.BAD_REQUEST, Text.von("notfall.fehler.kopieZuLang", "hoechstens", KOPIE_SEITEN));
        }
        List<UUID> mitKopie = eintraege.kandidaten(ich, List.of()).stream()
                .filter(eines -> eines.stand().kopie())
                .map(Kandidat::id)
                .toList();
        int bisher = dokumente.finde(ich, mitKopie).stream()
                .mapToInt(eines -> ansicht.inhalt(ich, eines.nummer()).seiten())
                .sum();
        if (bisher + inhalt.seiten() > KOPIEN_SEITEN) {
            throw abgelehnt(
                    HttpStatus.BAD_REQUEST, Text.von("notfall.fehler.kopienZuViele", "hoechstens", KOPIEN_SEITEN));
        }
    }

    private Kandidat kandidat(UUID ich, Dokument dokument) {
        return eintraege.zu(ich, Set.of(dokument.id())).getFirst();
    }

    private List<Notfalleintrag> eintraege(UUID ich) {
        Vorfilter meine = Vorfilter.von(ich);
        List<Vertragsstamm> laufende = vertraege.laufendeMitQuellen(ich, meine);
        List<Kandidat> alle = eintraege.kandidaten(
                ich, laufende.stream().flatMap(v -> v.quellen().stream()).toList());
        Map<UUID, Kandidat> jeId = alle.stream().collect(toMap(Kandidat::id, Function.identity()));
        List<UUID> ids = List.copyOf(jeId.keySet());
        // Der Zeilenschutz lässt nichts anderes durch. Er soll aber nur das zweite Netz sein.
        Map<UUID, Dokument> sichtbar =
                dokumente.finde(ich, ids).stream().collect(toMap(Dokument::id, Function.identity()));
        Set<UUID> eigene =
                dokumente.finde(ich, ids, meine).stream().map(Dokument::id).collect(toSet());

        List<Gruppe> gruppen = new ArrayList<>();
        Set<UUID> imVertrag = new HashSet<>();
        for (Vertragsstamm stamm : laufende) {
            List<Kandidat> mitglieder = stamm.quellen().stream()
                    .map(jeId::get)
                    .filter(Objects::nonNull)
                    .toList();
            Kandidat haupt = jeId.get(stamm.vertrag().dokument().id());
            if (haupt != null) {
                mitglieder.forEach(eines -> imVertrag.add(eines.id()));
                gruppen.add(new Gruppe(
                        new Urteil(
                                Notfallregeln.thema(
                                        haupt.merkmale().kategorie(),
                                        stamm.vertrag().name(),
                                        haupt.merkmale().absender()),
                                true),
                        stamm,
                        mitglieder));
            }
        }
        gruppen.addAll(ohneVertrag(alle.stream()
                .filter(eines -> eigene.contains(eines.id()) && !imVertrag.contains(eines.id()))
                .toList()));

        List<Notfalleintrag> ergebnis = new ArrayList<>();
        Set<UUID> erledigt = new HashSet<>();
        for (Gruppe gruppe : gruppen) {
            gruppe.mitglieder().forEach(eines -> erledigt.add(eines.id()));
            ergebnis.addAll(eintraege(gruppe, sichtbar));
        }
        // Von Hand aufgenommen, obwohl die App nichts darin erkennt.
        alle.stream()
                .filter(eines -> !erledigt.contains(eines.id())
                        && sichtbar.containsKey(eines.id())
                        && !eines.fremdes()
                        && eines.stand().wunsch() != Wunsch.OFFEN)
                .forEach(eines -> ergebnis.addAll(eintraege(
                        new Gruppe(new Urteil(Notfallthema.WICHTIGES, true), null, List.of(eines)), sichtbar)));
        return ergebnis.stream()
                .sorted(Comparator.comparing(Notfalleintrag::thema)
                        .thenComparing(Notfalleintrag::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(eintrag -> eintrag.dokument().nummer()))
                .toList();
    }

    /** Von mehreren gleichartigen reicht das neueste. Vollmachten bleiben einzeln, dort kann jede zählen. */
    private Collection<Gruppe> ohneVertrag(List<Kandidat> kandidaten) {
        LocalDate grenze = LocalDate.now(uhr).minusMonths(MONATE_OHNE_AUSZUG);
        Map<List<Object>, List<Kandidat>> gruppen = new LinkedHashMap<>();
        Map<List<Object>, Urteil> urteile = new HashMap<>();
        for (Kandidat eines : kandidaten) {
            Optional<Urteil> urteil = eines.istKontoauszug()
                    ? Optional.of(new Urteil(
                            Notfallthema.KONTEN,
                            eines.datum() != null && !eines.datum().isBefore(grenze)))
                    : Notfallregeln.urteile(eines.merkmale());
            if (urteil.isEmpty()) {
                continue;
            }
            List<Object> schluessel = schluessel(eines, urteil.get());
            gruppen.computeIfAbsent(schluessel, s -> new ArrayList<>()).add(eines);
            // Das neueste kommt zuerst.
            urteile.putIfAbsent(schluessel, urteil.get());
        }
        return gruppen.entrySet().stream()
                .map(gruppe ->
                        new Gruppe(Objects.requireNonNull(urteile.get(gruppe.getKey())), null, gruppe.getValue()))
                .toList();
    }

    private static List<Object> schluessel(Kandidat eines, Urteil urteil) {
        String absender = eines.merkmale().absender();
        String von = absender == null ? "" : absender.toLowerCase(Locale.GERMAN);
        if (eines.istKontoauszug()) {
            // Ohne eindeutige Kontonummer zählt nur die Bank.
            List<String> ibans = eines.ibans().stream()
                    .map(iban -> iban.replaceAll("\\s", ""))
                    .distinct()
                    .toList();
            return ibans.size() == 1 ? List.of(ibans.getFirst()) : List.of("konto", von);
        }
        return urteil.thema() == Notfallthema.VOLLMACHTEN
                ? List.of(eines.id())
                : List.of(
                        urteil.thema(),
                        von,
                        eines.merkmale().titel().toLowerCase(Locale.GERMAN).replaceAll("[^\\p{L}]", ""));
    }

    private static List<Notfalleintrag> eintraege(Gruppe gruppe, Map<UUID, Dokument> sichtbar) {
        List<Kandidat> mitglieder = gruppe.mitglieder().stream()
                .filter(eines -> sichtbar.containsKey(eines.id()))
                .toList();
        if (mitglieder.isEmpty()) {
            return List.of();
        }
        List<Kandidat> aufgenommene = mitglieder.stream()
                .filter(eines -> eines.stand().wunsch() == Wunsch.AUFNEHMEN && !eines.fremdes())
                .toList();
        if (!aufgenommene.isEmpty()) {
            Kandidat neuestes = mitglieder.getFirst();
            return aufgenommene.stream()
                    .map(eines -> eintrag(
                            gruppe,
                            eines,
                            eines.zurueckgehalten() ? Eintragszustand.ZURUECKGEHALTEN : Eintragszustand.AUFGENOMMEN,
                            sichtbar,
                            // Bei Verträgen ist das neueste meist nur die letzte Rechnung.
                            gruppe.vertrag() == null && !aufgenommene.contains(neuestes)
                                    ? sichtbar.get(neuestes.id()).nummer()
                                    : null))
                    .toList();
        }
        // Sonst käme nach dem Ausschließen einfach der Auszug vom Monat davor.
        Optional<Kandidat> ausgeschlossen = mitglieder.stream()
                .filter(eines -> eines.stand().wunsch() == Wunsch.AUSSCHLIESSEN)
                .findFirst();
        if (ausgeschlossen.isPresent()) {
            return List.of(eintrag(gruppe, ausgeschlossen.get(), Eintragszustand.AUSGESCHLOSSEN, sichtbar, null));
        }
        Vertragsstamm vertrag = gruppe.vertrag();
        Kandidat bestes = mitglieder.stream()
                .filter(eines -> vertrag == null
                        ? !eines.zurueckgehalten()
                        : eines.id().equals(vertrag.vertrag().dokument().id()))
                .findFirst()
                .orElse(mitglieder.getFirst());
        Eintragszustand zustand = !gruppe.urteil().sicher()
                ? Eintragszustand.VORGESCHLAGEN
                : bestes.zurueckgehalten() ? Eintragszustand.ZURUECKGEHALTEN : Eintragszustand.GESAMMELT;
        // Beschränktes einer anderen Person kann diese nicht freigeben. Davon zu lesen, hilft ihr nicht.
        return bestes.zurueckgehalten() && !bestes.eigenes()
                ? List.of()
                : List.of(eintrag(gruppe, bestes, zustand, sichtbar, null));
    }

    private static Notfalleintrag eintrag(
            Gruppe gruppe,
            Kandidat eines,
            Eintragszustand zustand,
            Map<UUID, Dokument> sichtbar,
            @Nullable Long neueres) {
        Dokument dokument = Objects.requireNonNull(sichtbar.get(eines.id()));
        Vertragsstamm vertrag = gruppe.vertrag();
        // Kommt auch nur eine Quelle nicht infrage, lässt sich nicht sagen, aus welcher die Angaben stammen.
        boolean alleOffen = gruppe.mitglieder().stream().noneMatch(Kandidat::zurueckgehalten);
        Notfallthema eigenes = eines.stand().thema();
        return new Notfalleintrag(
                dokument,
                eigenes == null ? gruppe.urteil().thema() : eigenes,
                zustand,
                vertrag == null || !alleOffen
                        ? dokument.titel()
                        : vertrag.vertrag().name(),
                vertrag != null
                        ? alleOffen ? vertrag.nummer() : null
                        : eines.ibans().isEmpty() ? null : String.join(", ", eines.ibans()),
                vertrag != null && alleOffen ? vertrag.vertrag().imMonat() : null,
                eines.beschraenkt(),
                eines.stand().kopie(),
                neueres);
    }

    /** Was nur in Zurückgehaltenem steht, fehlt. Was die Person selbst bestätigt hat, darf hinein. */
    private List<Personenangabe> angaben(UUID ich) {
        Map<Stammdatenart, Angabenwert> werte = new EnumMap<>(Stammdatenart.class);
        for (Stammdatenart art : ANGABEN) {
            Angabenwert gilt = angaben.zu(ich, art).gilt();
            if (gilt != null) {
                werte.put(art, gilt);
            }
        }
        Set<UUID> quellen = werte.values().stream()
                .filter(wert -> !wert.bestaetigt() && wert.fund() != null)
                .map(wert -> wert.fund().dokument().id())
                .collect(toSet());
        Set<UUID> offene = eintraege.zu(ich, quellen).stream()
                .filter(eines -> !eines.zurueckgehalten())
                .map(Kandidat::id)
                .collect(toSet());
        return ANGABEN.stream()
                .flatMap(art -> Stream.ofNullable(werte.get(art))
                        .filter(wert -> wert.bestaetigt()
                                || wert.fund() != null
                                        && offene.contains(
                                                wert.fund().dokument().id()))
                        .map(wert -> new Personenangabe(art, wert.wert(), wert.ungeprueft())))
                .toList();
    }

    private static List<Notfalleintrag> mit(List<Notfalleintrag> alle, Eintragszustand zustand) {
        return alle.stream().filter(eintrag -> eintrag.zustand() == zustand).toList();
    }

    private static @Nullable String bereinigt(@Nullable String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String sauber = text.replaceAll("\\R", "\n")
                .replaceAll("[\\p{Cntrl}&&[^\\n]]", " ")
                .strip();
        if (sauber.length() > TEXT_HOECHSTENS) {
            throw abgelehnt(
                    HttpStatus.BAD_REQUEST, Text.von("notfall.fehler.textZuLang", "hoechstens", TEXT_HOECHSTENS));
        }
        if (Arrays.stream(sauber.split("\\n")).anyMatch(Geheimnispruefung::enthaeltGeheimnis)) {
            throw abgelehnt(HttpStatus.BAD_REQUEST, Text.von("notfall.fehler.passwort"));
        }
        return sauber;
    }

    private static Abgelehnt abgelehnt(HttpStatus status, Text text) {
        return new Abgelehnt(status, text);
    }
}
