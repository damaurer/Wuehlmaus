package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.aktionen.Aktionsart;
import io.github.damaurer.wuehlmaus.aktionen.Plan;
import io.github.damaurer.wuehlmaus.aktionen.Vorschau;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.dokumente.Verlaufsarten.Notizstand;
import io.github.damaurer.wuehlmaus.dokumente.Verschieben.Besitz;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Was sich mit {@link Notizen} über eine Bestätigungskarte tun lässt. */
public final class Notizaktionen {

    private static final Text TEXT = Text.von("notiz.text");

    private Notizaktionen() {}

    @Component
    public static class Anlegen implements Aktionsart<Anlegen.Angaben> {

        /** @param dokument die Id der künftigen Notiz, damit sich das Anlegen zurücknehmen lässt */
        record Angaben(UUID dokument, String text, @Nullable UUID besitzer) {}

        private final Notizen notizen;

        Anlegen(Notizen notizen) {
            this.notizen = notizen;
        }

        /** @param name der Person, der sie gehören soll, oder dass sie allen gehört */
        public Plan<?> plane(String text, Besitz besitz, Text name) {
            String geprueft = Notizen.pruefe(text);
            return new Plan<>(
                    this,
                    new Angaben(UUID.randomUUID(), geprueft, besitz.person()),
                    new Vorschau(
                            Text.von("aktion.notizAnlegen"),
                            List.of(
                                    new Vorschau.Aenderung(TEXT, null, geprueft),
                                    new Vorschau.Aenderung(Text.von("dokument.besitzer"), null, name))),
                    // Noch gibt es keines.
                    Set.of());
        }

        @Override
        public String name() {
            return "notiz_anlegen";
        }

        @Override
        public Class<Angaben> angaben() {
            return Angaben.class;
        }

        @Override
        public void fuehreAus(UUID ich, Angaben angaben) {
            notizen.legeAn(ich, angaben.dokument(), angaben.text(), new Besitz(angaben.besitzer()));
        }

        @Override
        public void nimmZurueck(UUID ich, Angaben angaben) {
            notizen.loesche(ich, angaben.dokument(), angaben.text());
        }
    }

    @Component
    public static class Aendern implements Aktionsart<Aendern.Angaben> {

        record Angaben(UUID dokument, String alt, String neu) {}

        private final Notizen notizen;
        private final Protokoll protokoll;

        Aendern(Notizen notizen, Protokoll protokoll) {
            this.notizen = notizen;
            this.protokoll = protokoll;
        }

        /** Wirft {@link Abgelehnt}, wenn der Text nicht geht oder schon so lautet. */
        public Plan<?> plane(Dokument notiz, String text) {
            String alt = Objects.requireNonNull(notiz.notiz());
            String neu = Notizen.pruefe(text);
            if (neu.equals(alt)) {
                throw new Abgelehnt(HttpStatus.BAD_REQUEST, Text.von("notiz.fehler.textGleich"));
            }
            return new Plan<>(
                    this,
                    new Angaben(notiz.id(), alt, neu),
                    new Vorschau(Text.von("aktion.notizAendern"), List.of(new Vorschau.Aenderung(TEXT, alt, neu))),
                    Set.of(notiz.id()));
        }

        @Override
        public String name() {
            return "notiz_aendern";
        }

        @Override
        public Class<Angaben> angaben() {
            return Angaben.class;
        }

        @Override
        public void fuehreAus(UUID ich, Angaben angaben) {
            notizen.aendere(ich, angaben.dokument(), angaben.alt(), angaben.neu(), null);
        }

        @Override
        public void nimmZurueck(UUID ich, Angaben angaben) {
            UUID eintrag = protokoll.finde(
                    angaben.dokument(),
                    Verlaufsarten.NOTIZ_GEAENDERT,
                    new Notizstand(angaben.alt()),
                    new Notizstand(angaben.neu()));
            notizen.aendere(ich, angaben.dokument(), angaben.neu(), angaben.alt(), eintrag);
        }
    }

    @Component
    public static class Loeschen implements Aktionsart<Loeschen.Angaben> {

        record Angaben(UUID dokument, String text) {}

        private final Notizen notizen;
        private final Papierkorb papierkorb;

        Loeschen(Notizen notizen, Papierkorb papierkorb) {
            this.notizen = notizen;
            this.papierkorb = papierkorb;
        }

        /** Wirft {@link Abgelehnt}, wenn die Person sie nicht löschen darf. */
        public Plan<?> plane(UUID ich, Dokument notiz) {
            papierkorb.verlangeRecht(ich, notiz);
            String text = Objects.requireNonNull(notiz.notiz());
            return new Plan<>(
                    this,
                    new Angaben(notiz.id(), text),
                    new Vorschau(Text.von("aktion.notizLoeschen"), List.of(new Vorschau.Aenderung(TEXT, text, null))),
                    Set.of(notiz.id()));
        }

        @Override
        public String name() {
            return "notiz_loeschen";
        }

        @Override
        public Class<Angaben> angaben() {
            return Angaben.class;
        }

        @Override
        public void fuehreAus(UUID ich, Angaben angaben) {
            notizen.loesche(ich, angaben.dokument(), angaben.text());
        }

        @Override
        public void nimmZurueck(UUID ich, Angaben angaben) {
            papierkorb.stelleWiederHer(ich, angaben.dokument());
        }
    }
}
