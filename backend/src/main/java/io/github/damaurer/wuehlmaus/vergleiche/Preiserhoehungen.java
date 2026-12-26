package io.github.damaurer.wuehlmaus.vergleiche;

import static java.util.stream.Collectors.groupingBy;

import io.github.damaurer.wuehlmaus.dokumente.Absendernamen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Pruefstand;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Feld;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Kosten;
import io.github.damaurer.wuehlmaus.fakten.Vertragsangabe.Takt;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Zahlungsausgang;
import io.github.damaurer.wuehlmaus.vergleiche.Abrechnungsabfrage.Textseite;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche.Preiserhoehung;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche.Preisquelle;
import io.github.damaurer.wuehlmaus.vergleiche.Vergleiche.Vergleichsstelle;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertragsstamm;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Welche laufenden Verträge in den letzten zwölf Monaten teurer geworden sind, laut Schreiben oder laut Konto. */
@Component
class Preiserhoehungen {

    /** @param bekanntSeit ab wann die App sie erkennen konnte */
    record Erkannt(Preiserhoehung erhoehung, List<UUID> quellen, Instant bekanntSeit) {}

    /** Was ein Dokument als Preis nennt. Gesamtmiete und Grundmiete lassen sich nicht miteinander vergleichen. */
    private enum Preisart {
        GANZES,
        ABSCHLAG,
        TEIL
    }

    private record Preisangabe(Fund fund, LocalDate tag, Kosten kosten, Preisart art) {}

    private static final int MONATE_ZURUECK = 12;

    /** Der alte Preis kann aus dem Jahr davor stammen. */
    private static final int MONATE_BUCHUNGEN = 30;

    /** Kleinere Unterschiede entstehen beim Runden oder Umrechnen. */
    private static final BigDecimal MINDESTENS = new BigDecimal("1.01");

    /** Kürzere Namen kommen auch in anderen vor. */
    private static final int NAME_MINDESTENS = 5;

    private static final int NUMMER_MINDESTENS = 5;

    /** So weit vor einem Betrag steht, worum es geht. */
    private static final int DAVOR = 120;

    private static final Pattern ABSCHLAG = muster("abschlag|abschläge");
    private static final Pattern GANZES = muster("gesamt");
    private static final Pattern TEIL = muster("grundmiete|kaltmiete|nebenkosten|betriebskosten|grundpreis");

    private final Vertraege vertraege;
    private final Faktenauskunft fakten;
    private final Kontobewegungen kontobewegungen;
    private final Dokumente dokumente;
    private final Abrechnungsabfrage abfrage;
    private final Clock uhr;

    Preiserhoehungen(
            Vertraege vertraege,
            Faktenauskunft fakten,
            Kontobewegungen kontobewegungen,
            Dokumente dokumente,
            Abrechnungsabfrage abfrage,
            Clock uhr) {
        this.vertraege = vertraege;
        this.fakten = fakten;
        this.kontobewegungen = kontobewegungen;
        this.dokumente = dokumente;
        this.abfrage = abfrage;
        this.uhr = uhr;
    }

    /** Je Vertrag höchstens eine, die neueste zuerst. */
    List<Erkannt> finde(UUID ich, Vorfilter vorfilter) {
        List<Vertragsstamm> alle = vertraege.laufendeMitQuellen(ich, vorfilter).stream()
                .filter(stamm -> stamm.vertrag().einnahme() == null)
                .toList();
        if (alle.isEmpty()) {
            return List.of();
        }
        LocalDate heute = LocalDate.now(uhr);
        List<UUID> ids =
                alle.stream().flatMap(stamm -> stamm.quellen().stream()).toList();
        Map<UUID, List<Fund>> angaben = fakten.vertragsangaben(ich, ids).stream()
                .collect(groupingBy(fund -> fund.kennung().dokument()));
        Map<UUID, Dokument> quellen =
                dokumente.finde(ich, ids).stream().collect(Collectors.toMap(Dokument::id, dokument -> dokument));
        Map<UUID, List<Textseite>> seiten = abfrage.seiten(quellen.keySet());
        Zahlungen zahlungen = new Zahlungen(alle, kontobewegungen.zahlungen(ich, heute.minusMonths(MONATE_BUCHUNGEN)));

        List<Erkannt> ergebnis = new ArrayList<>();
        for (Vertragsstamm stamm : alle) {
            Optional<Erkannt> laut = ausSchreiben(stamm, quellen, angaben, seiten, heute);
            Optional<Erkannt> gebucht = ausBuchungen(stamm, zahlungen.zu(stamm), heute);
            Erkannt eine = laut.isPresent() && gebucht.isPresent()
                    ? waehle(laut.get(), gebucht.get())
                    : laut.or(() -> gebucht).orElse(null);
            if (eine != null) {
                ergebnis.add(eine);
            }
        }
        ergebnis.sort(Comparator.comparing((Erkannt eine) -> eine.erhoehung().seit())
                .reversed()
                .thenComparing(eine -> eine.erhoehung().dokument().nummer()));
        return ergebnis;
    }

    /** Das Schreiben sagt mehr, zum Beispiel, bis wann sich kündigen lässt. */
    private static Erkannt waehle(Erkannt laut, Erkannt gebucht) {
        boolean dieselbe = laut.erhoehung()
                        .jetzt()
                        .wert()
                        .compareTo(gebucht.erhoehung().jetzt().wert())
                == 0;
        return dieselbe || !gebucht.erhoehung().seit().isAfter(laut.erhoehung().seit()) ? laut : gebucht;
    }

    private Optional<Erkannt> ausSchreiben(
            Vertragsstamm stamm,
            Map<UUID, Dokument> dokumente,
            Map<UUID, List<Fund>> angaben,
            Map<UUID, List<Textseite>> seiten,
            LocalDate heute) {
        List<Preisangabe> preise = stamm.quellen().stream()
                .flatMap(id -> angaben.getOrDefault(id, List.of()).stream())
                .filter(fund -> Vertragsangabe.aus(fund.vergleichswert()).feld() == Feld.KOSTEN
                        && fund.dokument().datum() != null)
                .map(fund -> new Preisangabe(
                        fund,
                        fund.dokument().datum(),
                        Vertragsangabe.aus(fund.vergleichswert()).kosten(),
                        art(fund, seiten)))
                .toList();
        return wechsel(preise)
                .filter(wechsel -> !wechsel.getLast().tag().isBefore(heute.minusMonths(MONATE_ZURUECK)))
                .map(wechsel -> {
                    Preisangabe vorher = wechsel.getFirst();
                    Preisangabe jetzt = wechsel.getLast();
                    boolean gleicherTakt =
                            vorher.kosten().takt() == jetzt.kosten().takt();
                    return erkannt(
                            stamm,
                            jetzt.fund().dokument(),
                            stelle(vorher.fund(), betrag(vorher, gleicherTakt)),
                            stelle(jetzt.fund(), betrag(jetzt, gleicherTakt)),
                            gleicherTakt ? jetzt.kosten().takt() : Takt.MONAT,
                            angaben,
                            istOffen(vorher.fund()) || istOffen(jetzt.fund()),
                            heute);
                })
                .or(() -> ausSatz(stamm, dokumente, angaben, seiten, heute));
    }

    /**
     * Der letzte Wechsel des Preises, falls er nach oben ging.
     *
     * @return die letzte Angabe zum alten und die erste zum neuen
     */
    private static Optional<List<Preisangabe>> wechsel(List<Preisangabe> preise) {
        List<Preisangabe> neueste = preise.stream()
                .sorted(Comparator.comparing(Preisangabe::tag)
                        .thenComparing(preis -> preis.fund().dokument().nummer())
                        .reversed())
                .toList();
        if (neueste.isEmpty()) {
            return Optional.empty();
        }
        Preisangabe jetzt = neueste.getFirst();
        for (Preisangabe preis : neueste) {
            if (preis.art() != jetzt.art()) {
                continue;
            }
            boolean gleicherTakt = preis.kosten().takt() == jetzt.kosten().takt();
            BigDecimal alt = betrag(preis, gleicherTakt);
            BigDecimal neu = betrag(jetzt, gleicherTakt);
            if (neu.compareTo(alt.multiply(MINDESTENS)) >= 0) {
                return Optional.of(List.of(preis, jetzt));
            }
            if (alt.compareTo(neu.multiply(MINDESTENS)) >= 0) {
                return Optional.empty();
            }
            jetzt = preis;
        }
        return Optional.empty();
    }

    private static BigDecimal betrag(Preisangabe preis, boolean unveraendert) {
        Kosten kosten = preis.kosten();
        return unveraendert ? kosten.betrag() : kosten.takt().imMonat(kosten.betrag());
    }

    /** Ein Schreiben kann beide Preise nennen, auch wenn es sonst kein Dokument zum Vertrag gibt. */
    private Optional<Erkannt> ausSatz(
            Vertragsstamm stamm,
            Map<UUID, Dokument> dokumente,
            Map<UUID, List<Fund>> angaben,
            Map<UUID, List<Textseite>> seiten,
            LocalDate heute) {
        for (UUID id : stamm.quellen()) {
            Dokument dokument = dokumente.get(id);
            if (dokument == null
                    || dokument.datum() == null
                    || dokument.datum().isBefore(heute.minusMonths(MONATE_ZURUECK))) {
                continue;
            }
            for (Textseite seite : seiten.getOrDefault(id, List.of())) {
                Optional<Preissatz> satz = Preissatz.finde(seite.text());
                if (satz.isPresent()) {
                    Preissatz preis = satz.get();
                    Kosten kosten = stamm.vertrag().kosten();
                    return Optional.of(erkannt(
                            stamm,
                            dokument,
                            new Vergleichsstelle(
                                    dokument.nummer(), seite.nr(), preis.anfangAlt(), preis.endeAlt(), preis.alt()),
                            new Vergleichsstelle(
                                    dokument.nummer(), seite.nr(), preis.anfangNeu(), preis.endeNeu(), preis.neu()),
                            kosten != null && kosten.betrag().compareTo(preis.neu()) == 0 ? kosten.takt() : null,
                            angaben,
                            seite.vomBild(),
                            heute));
                }
            }
        }
        return Optional.empty();
    }

    private Erkannt erkannt(
            Vertragsstamm stamm,
            Dokument schreiben,
            Vergleichsstelle vorher,
            Vergleichsstelle jetzt,
            @Nullable Takt takt,
            Map<UUID, List<Fund>> angaben,
            boolean abgelesen,
            LocalDate heute) {
        LocalDate kuendbarBis = angaben.getOrDefault(schreiben.id(), List.of()).stream()
                .map(fund -> Vertragsangabe.aus(fund.vergleichswert()))
                .filter(angabe -> angabe.feld() == Feld.KUENDIGUNGSTAG)
                .map(Vertragsangabe::tag)
                .filter(tag -> !tag.isBefore(heute))
                .findFirst()
                .orElse(null);
        return new Erkannt(
                new Preiserhoehung(
                        stamm.vertrag().dokument(),
                        stamm.vertrag().name(),
                        Preisquelle.SCHREIBEN,
                        Objects.requireNonNull(schreiben.datum()),
                        vorher,
                        jetzt,
                        takt,
                        Objects.requireNonNull(Gegenueberstellung.prozent(vorher.wert(), jetzt.wert())),
                        kuendbarBis,
                        abgelesen),
                stamm.quellen(),
                abfrage.bekanntSeit(schreiben.id()));
    }

    private static Optional<Erkannt> ausBuchungen(
            Vertragsstamm stamm, List<Zahlungsausgang> zahlungen, LocalDate heute) {
        return Preisreihe.finde(zahlungen)
                .filter(sprung -> !sprung.erste().tag().isBefore(heute.minusMonths(MONATE_ZURUECK)))
                .filter(sprung -> sprung.erste()
                                .betrag()
                                .compareTo(sprung.letzte().betrag().multiply(MINDESTENS))
                        >= 0)
                .map(sprung -> new Erkannt(
                        new Preiserhoehung(
                                stamm.vertrag().dokument(),
                                stamm.vertrag().name(),
                                Preisquelle.BUCHUNGEN,
                                sprung.erste().tag(),
                                stelle(sprung.letzte()),
                                stelle(sprung.erste()),
                                sprung.takt(),
                                Objects.requireNonNull(Gegenueberstellung.prozent(
                                        sprung.letzte().betrag(), sprung.erste().betrag())),
                                null,
                                false),
                        stamm.quellen(),
                        sprung.beleg().bekanntSeit()));
    }

    /** Zu welchem Vertrag eine Zahlung gehört. Ist es nicht eindeutig, zu keinem. */
    private static final class Zahlungen {

        private final Map<UUID, List<Zahlungsausgang>> jeVertrag;

        Zahlungen(List<Vertragsstamm> vertraege, Collection<Zahlungsausgang> alle) {
            this.jeVertrag = alle.stream()
                    .flatMap(zahlung -> vertrag(vertraege, zahlung).stream()
                            .map(vertrag ->
                                    Map.entry(vertrag.vertrag().dokument().id(), zahlung)))
                    .collect(groupingBy(
                            Map.Entry::getKey, Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
        }

        List<Zahlungsausgang> zu(Vertragsstamm stamm) {
            return jeVertrag.getOrDefault(stamm.vertrag().dokument().id(), List.of());
        }

        private static Optional<Vertragsstamm> vertrag(List<Vertragsstamm> alle, Zahlungsausgang zahlung) {
            String zweck = zahlung.zweck().replaceAll("[^\\p{L}\\d]", "").toUpperCase(Locale.ROOT);
            List<Vertragsstamm> genannte = alle.stream()
                    .filter(stamm -> stamm.nummer() != null
                            && stamm.nummer().length() >= NUMMER_MINDESTENS
                            && zweck.contains(stamm.nummer().toUpperCase(Locale.ROOT)))
                    .toList();
            if (!genannte.isEmpty()) {
                return genannte.size() == 1 ? Optional.of(genannte.getFirst()) : Optional.empty();
            }
            String empfaenger = zahlung.name().isBlank() ? "" : Absendernamen.kern(zahlung.name());
            List<Vertragsstamm> gleiche = alle.stream()
                    .filter(stamm -> stamm.vertrag().dokument().absender() != null
                            && gleich(
                                    empfaenger,
                                    Absendernamen.kern(
                                            stamm.vertrag().dokument().absender())))
                    .toList();
            return gleiche.size() == 1 ? Optional.of(gleiche.getFirst()) : Optional.empty();
        }

        /** Banken kürzen lange Namen oder hängen den Ort an. */
        private static boolean gleich(String einer, String anderer) {
            return Math.min(einer.length(), anderer.length()) >= NAME_MINDESTENS
                    && (einer.startsWith(anderer) || anderer.startsWith(einer));
        }
    }

    private static Vergleichsstelle stelle(Zahlungsausgang zahlung) {
        return new Vergleichsstelle(zahlung.export(), null, 0, 0, zahlung.betrag());
    }

    private static Vergleichsstelle stelle(Fund fund, BigDecimal betrag) {
        return new Vergleichsstelle(
                fund.dokument().nummer(),
                fund.angabe().seite(),
                fund.angabe().anfang(),
                fund.angabe().ende(),
                betrag);
    }

    private static boolean istOffen(Fund fund) {
        return fund.angabe().pruefung() == Pruefstand.OFFEN;
    }

    private static Preisart art(Fund fund, Map<UUID, List<Textseite>> seiten) {
        String text = seiten.getOrDefault(fund.kennung().dokument(), List.of()).stream()
                .filter(seite -> seite.nr() == fund.angabe().seite())
                .map(Textseite::text)
                .findFirst()
                .orElse("");
        int anfang = Math.min(fund.angabe().anfang(), text.length());
        // In einer Tabelle zählt die Zeile, in einem Brief der Satz.
        String davor = text.substring(Math.max(0, anfang - DAVOR), anfang)
                .replaceFirst("(?s)^.*\\n[ \\t]*\\n", "")
                .replaceFirst("(?s)^.*[.!?]\\s+(?=\\p{Lu})", "");
        String zeile = davor.substring(davor.lastIndexOf('\n') + 1);
        String worum = zeile.strip().length() >= NAME_MINDESTENS ? zeile : davor;
        if (ABSCHLAG.matcher(worum).find()) {
            return Preisart.ABSCHLAG;
        }
        return !GANZES.matcher(worum).find() && TEIL.matcher(worum).find() ? Preisart.TEIL : Preisart.GANZES;
    }

    private static Pattern muster(String ausdruck) {
        return Pattern.compile(ausdruck, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
