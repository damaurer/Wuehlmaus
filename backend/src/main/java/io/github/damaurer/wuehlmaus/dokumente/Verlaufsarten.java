package io.github.damaurer.wuehlmaus.dokumente;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.dokumente.Beschraenkungen.Sichtregel;
import io.github.damaurer.wuehlmaus.dokumente.Papieroriginale.Originalstand;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Was dieses Modul an Dokumenten ändert, so wie es im {@link Verlauf} steht. */
@Configuration(proxyBeanMethods = false)
class Verlaufsarten {

    static final String UMBENANNT = "dokument_umbenannt";
    static final String ERGAENZT = "dokument_ergaenzt";
    static final String NACHGETRAGEN = "angaben_nachgetragen";
    static final String NACHGEPRUEFT = "einordnung_nachgeprueft";
    static final String EINGEORDNET = "dokument_eingeordnet";
    static final String ANGENOMMEN = "einordnung_angenommen";
    static final String BESTAETIGT = "einordnung_bestaetigt";
    static final String VERSCHOBEN = "dokument_verschoben";
    static final String DATEI = "datei_verschoben";
    static final String BESCHRAENKT = "beschraenkung_geaendert";

    static final String GELOESCHT = "dokument_geloescht";
    static final String WIEDERHERGESTELLT = "dokument_wiederhergestellt";

    static final String NOTIZ_ANGELEGT = "notiz_angelegt";
    static final String NOTIZ_GEAENDERT = "notiz_geaendert";
    static final String NOTIZ_GELOESCHT = "notiz_geloescht";
    static final String NOTIZ_WIEDERHERGESTELLT = "notiz_wiederhergestellt";

    private static final String TITEL = "titel";
    private static final String ORDNER = "ordner";

    record Titelstand(String titel) {}

    /**
     * @param ergaenztAm wann zuletzt jemand Titel und Kategorie angegeben hat
     * @param titelVonHand fehlt bei Einträgen aus der Zeit vor dem Verlauf
     */
    record Ergaenzungsstand(
            String titel,
            @Nullable UUID kategorie,
            @Nullable Instant ergaenztAm,
            @Nullable Boolean titelVonHand) {}

    /** @param zustand der Einordnung, fehlt bei Einträgen aus der Zeit vor dem Verlauf */
    record Entscheidung(UUID ordner, @Nullable String zustand) {}

    /** @param stand fehlt bei Einträgen aus der Zeit vor dem Verlauf */
    record Ortsstand(@Nullable UUID ordner, Verschieben.@Nullable Stand stand) {}

    /**
     * @param datei von welcher der Dateien des Dokuments die Rede ist
     * @param bestand liegt im Ordner mit vorhandenen Dokumenten. Fehlt für die eigene Ablage
     */
    record Dateistand(
            @Nullable UUID datei, String pfad, @Nullable Boolean bestand) {}

    record Nichts() {}

    /** Der Verlauf zeigt ihn nicht. */
    record Notizstand(String text) {}

    /** Fragt mit den Rechten der Person. */
    @Component
    static class Ordnernamen {

        private final JdbcClient jdbc;

        Ordnernamen(JdbcClient jdbc) {
            this.jdbc = jdbc;
        }

        /** @return {@code null}, wenn die Person ihn nicht sehen darf. Auch dass es ihn gibt, ist dann zu viel */
        @Nullable
        String pfad(@Nullable UUID ordner) {
            List<String> namen = jdbc.sql("select unnest(ordnerpfad(id)) from ordner where id = cast(? as uuid)")
                    .param(ordner)
                    .query(String.class)
                    .list();
            return namen.isEmpty() ? null : String.join(" / ", namen);
        }
    }

    @Bean
    Verlaufsart<Entscheidung> eingeordnet(Ordnernamen namen) {
        return new VonSelbst<>(EINGEORDNET, Entscheidung.class, ORDNER) {
            @Override
            public @Nullable Text text(Eintrag<Entscheidung> eintrag) {
                String ordner = namen.pfad(eintrag.nachher().ordner());
                return ordner == null ? null : Text.von("verlauf.eingeordnet", "ordner", ordner);
            }
        };
    }

    /** Ändert nichts am Ort. Deshalb steht es auch nicht im Weg, wenn jemand etwas Früheres zurücknimmt. */
    @Bean
    Verlaufsart<Entscheidung> angenommen(Ordnernamen namen) {
        return new VonSelbst<>(ANGENOMMEN, Entscheidung.class, null) {
            @Override
            public @Nullable Text text(Eintrag<Entscheidung> eintrag) {
                String ordner = namen.pfad(eintrag.nachher().ordner());
                return ordner == null ? null : Text.von("verlauf.angenommen", "ordner", ordner);
            }
        };
    }

    @Bean
    Verlaufsart<Nichts> nachgetragen() {
        return new VonSelbst<>(NACHGETRAGEN, Nichts.class, null) {
            @Override
            public Text text(Eintrag<Nichts> eintrag) {
                return Text.von("verlauf.nachgetragen");
            }
        };
    }

    /** Der Ort bleibt dabei derselbe. */
    @Bean
    Verlaufsart<Nichts> nachgeprueft() {
        return new VonSelbst<>(NACHGEPRUEFT, Nichts.class, null) {
            @Override
            public Text text(Eintrag<Nichts> eintrag) {
                return Text.von("verlauf.nachgeprueft");
            }
        };
    }

    /** Zu sehen ist das erst, wenn es das Dokument wieder gibt. */
    @Bean
    Verlaufsart<Nichts> geloescht() {
        return new VonSelbst<>(GELOESCHT, Nichts.class, null) {
            @Override
            public Text text(Eintrag<Nichts> eintrag) {
                return Text.von("verlauf.geloescht");
            }
        };
    }

    @Bean
    Verlaufsart<Nichts> wiederhergestellt() {
        return new VonSelbst<>(WIEDERHERGESTELLT, Nichts.class, null) {
            @Override
            public Text text(Eintrag<Nichts> eintrag) {
                return Text.von("verlauf.wiederhergestellt");
            }
        };
    }

    @Bean
    Verlaufsart<Nichts> notizAngelegt() {
        return new VonSelbst<>(NOTIZ_ANGELEGT, Nichts.class, null) {
            @Override
            public Text text(Eintrag<Nichts> eintrag) {
                return Text.von("verlauf.notizAngelegt");
            }
        };
    }

    /** Zu sehen ist das erst, wenn es die Notiz wieder gibt. */
    @Bean
    Verlaufsart<Nichts> notizGeloescht() {
        return new VonSelbst<>(NOTIZ_GELOESCHT, Nichts.class, null) {
            @Override
            public Text text(Eintrag<Nichts> eintrag) {
                return Text.von("verlauf.notizGeloescht");
            }
        };
    }

    @Bean
    Verlaufsart<Nichts> notizWiederhergestellt() {
        return new VonSelbst<>(NOTIZ_WIEDERHERGESTELLT, Nichts.class, null) {
            @Override
            public Text text(Eintrag<Nichts> eintrag) {
                return Text.von("verlauf.notizWiederhergestellt");
            }
        };
    }

    /** Lässt sich im Verlauf nicht zurücknehmen. */
    private abstract static class VonSelbst<S> implements Verlaufsart<S> {

        private final String art;
        private final Class<S> stand;
        private final @Nullable String gegenstand;

        VonSelbst(String art, Class<S> stand, @Nullable String gegenstand) {
            this.art = art;
            this.stand = stand;
            this.gegenstand = gegenstand;
        }

        @Override
        public String art() {
            return art;
        }

        @Override
        public Class<S> stand() {
            return stand;
        }

        @Override
        public @Nullable String gegenstand(Eintrag<S> eintrag) {
            return gegenstand;
        }
    }

    @Component
    static class Umbenannt implements Verlaufsart<Titelstand> {

        private final JdbcClient jdbc;
        private final Dokumente dokumente;

        Umbenannt(JdbcClient jdbc, Dokumente dokumente) {
            this.jdbc = jdbc;
            this.dokumente = dokumente;
        }

        @Override
        public String art() {
            return UMBENANNT;
        }

        @Override
        public Class<Titelstand> stand() {
            return Titelstand.class;
        }

        @Override
        public Text text(Eintrag<Titelstand> eintrag) {
            return Text.von(
                    "verlauf.umbenannt",
                    "alt",
                    eintrag.vorher() == null ? "" : eintrag.vorher().titel(),
                    "neu",
                    eintrag.nachher().titel());
        }

        @Override
        public String gegenstand(Eintrag<Titelstand> eintrag) {
            return TITEL;
        }

        @Override
        public boolean ruecknehmbar() {
            return true;
        }

        @Override
        public @Nullable Hindernis hindernis(UUID ich, Eintrag<Titelstand> eintrag) {
            if (eintrag.vorher() == null) {
                return Hindernis.zuAlt();
            }
            String titel = jdbc.sql("select titel from dokument where id = ?")
                    .param(eintrag.dokument())
                    .query(String.class)
                    .single();
            return titel.equals(eintrag.nachher().titel()) ? null : Hindernis.inzwischenAnders();
        }

        @Override
        public void nimmZurueck(UUID ich, Eintrag<Titelstand> eintrag, boolean sichtBestaetigt) {
            dokumente.benenneUm(
                    ich,
                    eintrag.dokument(),
                    eintrag.nachher().titel(),
                    eintrag.vorher().titel(),
                    eintrag.id());
        }
    }

    @Component
    static class NotizGeaendert implements Verlaufsart<Notizstand> {

        private final Notizen notizen;

        NotizGeaendert(Notizen notizen) {
            this.notizen = notizen;
        }

        @Override
        public String art() {
            return NOTIZ_GEAENDERT;
        }

        @Override
        public Class<Notizstand> stand() {
            return Notizstand.class;
        }

        @Override
        public Text text(Eintrag<Notizstand> eintrag) {
            return Text.von("verlauf.notizGeaendert");
        }

        @Override
        public String gegenstand(Eintrag<Notizstand> eintrag) {
            return "notiz";
        }

        @Override
        public boolean ruecknehmbar() {
            return true;
        }

        @Override
        public @Nullable Hindernis hindernis(UUID ich, Eintrag<Notizstand> eintrag) {
            return notizen.lautetNoch(eintrag.dokument(), eintrag.nachher().text())
                    ? null
                    : Hindernis.inzwischenAnders();
        }

        @Override
        public void nimmZurueck(UUID ich, Eintrag<Notizstand> eintrag, boolean sichtBestaetigt) {
            notizen.aendere(
                    ich,
                    eintrag.dokument(),
                    eintrag.nachher().text(),
                    eintrag.vorher().text(),
                    eintrag.id());
        }
    }

    @Component
    static class Ergaenzt implements Verlaufsart<Ergaenzungsstand> {

        private final Dokumente dokumente;

        Ergaenzt(Dokumente dokumente) {
            this.dokumente = dokumente;
        }

        @Override
        public String art() {
            return ERGAENZT;
        }

        @Override
        public Class<Ergaenzungsstand> stand() {
            return Ergaenzungsstand.class;
        }

        @Override
        public Text text(Eintrag<Ergaenzungsstand> eintrag) {
            return Text.von("verlauf.ergaenzt", "titel", eintrag.nachher().titel());
        }

        @Override
        public String gegenstand(Eintrag<Ergaenzungsstand> eintrag) {
            return TITEL;
        }

        @Override
        public boolean ruecknehmbar() {
            return true;
        }

        @Override
        public @Nullable Hindernis hindernis(UUID ich, Eintrag<Ergaenzungsstand> eintrag) {
            if (eintrag.vorher() == null || eintrag.vorher().titelVonHand() == null) {
                return Hindernis.zuAlt();
            }
            return dokumente.istNoch(eintrag.dokument(), eintrag.nachher()) ? null : Hindernis.inzwischenAnders();
        }

        @Override
        public void nimmZurueck(UUID ich, Eintrag<Ergaenzungsstand> eintrag, boolean sichtBestaetigt) {
            dokumente.setzeAngaben(ich, eintrag.dokument(), eintrag.vorher(), eintrag.id());
        }
    }

    @Component
    static class Bestaetigt implements Verlaufsart<Entscheidung> {

        private final JdbcClient jdbc;
        private final Vorschlaege vorschlaege;
        private final Ordnernamen namen;

        Bestaetigt(JdbcClient jdbc, Vorschlaege vorschlaege, Ordnernamen namen) {
            this.jdbc = jdbc;
            this.vorschlaege = vorschlaege;
            this.namen = namen;
        }

        @Override
        public String art() {
            return BESTAETIGT;
        }

        @Override
        public Class<Entscheidung> stand() {
            return Entscheidung.class;
        }

        @Override
        public @Nullable Text text(Eintrag<Entscheidung> eintrag) {
            String ordner = namen.pfad(eintrag.nachher().ordner());
            if (ordner == null) {
                return null;
            }
            // Das Zurücknehmen lässt sich auch zurücknehmen, dann steht hier wieder ein Vorschlag.
            return gilt(eintrag.nachher().zustand())
                    ? Text.von("verlauf.bestaetigt", "ordner", ordner)
                    : Text.von("verlauf.wiederOffen", "ordner", ordner);
        }

        @Override
        public String gegenstand(Eintrag<Entscheidung> eintrag) {
            return ORDNER;
        }

        @Override
        public boolean ruecknehmbar() {
            return true;
        }

        @Override
        public @Nullable Hindernis hindernis(UUID ich, Eintrag<Entscheidung> eintrag) {
            if (eintrag.vorher() == null) {
                return Hindernis.zuAlt();
            }
            Entscheidung jetzt = jdbc.sql(
                            "select ordner_id as ordner, zustand from zuordnung where dokument_id = ? and zustand <> 'ersetzt'")
                    .param(eintrag.dokument())
                    .query(Entscheidung.class)
                    .optional()
                    .orElse(null);
            // Ob ein offener Vorschlag inzwischen als angenommen gilt, macht keinen Unterschied.
            return jetzt != null
                            && jetzt.ordner().equals(eintrag.nachher().ordner())
                            && !jetzt.zustand().equals("geaendert")
                            && gilt(jetzt.zustand()) == gilt(eintrag.nachher().zustand())
                    ? null
                    : Hindernis.inzwischenAnders();
        }

        @Override
        public void nimmZurueck(UUID ich, Eintrag<Entscheidung> eintrag, boolean sichtBestaetigt) {
            vorschlaege.entscheide(
                    ich, eintrag.dokument(), gilt(eintrag.vorher().zustand()), eintrag.id());
        }

        /** Einträge aus der Zeit vor dem Verlauf haben keinen Zustand und halten immer eine Bestätigung fest. */
        private static boolean gilt(@Nullable String zustand) {
            return zustand == null || zustand.equals("bestaetigt");
        }
    }

    @Component
    static class Verschoben implements Verlaufsart<Ortsstand> {

        private final Verschieben verschieben;
        private final Ordnernamen namen;

        Verschoben(Verschieben verschieben, Ordnernamen namen) {
            this.verschieben = verschieben;
            this.namen = namen;
        }

        @Override
        public String art() {
            return VERSCHOBEN;
        }

        @Override
        public Class<Ortsstand> stand() {
            return Ortsstand.class;
        }

        @Override
        public @Nullable Text text(Eintrag<Ortsstand> eintrag) {
            String nach = namen.pfad(eintrag.nachher().ordner());
            if (nach == null) {
                return null;
            }
            String von = eintrag.vorher() == null
                    ? null
                    : namen.pfad(eintrag.vorher().ordner());
            return von == null
                    ? Text.von("verlauf.inOrdner", "nach", nach)
                    : Text.von("verlauf.verschoben", "von", von, "nach", nach);
        }

        @Override
        public String gegenstand(Eintrag<Ortsstand> eintrag) {
            return ORDNER;
        }

        @Override
        public boolean ruecknehmbar() {
            return true;
        }

        @Override
        public @Nullable Hindernis hindernis(UUID ich, Eintrag<Ortsstand> eintrag) {
            if (eintrag.vorher() == null
                    || eintrag.vorher().stand() == null
                    || eintrag.nachher().stand() == null) {
                return Hindernis.zuAlt();
            }
            if (eintrag.vorher().stand().ordner() == null
                    || eintrag.vorher().stand().zuordnung() == null) {
                return new Hindernis(Text.von("vorschlag.fehler.vorherOhneOrdner"));
            }
            return verschieben.liegtNochDort(
                            ich, eintrag.dokument(), eintrag.nachher().stand())
                    ? null
                    : Hindernis.inzwischenAnders();
        }

        @Override
        public void nimmZurueck(UUID ich, Eintrag<Ortsstand> eintrag, boolean sichtBestaetigt) {
            verschieben.stelleHer(ich, eintrag.dokument(), eintrag.vorher().stand(), eintrag.id(), sichtBestaetigt);
        }
    }

    /** Nur am Dokument selbst. Was für einen Ordner gilt, betrifft kein einzelnes. */
    @Component
    static class Beschraenkt implements Verlaufsart<Sichtregel> {

        private final Beschraenkungen beschraenkungen;

        Beschraenkt(Beschraenkungen beschraenkungen) {
            this.beschraenkungen = beschraenkungen;
        }

        @Override
        public String art() {
            return BESCHRAENKT;
        }

        @Override
        public Class<Sichtregel> stand() {
            return Sichtregel.class;
        }

        @Override
        public Text text(Eintrag<Sichtregel> eintrag) {
            return eintrag.nachher().beschraenkt()
                    ? Text.von("verlauf.beschraenkt", "namen", beschraenkungen.beschreibe(eintrag.nachher()))
                    : Text.von("verlauf.nichtBeschraenkt");
        }

        @Override
        public String gegenstand(Eintrag<Sichtregel> eintrag) {
            return "beschraenkung";
        }

        @Override
        public boolean ruecknehmbar() {
            return true;
        }

        @Override
        public @Nullable Hindernis hindernis(UUID ich, Eintrag<Sichtregel> eintrag) {
            if (!beschraenkungen.giltNoch(eintrag.dokument(), eintrag.nachher())) {
                return Hindernis.inzwischenAnders();
            }
            return beschraenkungen.gibtEsNoch(Objects.requireNonNull(eintrag.vorher()))
                    ? null
                    : new Hindernis(Text.von("beschraenkung.fehler.gruppeWeg"));
        }

        @Override
        public void nimmZurueck(UUID ich, Eintrag<Sichtregel> eintrag, boolean sichtBestaetigt) {
            beschraenkungen.stelleHer(
                    ich,
                    eintrag.dokument(),
                    eintrag.nachher(),
                    Objects.requireNonNull(eintrag.vorher()),
                    eintrag.id(),
                    sichtBestaetigt);
        }
    }

    @Component
    static class OriginalGeaendert implements Verlaufsart<Originalstand> {

        private final Papieroriginale originale;

        OriginalGeaendert(Papieroriginale originale) {
            this.originale = originale;
        }

        @Override
        public String art() {
            return Papieroriginale.GEAENDERT;
        }

        @Override
        public Class<Originalstand> stand() {
            return Originalstand.class;
        }

        @Override
        public Text text(Eintrag<Originalstand> eintrag) {
            return Text.von("verlauf.original", "stand", originale.beschreibe(eintrag.nachher()));
        }

        @Override
        public String gegenstand(Eintrag<Originalstand> eintrag) {
            return "original";
        }

        @Override
        public boolean ruecknehmbar() {
            return true;
        }

        @Override
        public @Nullable Hindernis hindernis(UUID ich, Eintrag<Originalstand> eintrag) {
            if (!originale.stand(eintrag.dokument()).equals(eintrag.nachher())) {
                return Hindernis.inzwischenAnders();
            }
            return originale.ortVorhanden(Objects.requireNonNull(eintrag.vorher()))
                    ? null
                    : new Hindernis(Text.von("original.fehler.ortWeg"));
        }

        /** Auch wer es wann bestätigt hatte, gilt danach wieder. */
        @Override
        public void nimmZurueck(UUID ich, Eintrag<Originalstand> eintrag, boolean sichtBestaetigt) {
            originale.setze(ich, eintrag.dokument(), Objects.requireNonNull(eintrag.vorher()), eintrag.id());
        }
    }

    @Component
    static class DateiVerschoben implements Verlaufsart<Dateistand> {

        private final Dateibewegungen bewegungen;
        private final Archivierung archivierung;

        DateiVerschoben(Dateibewegungen bewegungen, Archivierung archivierung) {
            this.bewegungen = bewegungen;
            this.archivierung = archivierung;
        }

        @Override
        public String art() {
            return DATEI;
        }

        @Override
        public Class<Dateistand> stand() {
            return Dateistand.class;
        }

        @Override
        public Text text(Eintrag<Dateistand> eintrag) {
            Dateistand vorher = Objects.requireNonNull(eintrag.vorher());
            String von = vorher.pfad();
            String nach = eintrag.nachher().pfad();
            if (Boolean.TRUE.equals(vorher.bestand())) {
                return Text.von("verlauf.dateiAusBestand", "von", von, "nach", nach);
            }
            return Boolean.TRUE.equals(eintrag.nachher().bestand())
                    ? Text.von("verlauf.dateiInBestand", "von", von, "nach", nach)
                    : Text.von("verlauf.datei", "von", von, "nach", nach);
        }

        @Override
        public @Nullable String gegenstand(Eintrag<Dateistand> eintrag) {
            return eintrag.vorgang() == null
                    ? null
                    : "datei " + eintrag.nachher().datei();
        }

        @Override
        public boolean ruecknehmbar() {
            return true;
        }

        @Override
        public @Nullable Hindernis hindernis(UUID ich, Eintrag<Dateistand> eintrag) {
            return bewegungen.hindernis(ich, eintrag.vorgang());
        }

        /** Eingetragen wird es, sobald die Datei wirklich dort liegt. */
        @Override
        public void nimmZurueck(UUID ich, Eintrag<Dateistand> eintrag, boolean sichtBestaetigt) {
            archivierung.nimmZurueck(ich, eintrag.vorgang());
        }
    }
}
