package io.github.damaurer.wuehlmaus.fakten;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsart;
import io.github.damaurer.wuehlmaus.fakten.Umhaengen.Inhaber;
import io.github.damaurer.wuehlmaus.fakten.Umhaengen.Wem;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Was sich an den Angaben eines Dokuments ändert, so wie es im Verlauf steht. Der Wert selbst steht nur in der
 * Datenbank, damit er sich zurückholen lässt, und nie im Text.
 */
final class Faktenverlauf {

    static final String GEPRUEFT = "angabe_geprueft";
    static final String ZUGEORDNET = "nummer_zugeordnet";

    private Faktenverlauf() {}

    /**
     * @param gelesen fehlt bei Einträgen aus der Zeit vor dem Verlauf
     * @param wert was eine Person im Dokument gelesen hat, fehlt, solange es noch niemand geprüft hat
     */
    record Pruefstand(
            String art, @Nullable String gelesen, @Nullable String wert) {}

    /**
     * @param gelesen fehlt bei Einträgen aus der Zeit vor dem Verlauf
     * @param wem kleingeschrieben, siehe {@link Wem}
     * @param personen fehlt bei Einträgen aus der Zeit vor dem Verlauf
     */
    record Inhaberstand(
            String art,
            @Nullable String gelesen,
            String wem,
            @Nullable List<UUID> personen) {

        Inhaberstand(Faktenauskunft.Kennung kennung, Inhaber inhaber) {
            this(
                    kennung.art().gespeichert(),
                    kennung.gelesen(),
                    inhaber.wem().name().toLowerCase(Locale.ROOT),
                    inhaber.personen());
        }

        Inhaber inhaber() {
            return new Inhaber(wer(), personen == null ? List.of() : personen);
        }

        Wem wer() {
            return Wem.valueOf(wem.toUpperCase(Locale.ROOT));
        }
    }

    @Component
    static class Geprueft implements Verlaufsart<Pruefstand> {

        private final Angabenpruefung pruefung;

        Geprueft(Angabenpruefung pruefung) {
            this.pruefung = pruefung;
        }

        @Override
        public String art() {
            return GEPRUEFT;
        }

        @Override
        public Class<Pruefstand> stand() {
            return Pruefstand.class;
        }

        @Override
        public Text text(Eintrag<Pruefstand> eintrag) {
            return Text.von(
                    "verlauf.angabeGeprueft",
                    "was",
                    Faktart.aus(eintrag.nachher().art()).text());
        }

        @Override
        public @Nullable String gegenstand(Eintrag<Pruefstand> eintrag) {
            Pruefstand stand = eintrag.nachher();
            return stand.gelesen() == null ? null : "angabe " + stand.art() + " " + stand.gelesen();
        }

        @Override
        public boolean ruecknehmbar() {
            return true;
        }

        @Override
        public @Nullable Hindernis hindernis(UUID ich, Eintrag<Pruefstand> eintrag) {
            if (eintrag.vorher() == null || eintrag.nachher().gelesen() == null) {
                return Hindernis.zuAlt();
            }
            return pruefung.giltNoch(eintrag.dokument(), eintrag.nachher()) ? null : Hindernis.inzwischenAnders();
        }

        @Override
        public void nimmZurueck(UUID ich, Eintrag<Pruefstand> eintrag, boolean sichtBestaetigt) {
            pruefung.stelleHer(ich, eintrag.dokument(), eintrag.vorher(), eintrag.id());
        }
    }

    @Component
    static class Zugeordnet implements Verlaufsart<Inhaberstand> {

        private final Umhaengen umhaengen;

        Zugeordnet(Umhaengen umhaengen) {
            this.umhaengen = umhaengen;
        }

        @Override
        public String art() {
            return ZUGEORDNET;
        }

        @Override
        public Class<Inhaberstand> stand() {
            return Inhaberstand.class;
        }

        @Override
        public Text text(Eintrag<Inhaberstand> eintrag) {
            Inhaberstand stand = eintrag.nachher();
            Text was = Faktart.aus(stand.art()).text();
            if (stand.wer() == Wem.PERSONEN && stand.personen() == null) {
                return Text.von("verlauf.nummerZugeordnet", "was", was);
            }
            Text wem = umhaengen.nachher(stand.inhaber());
            return Text.von("verlauf.nummerZugeordnetAn", "was", was, "wem", wem);
        }

        @Override
        public @Nullable String gegenstand(Eintrag<Inhaberstand> eintrag) {
            Inhaberstand stand = eintrag.nachher();
            return stand.gelesen() == null ? null : "inhaber " + stand.art() + " " + stand.gelesen();
        }

        @Override
        public boolean ruecknehmbar() {
            return true;
        }

        @Override
        public @Nullable Hindernis hindernis(UUID ich, Eintrag<Inhaberstand> eintrag) {
            if (eintrag.vorher() == null || eintrag.nachher().gelesen() == null) {
                return Hindernis.zuAlt();
            }
            return umhaengen.giltNoch(eintrag.dokument(), eintrag.nachher()) ? null : Hindernis.inzwischenAnders();
        }

        @Override
        public void nimmZurueck(UUID ich, Eintrag<Inhaberstand> eintrag, boolean sichtBestaetigt) {
            umhaengen.stelleHer(ich, eintrag.dokument(), eintrag.vorher(), eintrag.id());
        }
    }
}
