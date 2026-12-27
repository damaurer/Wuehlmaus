package io.github.damaurer.wuehlmaus.stammdaten;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau.Aenderung;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten.Eintrag;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten.Neu;
import io.github.damaurer.wuehlmaus.stammdaten.Stammdaten.Reihe;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Trägt eine eigene Angabe über eine Bestätigungskarte ein. */
@Component
public class Angabeneintrag implements Aktionsart<Angabeneintrag.Angaben> {

    /** Wie in den Dokumenten. */
    private static final DateTimeFormatter TAG = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    /** @param vorher welcher Eintrag galt, als die Karte entstand */
    record Angaben(Neu neu, @Nullable UUID vorher) {}

    private final Stammdaten stammdaten;

    Angabeneintrag(Stammdaten stammdaten) {
        this.stammdaten = stammdaten;
    }

    /** Wirft {@link Abgelehnt}, wenn der Wert nicht geht oder schon so dasteht. */
    public Plan<?> plane(UUID ich, Stammdatenart art, String wert, @Nullable LocalDate gueltigAb) {
        Neu neu = stammdaten.pruefe(ich, art, wert, gueltigAb, null);
        Eintrag bisher = stammdaten.reihe(ich, art).aktuell();
        List<Aenderung> aenderungen = new ArrayList<>();
        aenderungen.add(new Aenderung(art.text(), bisher == null ? null : bisher.wert(), neu.wert()));
        if (neu.gueltigAb() != null) {
            LocalDate seit = bisher == null ? null : bisher.gueltigAb();
            aenderungen.add(new Aenderung(
                    Text.von("stammdaten.gueltigAb"),
                    seit == null ? null : TAG.format(seit),
                    TAG.format(neu.gueltigAb())));
        }
        return new Plan<>(
                this,
                new Angaben(neu, bisher == null ? null : bisher.id()),
                new Vorschau(
                        Text.von("aktion.angabeEintragen"),
                        aenderungen,
                        bisher == null ? null : Text.von("aktion.angabeEintragen.hinweis")),
                Set.of());
    }

    @Override
    public String name() {
        return "stammdatum_eintragen";
    }

    @Override
    public Class<Angaben> angaben() {
        return Angaben.class;
    }

    @Override
    public void fuehreAus(UUID ich, Angaben angaben) {
        Eintrag aktuell = stammdaten.reihe(ich, angaben.neu().art()).aktuell();
        if (!Objects.equals(aktuell == null ? null : aktuell.id(), angaben.vorher())) {
            throw geaendert();
        }
        stammdaten.speichere(ich, angaben.neu());
    }

    @Override
    public void nimmZurueck(UUID ich, Angaben angaben) {
        Neu neu = angaben.neu();
        Reihe reihe = stammdaten.reihe(ich, neu.art());
        boolean giltNoch = reihe.aktuell() != null && reihe.aktuell().id().equals(neu.id())
                || reihe.kuenftige().stream().anyMatch(eintrag -> eintrag.id().equals(neu.id()));
        // Liegt „gilt ab“ weit zurück, war er von Anfang an nur ein früherer.
        boolean unveraendert = reihe.aktuell() != null
                && reihe.aktuell().id().equals(angaben.vorher())
                && reihe.fruehere().stream().anyMatch(eintrag -> eintrag.id().equals(neu.id()));
        if (!giltNoch && !unveraendert) {
            throw geaendert();
        }
        stammdaten.entferne(ich, neu.id());
    }

    private static Abgelehnt geaendert() {
        return new Abgelehnt(HttpStatus.CONFLICT, Text.von("stammdaten.fehler.geaendert"));
    }
}
