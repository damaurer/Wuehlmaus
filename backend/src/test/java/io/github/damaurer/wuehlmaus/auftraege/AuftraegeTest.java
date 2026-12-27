package io.github.damaurer.wuehlmaus.auftraege;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.Datenbankcontainer;
import io.github.damaurer.wuehlmaus.api.Deutsch;
import io.github.damaurer.wuehlmaus.api.NichtGefunden;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.auftraege.Auftragsart.Abschluss;
import io.github.damaurer.wuehlmaus.auftraege.Warteschlange.Uebernommen;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** Aufträge im laufenden Betrieb. Den Arbeiter startet jeder Test selbst, sobald alles eingestellt ist. */
@SpringBootTest(properties = {"wuehlmaus.auftraege.sperrdauer=2s", "wuehlmaus.auftraege.nachfrage=20ms"})
@Import(Datenbankcontainer.class)
class AuftraegeTest {

    private interface Arbeit {
        Abschluss fuehreAus(Auftrag auftrag) throws Exception;
    }

    private static volatile Arbeit arbeit;
    private static volatile boolean llmBereit;
    private static volatile boolean ersatzBereit;

    private record Probe(String name, boolean brauchtLlm, boolean machtPlatz, Duration hoechstdauer)
            implements Auftragsart {

        @Override
        public Text bezeichnung() {
            return Text.von("auftrag.art.unbekannt");
        }

        @Override
        public Abschluss fuehreAus(Auftrag auftrag) throws Exception {
            return arbeit.fuehreAus(auftrag);
        }

        @Override
        public boolean gehtMitErsatzmodell() {
            return name.equals("auch_ersatz");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Arten {

        @Bean
        Auftragsart probe() {
            return new Probe("probe", false, false, Duration.ofMinutes(1));
        }

        @Bean
        Auftragsart mitLlm() {
            return new Probe("mit_llm", true, true, Duration.ofMinutes(1));
        }

        @Bean
        Auftragsart auchErsatz() {
            return new Probe("auch_ersatz", true, true, Duration.ofMinutes(1));
        }

        @Bean
        Auftragsart kurz() {
            return new Probe("kurz", false, false, Duration.ofMillis(100));
        }

        @Bean
        Auftragsart rechnet() {
            return new Probe("rechnet", false, true, Duration.ofMinutes(1));
        }

        @Bean
        @Primary
        LlmBereitschaft llmBereitschaft() {
            return new LlmBereitschaft() {
                @Override
                public boolean bereit() {
                    return llmBereit;
                }

                @Override
                public boolean ersatzBereit() {
                    return ersatzBereit;
                }
            };
        }
    }

    @Autowired
    private Auftraege auftraege;

    @Autowired
    private Warteschlange warteschlange;

    @Autowired
    private Arbeiter arbeiter;

    @Autowired
    private Chatvorrang vorrang;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transaktion;

    /** Unter dieser Art hinterlässt ein Abschluss im Test eine Spur im Protokoll. */
    private final String spur = UUID.randomUUID().toString();

    @BeforeEach
    void beginneLeer() {
        arbeiter.stop();
        arbeit = auftrag -> Abschluss.NICHTS;
        llmBereit = false;
        ersatzBereit = false;
        Zugriff.alsDienst(() -> jdbc.sql("delete from auftrag").update());
    }

    @AfterEach
    void halteAn() {
        arbeiter.stop();
    }

    @Test
    void fuehrtAuftraegeMitIhrenAngabenAus() {
        arbeit = auftrag -> () -> hinterlasse(auftrag.angaben().get("spur"));
        stelleEin(NeuerAuftrag.fuer("probe").mitAngaben(Map.of("spur", spur)));

        arbeiter.start();

        warteBis(() -> anzahl("fertig") == 1);
        assertThat(spuren()).isEqualTo(1);
    }

    @Test
    void nimmtDasselbeKennzeichenNurEinmalAn() {
        NeuerAuftrag neu = NeuerAuftrag.fuer("probe").nurEinmal("datei:1");
        assertThat(stelleEin(neu)).isTrue();
        assertThat(stelleEin(neu)).isFalse();

        arbeiter.start();
        warteBis(() -> anzahl("fertig") == 1);

        assertThat(stelleEin(neu)).as("auch nach dem Ende").isFalse();
        assertThat(stelleEin(NeuerAuftrag.fuer("probe").nurEinmal("datei:2"))).isTrue();
    }

    @Test
    void lehntUnbekannteArtenAb() {
        assertThatThrownBy(() -> stelleEin(NeuerAuftrag.fuer("gibt_es_nicht")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nimmtAnDerTransaktionDesAufrufersTeil() {
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            auftraege.stelleEin(NeuerAuftrag.fuer("probe"));
            status.setRollbackOnly();
            return null;
        }));

        assertThat(anzahl("bereit")).isZero();
    }

    @Test
    void beachtetVorrangUndFruehestenStart() {
        stelleEin(NeuerAuftrag.fuer("probe").nurEinmal("normal"));
        stelleEin(NeuerAuftrag.fuer("probe").nurEinmal("danach"));
        stelleEin(NeuerAuftrag.fuer("probe").nurEinmal("eilig").mitVorrang(1));
        stelleEin(NeuerAuftrag.fuer("probe")
                .nurEinmal("morgen")
                .mitVorrang(0)
                .fruehestensAm(Instant.now().plus(Duration.ofDays(1))));

        assertThat(List.of(uebernimm(), uebernimm(), uebernimm()))
                .extracting(uebernommen -> kennzeichen(uebernommen.auftrag().id()))
                .containsExactly("eilig", "normal", "danach");
        assertThat(Zugriff.alsDienst(() -> warteschlange.uebernimm(false, Set.of())))
                .isEmpty();
    }

    @Test
    void auftraegeFuerDasLlmWartenUndHaltenAndereNichtAuf() {
        stelleEin(NeuerAuftrag.fuer("mit_llm").mitVorrang(1));
        stelleEin(NeuerAuftrag.fuer("probe"));
        arbeiter.start();

        warteBis(() -> anzahl("fertig") == 1);
        assertThat(anzahl("bereit")).isEqualTo(1);

        llmBereit = true;
        warteBis(() -> anzahl("fertig") == 2);
    }

    @Test
    void dasErsatzmodellUebernimmtNurWasEsKann() {
        ersatzBereit = true;
        stelleEin(NeuerAuftrag.fuer("mit_llm").mitVorrang(1));
        stelleEin(NeuerAuftrag.fuer("auch_ersatz"));
        arbeiter.start();

        warteBis(() -> anzahl("fertig") == 1);
        assertThat(Zugriff.alsDienst(() -> jdbc.sql("select art from auftrag where zustand = 'bereit'")
                        .query(String.class)
                        .list()))
                .contains("mit_llm")
                .doesNotContain("auch_ersatz");
        llmBereit = true;
        warteBis(() -> anzahl("fertig") == 2);
    }

    @Test
    void auftraegeFuerDasLlmLaufenEinzelnUndNebenDenAnderen() throws InterruptedException {
        llmBereit = true;
        CountDownLatch weiter = new CountDownLatch(1);
        AtomicInteger mitLlm = new AtomicInteger();
        arbeit = auftrag -> {
            if (auftrag.art().equals("mit_llm")) {
                mitLlm.incrementAndGet();
                weiter.await();
            }
            return Abschluss.NICHTS;
        };
        for (int i = 0; i < 4; i++) {
            stelleEin(NeuerAuftrag.fuer("mit_llm").mitVorrang(1));
        }
        stelleEin(NeuerAuftrag.fuer("probe"));
        arbeiter.start();

        warteBis(() -> anzahl("fertig") == 1 && mitLlm.get() == 1);
        Thread.sleep(200);
        assertThat(mitLlm).hasValue(1);

        weiter.countDown();
        warteBis(() -> anzahl("fertig") == 5);
    }

    @Test
    void waehrendEinerFrageRuhtNurWasPlatzMachtUndWirdDanachNachgeholt() throws InterruptedException {
        llmBereit = true;
        CountDownLatch begonnen = new CountDownLatch(2);
        AtomicInteger unterbrochen = new AtomicInteger();
        List<Integer> versuche = new CopyOnWriteArrayList<>();
        arbeit = auftrag -> {
            versuche.add(auftrag.versuch());
            begonnen.countDown();
            try {
                Thread.sleep(Duration.ofMinutes(1));
            } catch (InterruptedException e) {
                unterbrochen.incrementAndGet();
                throw new IllegalStateException("So verpacken es manche Bibliotheken", e);
            }
            return Abschluss.NICHTS;
        };
        stelleEin(NeuerAuftrag.fuer("rechnet").mitVorrang(1));
        stelleEin(NeuerAuftrag.fuer("mit_llm").mitVorrang(1));
        arbeiter.start();
        assertThat(begonnen.await(10, TimeUnit.SECONDS)).isTrue();

        vorrang.beginne();
        try {
            // Ein Thread, der gerade nachsah, übernimmt womöglich einen davon noch einmal und gibt ihn gleich zurück.
            warteBis(() -> unterbrochen.get() >= 2 && anzahl("bereit") == 2);
            arbeit = auftrag -> {
                versuche.add(auftrag.versuch());
                return () -> hinterlasse(spur);
            };
            stelleEin(NeuerAuftrag.fuer("probe"));
            warteBis(() -> anzahl("fertig") == 1);
            Thread.sleep(200);
            assertThat(anzahl("bereit")).isEqualTo(2);
        } finally {
            vorrang.beende();
        }

        warteBis(() -> anzahl("fertig") == 3);
        assertThat(spuren()).isEqualTo(3);
        assertThat(versuche).as("Platz machen zählt nicht als Versuch").containsOnly(1);
        assertThat(hatFehler()).isFalse();
    }

    @Test
    void ruhtBisDieLetzteFrageBeantwortetIst() throws InterruptedException {
        vorrang.beginne();
        vorrang.beginne();
        stelleEin(NeuerAuftrag.fuer("rechnet"));
        arbeiter.start();
        vorrang.beende();
        Thread.sleep(200);
        assertThat(anzahl("bereit")).isEqualTo(1);

        vorrang.beende();
        warteBis(() -> anzahl("fertig") == 1);
    }

    @Test
    void wasBeimUnterbrechenSchonFertigIstBleibt() throws InterruptedException {
        CountDownLatch begonnen = new CountDownLatch(1);
        AtomicInteger laeufe = new AtomicInteger();
        arbeit = auftrag -> {
            laeufe.incrementAndGet();
            begonnen.countDown();
            while (!Thread.currentThread().isInterrupted()) {
                Thread.onSpinWait();
            }
            return () -> hinterlasse(spur);
        };
        stelleEin(NeuerAuftrag.fuer("rechnet"));
        arbeiter.start();
        assertThat(begonnen.await(10, TimeUnit.SECONDS)).isTrue();

        vorrang.beginne();
        try {
            warteBis(() -> anzahl("fertig") == 1);
        } finally {
            vorrang.beende();
        }
        assertThat(spuren()).isEqualTo(1);
        assertThat(laeufe).hasValue(1);
    }

    @Test
    void einDauerhaftFehlschlagenderAuftragBlockiertNichtUndIstSichtbar() {
        arbeit = auftrag -> {
            if (auftrag.angaben().containsKey("kaputt")) {
                throw new IllegalStateException("geht\0nicht");
            }
            return Abschluss.NICHTS;
        };
        stelleEin(NeuerAuftrag.fuer("probe").mitVorrang(1).mitAngaben(Map.of("kaputt", "ja")));
        for (int i = 0; i < 5; i++) {
            stelleEin(NeuerAuftrag.fuer("probe"));
        }
        arbeiter.start();

        warteBis(() -> anzahl("fertig") == 5);
        assertThat(hinweis()).isEmpty();
        warteBis(() -> {
            ueberspringePausen();
            return anzahl("gescheitert") == 1;
        });

        assertThat(hinweis()).contains("gescheitert sind: 1.").doesNotContain("geht");
        Map<String, Object> zeile = Zugriff.alsDienst(
                () -> jdbc.sql("select id, versuche, letzter_fehler from auftrag where zustand = 'gescheitert'")
                        .query()
                        .singleRow());
        assertThat(zeile)
                .containsEntry("versuche", Warteschlange.VERSUCHE)
                .containsEntry("letzter_fehler", "java.lang.IllegalStateException: gehtnicht");

        arbeit = auftrag -> Abschluss.NICHTS;
        versucheErneut((UUID) zeile.get("id"));
        warteBis(() -> anzahl("fertig") == 6);
        assertThat(hinweis()).isEmpty();
        assertThatThrownBy(() -> versucheErneut((UUID) zeile.get("id"))).isInstanceOf(NichtGefunden.class);
    }

    @Test
    void pausenWachsenVonVersuchZuVersuch() {
        assertThat(List.of(1, 2, 3, 4))
                .extracting(versuch -> Warteschlange.pause(versuch).toMinutes())
                .containsExactly(1L, 4L, 16L, 64L);
    }

    @Test
    void scheitertDerAbschlussBleibtNichtsDavonStehen() {
        AtomicInteger versuch = new AtomicInteger();
        arbeit = auftrag -> () -> {
            hinterlasse(spur);
            if (versuch.incrementAndGet() == 1) {
                throw new IllegalStateException();
            }
        };
        stelleEin(NeuerAuftrag.fuer("probe"));
        arbeiter.start();

        warteBis(() -> {
            ueberspringePausen();
            return anzahl("fertig") == 1;
        });
        assertThat(versuch).hasValue(2);
        assertThat(spuren()).isEqualTo(1);
    }

    @Test
    void unterbrichtZuLangeArbeit() {
        arbeit = auftrag -> {
            Thread.sleep(Duration.ofMinutes(1));
            return Abschluss.NICHTS;
        };
        stelleEin(NeuerAuftrag.fuer("kurz"));
        arbeiter.start();

        warteBis(() -> anzahl("bereit") == 1 && hatFehler());

        arbeit = auftrag -> Abschluss.NICHTS;
        ueberspringePausen();
        warteBis(() -> anzahl("fertig") == 1);
    }

    @Test
    void langeArbeitBehaeltIhreSperre() {
        AtomicInteger begonnen = new AtomicInteger();
        arbeit = auftrag -> {
            begonnen.incrementAndGet();
            Thread.sleep(Duration.ofSeconds(4)); // doppelte Sperrdauer
            return Abschluss.NICHTS;
        };
        stelleEin(NeuerAuftrag.fuer("probe"));
        arbeiter.start();

        warteBis(() -> anzahl("fertig") == 1);
        assertThat(begonnen).hasValue(1);
    }

    @Test
    void geordnetesBeendenKostetKeinenVersuch() throws InterruptedException {
        CountDownLatch begonnen = new CountDownLatch(1);
        arbeit = auftrag -> {
            begonnen.countDown();
            Thread.sleep(Duration.ofMinutes(1));
            return Abschluss.NICHTS;
        };
        stelleEin(NeuerAuftrag.fuer("probe"));
        arbeiter.start();
        assertThat(begonnen.await(10, TimeUnit.SECONDS)).isTrue();

        arbeiter.stop();

        assertThat(anzahl("bereit")).isEqualTo(1);
        assertThat(uebernimm().auftrag().versuch()).isEqualTo(1);
    }

    @Test
    void werDieSperreVerlorenHatSchliesstNichtsMehrAb() {
        stelleEin(NeuerAuftrag.fuer("probe"));
        Uebernommen alt = uebernimm();
        lasseSperrenAblaufen();
        Uebernommen neu = uebernimm();
        assertThat(neu.auftrag().id()).isEqualTo(alt.auftrag().id());
        assertThat(neu.auftrag().versuch()).isEqualTo(2);

        assertThat(schliesseAb(alt)).isFalse();
        assertThat(spuren()).isZero();
        assertThat(schliesseAb(neu)).isTrue();
        assertThat(schliesseAb(neu)).isFalse();
        assertThat(spuren()).isEqualTo(1);
    }

    @Test
    void einAuftragDerJedesMalAbstuerztGiltAlsGescheitert() {
        stelleEin(NeuerAuftrag.fuer("probe"));
        for (int i = 0; i < Warteschlange.VERSUCHE; i++) {
            assertThat(Zugriff.alsDienst(warteschlange::beendeAbgebrochene)).isZero();
            uebernimm();
            lasseSperrenAblaufen();
        }

        assertThat(Zugriff.alsDienst(() -> warteschlange.uebernimm(false, Set.of())))
                .isEmpty();
        assertThat(Zugriff.alsDienst(warteschlange::beendeAbgebrochene)).isEqualTo(1);
        assertThat(hinweis()).contains("gescheitert sind: 1.");
    }

    @Test
    void raeumtNurAlteFertigeAuftraegeWeg() {
        for (String kennzeichen : List.of("alt", "neu", "gescheitert")) {
            stelleEin(NeuerAuftrag.fuer("probe").nurEinmal(kennzeichen));
        }
        Zugriff.alsDienst(() -> jdbc.sql("""
                        update auftrag set zustand = case einmalig when 'gescheitert' then 'gescheitert' else 'fertig' end,
                               beendet_am = now() - case einmalig when 'neu' then 29 else 31 end * interval '1 day'
                        """).update());

        Zugriff.alsDienst(() -> warteschlange.loescheFertige(Duration.ofDays(30)));

        assertThat(Zugriff.alsDienst(() -> jdbc.sql("select einmalig from auftrag")
                        .query(String.class)
                        .list()))
                .containsExactlyInAnyOrder("neu", "gescheitert");
    }

    @Test
    void einGelungenerTageslaufErledigtFruehereGescheiterte() {
        stelleEin(NeuerAuftrag.fuer(Aufraeumen.NAME).nurEinmal("frueher"));
        Zugriff.alsDienst(() -> jdbc.sql("update auftrag set zustand = 'gescheitert', beendet_am = now()")
                .update());
        assertThat(hinweis()).isNotEmpty();

        arbeiter.start(); // stellt die Tagesaufgabe selbst ein

        warteBis(() -> hinweis().isEmpty());
    }

    private boolean stelleEin(NeuerAuftrag neu) {
        return Zugriff.alsDienst(() -> auftraege.stelleEin(neu));
    }

    private void versucheErneut(UUID id) {
        Zugriff.alsDienst(() -> {
            auftraege.versucheErneut(id);
            return null;
        });
    }

    private String hinweis() {
        return Zugriff.alsDienst(auftraege::hinweis).map(Deutsch::von).orElse("");
    }

    private Uebernommen uebernimm() {
        return Zugriff.alsDienst(() -> warteschlange.uebernimm(false, Set.of())).orElseThrow();
    }

    private boolean schliesseAb(Uebernommen uebernommen) {
        return Zugriff.alsDienst(() -> warteschlange.schliesseAb(uebernommen, () -> hinterlasse(spur), false));
    }

    private void hinterlasse(String art) {
        jdbc.sql("insert into protokoll (art) values (?)").param(art).update();
    }

    private long spuren() {
        return Zugriff.alsDienst(() -> jdbc.sql("select count(*) from protokoll where art = ?")
                .param(spur)
                .query(Long.class)
                .single());
    }

    /** Ohne die Tagesaufgaben, die der Arbeiter von selbst einstellt. */
    private long anzahl(String zustand) {
        return Zugriff.alsDienst(() -> jdbc.sql(
                        "select count(*) from auftrag where zustand = ? and art in ('probe', 'mit_llm', 'auch_ersatz', 'kurz', 'rechnet')")
                .param(zustand)
                .query(Long.class)
                .single());
    }

    private boolean hatFehler() {
        return Zugriff.alsDienst(() -> jdbc.sql("select bool_or(letzter_fehler is not null) from auftrag")
                .query(Boolean.class)
                .single());
    }

    private String kennzeichen(UUID id) {
        return Zugriff.alsDienst(() -> jdbc.sql("select einmalig from auftrag where id = ?")
                .param(id)
                .query(String.class)
                .single());
    }

    private void ueberspringePausen() {
        Zugriff.alsDienst(() -> jdbc.sql("update auftrag set fruehestens_am = now() where zustand = 'bereit'")
                .update());
    }

    private void lasseSperrenAblaufen() {
        Zugriff.alsDienst(
                () -> jdbc.sql("update auftrag set gesperrt_bis = now() - interval '1 second' where zustand = 'laeuft'")
                        .update());
    }

    static void warteBis(BooleanSupplier bedingung) {
        long ende = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!bedingung.getAsBoolean()) {
            assertThat(System.nanoTime()).as("Zeit zum Warten").isLessThan(ende);
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
