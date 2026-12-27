package io.github.damaurer.wuehlmaus.mitteilungen;

import static java.util.stream.Collectors.groupingBy;

import io.github.damaurer.wuehlmaus.dokumente.Absendernamen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Vorfilter;
import io.github.damaurer.wuehlmaus.kontobewegungen.Exportstand;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen;
import io.github.damaurer.wuehlmaus.kontobewegungen.Kontobewegungen.Geldbewegung;
import io.github.damaurer.wuehlmaus.mitteilungen.Absenderregeln.Brief;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen.Grundart;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen.Mitteilungsempfaenger;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen.Mitteilungsgrund;
import io.github.damaurer.wuehlmaus.mitteilungen.Mitteilungen.Mitteilungsstand;
import io.github.damaurer.wuehlmaus.mitteilungen.Zahlungsreihen.Reihe;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertrag;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Vertragsstamm;
import io.github.damaurer.wuehlmaus.vertraege.Vertraege.Zustand;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Trägt aus Verträgen, Absendern und Zahlungen zusammen, wer etwas erfahren muss. Es zählt, was der Person selbst oder allen
 * gehört und was sie sehen darf. Je Firma steht nur einer in der Liste. Ist nicht eindeutig, ob zwei derselbe sind, bleiben
 * es zwei: Doppelt fällt auf, vergessen nicht.
 */
@Component
class Empfaengersuche {

    /** @param frueher Schlüssel, unter denen er stand, als die App noch weniger wusste */
    record Gefunden(Mitteilungsempfaenger empfaenger, List<String> frueher) {}

    /** @param bis so weit reichen die Buchungen, fehlt, wenn es keine gibt */
    record Kontenstand(@Nullable LocalDate von, @Nullable LocalDate bis) {}

    /** @param konten fehlt ohne Kontoexporte */
    record Liste(List<Gefunden> gefundene, @Nullable Kontenstand konten) {}

    private record Dokumentzeile(UUID id, long nummer, String titel, String absender, Brief brief) {}

    /** Damit fallen auch Beiträge auf, die einmal im Jahr abgehen. */
    private static final int MONATE_BUCHUNGEN = 30;

    /** Kürzere Namen und Nummern kommen auch in anderen vor. */
    private static final int MINDESTENS = 5;

    private final Vertraege vertraege;
    private final Dokumente dokumente;
    private final Kontobewegungen kontobewegungen;
    private final JdbcClient jdbc;
    private final Clock uhr;

    Empfaengersuche(
            Vertraege vertraege, Dokumente dokumente, Kontobewegungen kontobewegungen, JdbcClient jdbc, Clock uhr) {
        this.vertraege = vertraege;
        this.dokumente = dokumente;
        this.kontobewegungen = kontobewegungen;
        this.jdbc = jdbc;
        this.uhr = uhr;
    }

    static String vonAbsender(String absender) {
        return "absender:" + Absendernamen.kern(absender);
    }

    static String ohneAbsender(UUID dokument) {
        return "dokument:" + dokument;
    }

    private static String vonZahlung(String kern) {
        return "zahlung:" + kern;
    }

    /** Läuft mit {@code Zugriff.alsPerson}. */
    Liste finde(UUID ich) {
        Vorfilter meine = Vorfilter.von(ich);
        LocalDate heute = LocalDate.now(uhr);
        Sammlung sammlung = new Sammlung();
        for (Vertragsstamm stamm : vertraege.nichtBeendeteMitQuellen(ich, meine)) {
            sammlung.nimm(stamm);
        }
        briefe(ich, meine).stream()
                .collect(groupingBy(zeile -> Absendernamen.kern(zeile.absender())))
                .forEach((kern, briefe) -> sammlung.nimm(briefe, heute));

        List<Exportstand> exporte = kontobewegungen.exporte(ich, meine);
        List<Geldbewegung> bewegungen = kontobewegungen.bewegungen(ich, meine, heute.minusMonths(MONATE_BUCHUNGEN));
        Zahlungsreihen.finde(bewegungen, eigeneNamen(ich), heute).forEach(sammlung::nimm);
        return new Liste(
                sammlung.ergebnis(),
                exporte.isEmpty()
                        ? null
                        : new Kontenstand(
                                exporte.stream()
                                        .map(Exportstand::von)
                                        .filter(Objects::nonNull)
                                        .min(Comparator.naturalOrder())
                                        .orElse(null),
                                exporte.stream()
                                        .map(Exportstand::bis)
                                        .filter(Objects::nonNull)
                                        .max(Comparator.naturalOrder())
                                        .orElse(null)));
    }

    private Set<String> eigeneNamen(UUID ich) {
        return Set.of(Absendernamen.kern(jdbc.sql("select name from person where id = ?")
                .param(ich)
                .query(String.class)
                .single()));
    }

    /** Das neueste zuerst. */
    private List<Dokumentzeile> briefe(UUID ich, Vorfilter vorfilter) {
        List<Dokumentzeile> alle = jdbc.sql("""
                        select d.id, d.nummer, d.titel, d.datum, a.name as absender, t.name as art
                          from dokument d join absender a on a.id = d.absender_id
                          left join dokumenttyp t on t.id = d.dokumenttyp_id
                         where d.geloescht_am is null
                         order by d.datum desc nulls last, d.nummer desc
                        """)
                .query((satz, nr) -> new Dokumentzeile(
                        satz.getObject("id", UUID.class),
                        satz.getLong("nummer"),
                        satz.getString("titel"),
                        satz.getString("absender"),
                        new Brief(satz.getString("art"), satz.getObject("datum", LocalDate.class))))
                .list();
        Set<UUID> meine =
                dokumente.sichtbare(ich, alle.stream().map(Dokumentzeile::id).toList(), vorfilter);
        return alle.stream().filter(zeile -> meine.contains(zeile.id())).toList();
    }

    /** Einer in der Liste, solange noch etwas dazukommen kann. */
    private static final class Eintrag {

        private final String schluessel;
        private final String name;
        private final @Nullable Long dokument;
        private final List<Mitteilungsgrund> gruende = new ArrayList<>();
        private final Set<String> nummern = new LinkedHashSet<>();
        private final Set<String> frueher = new LinkedHashSet<>();
        private boolean sicher;

        Eintrag(String schluessel, String name, @Nullable Long dokument) {
            this.schluessel = schluessel;
            this.name = name;
            this.dokument = dokument;
        }

        void ergaenze(Mitteilungsgrund grund, boolean sicher) {
            gruende.add(grund);
            this.sicher |= sicher;
        }

        Gefunden fertig() {
            return new Gefunden(
                    new Mitteilungsempfaenger(
                            schluessel, name, List.copyOf(gruende), sicher, dokument, Mitteilungsstand.OFFEN, null),
                    List.copyOf(frueher));
        }
    }

    private static final class Sammlung {

        /** Nach dem Kern des Namens. Auch Absender, für die es noch keinen Grund gibt */
        private final Map<String, Eintrag> bekannte = new LinkedHashMap<>();

        /** Verträge ohne Absender, deren Name schon vergeben ist, und Zahlungen, die zu niemandem passen */
        private final List<Eintrag> einzelne = new ArrayList<>();

        void nimm(Vertragsstamm stamm) {
            Vertrag vertrag = stamm.vertrag();
            String absender = vertrag.dokument().absender();
            long nummer = vertrag.dokument().nummer();
            Eintrag eintrag;
            if (absender != null) {
                eintrag = bekannte.computeIfAbsent(
                        Absendernamen.kern(absender), kern -> new Eintrag(vonAbsender(absender), absender, nummer));
            } else {
                eintrag = new Eintrag(ohneAbsender(vertrag.dokument().id()), vertrag.name(), nummer);
                if (bekannte.putIfAbsent(Absendernamen.kern(vertrag.name()), eintrag) != null) {
                    einzelne.add(eintrag);
                }
            }
            if (stamm.nummer() != null && stamm.nummer().length() >= MINDESTENS) {
                eintrag.nummern.add(stamm.nummer().toUpperCase(Locale.ROOT));
            }
            boolean vermutlichBeendet = vertrag.zustand() == Zustand.VERMUTLICH_BEENDET;
            eintrag.ergaenze(
                    new Mitteilungsgrund(Grundart.VERTRAG, vertrag.name(), nummer, null, null, null, vermutlichBeendet),
                    !vermutlichBeendet);
        }

        /** @param briefe alle von einem Absender, das neueste zuerst */
        void nimm(List<Dokumentzeile> briefe, LocalDate heute) {
            Dokumentzeile neuester = briefe.getFirst();
            String absender = neuester.absender();
            Eintrag eintrag = bekannte.computeIfAbsent(
                    Absendernamen.kern(absender),
                    kern -> new Eintrag(vonAbsender(absender), absender, neuester.nummer()));
            boolean hatVertrag = !eintrag.gruende.isEmpty();
            Absenderregeln.beurteile(
                            absender, briefe.stream().map(Dokumentzeile::brief).toList(), heute)
                    // Dass jemand eine Versicherung ist, sagt ihr Vertrag schon.
                    .filter(urteil -> !hatVertrag
                            || urteil.art() == Grundart.BEHOERDE
                            || urteil.art() == Grundart.ARBEITGEBER && urteil.sicher())
                    .ifPresent(urteil -> eintrag.ergaenze(
                            new Mitteilungsgrund(
                                    urteil.art(),
                                    neuester.titel(),
                                    neuester.nummer(),
                                    neuester.brief().datum(),
                                    null,
                                    null,
                                    false),
                            urteil.sicher()));
        }

        void nimm(Reihe reihe) {
            Eintrag eintrag = zu(reihe);
            if (eintrag == null) {
                eintrag = bekannte.computeIfAbsent(
                        reihe.kern(), kern -> new Eintrag(vonZahlung(kern), reihe.name(), null));
            }
            eintrag.frueher.add(vonZahlung(reihe.kern()));
            Geldbewegung letzte = reihe.letzte();
            eintrag.ergaenze(
                    new Mitteilungsgrund(
                            reihe.eingang() ? Grundart.EINGANG : Grundart.ZAHLUNG,
                            Absendernamen.kern(eintrag.name).equals(reihe.kern()) ? null : reihe.name(),
                            null,
                            letzte.tag(),
                            letzte.betrag().abs(),
                            letzte.waehrung(),
                            false),
                    reihe.sicher());
        }

        private @Nullable Eintrag zu(Reihe reihe) {
            List<String> zwecke = reihe.zwecke().stream()
                    .map(zweck -> zweck.replaceAll("[^\\p{L}\\d]", "").toUpperCase(Locale.ROOT))
                    .toList();
            List<Eintrag> genannte = bekannte.values().stream()
                    .filter(eintrag -> eintrag.nummern.stream()
                            .anyMatch(nummer -> zwecke.stream().anyMatch(zweck -> zweck.contains(nummer))))
                    .toList();
            if (genannte.size() == 1) {
                return genannte.getFirst();
            }
            Eintrag gleicher = bekannte.get(reihe.kern());
            if (gleicher != null || reihe.kern().length() < MINDESTENS) {
                return gleicher;
            }
            // Banken kürzen lange Namen oder hängen den Ort an.
            List<Eintrag> aehnliche = bekannte.entrySet().stream()
                    .filter(einer -> einer.getKey().length() >= MINDESTENS
                            && (einer.getKey().startsWith(reihe.kern())
                                    || reihe.kern().startsWith(einer.getKey())))
                    .map(Map.Entry::getValue)
                    .toList();
            return aehnliche.size() == 1 ? aehnliche.getFirst() : null;
        }

        List<Gefunden> ergebnis() {
            List<Eintrag> alle = new ArrayList<>(bekannte.values());
            alle.addAll(einzelne);
            return alle.stream()
                    .filter(eintrag -> !eintrag.gruende.isEmpty())
                    .sorted(Comparator.comparing((Eintrag eintrag) -> !eintrag.sicher)
                            .thenComparing(eintrag -> eintrag.name, String.CASE_INSENSITIVE_ORDER)
                            .thenComparing(eintrag -> eintrag.schluessel))
                    .map(Eintrag::fertig)
                    .toList();
        }
    }
}
