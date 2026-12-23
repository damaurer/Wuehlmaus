package io.github.damaurer.wuehlmaus.texte;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.damaurer.wuehlmaus.testsatz.Testsatz;
import io.github.damaurer.wuehlmaus.texte.Lesung.Ergebnis;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

@Timeout(60)
class LeseprozesseTest {

    private static final Path EGAL = Path.of("egal");

    /** Verhält sich je nach Namen der Datei so, wie es eine bösartige Datei erreichen könnte. */
    static final class Stoerprogramm {

        public static void main(String[] angaben) throws Exception {
            var ein = new DataInputStream(System.in);
            var aus = new DataOutputStream(System.out);
            while (true) {
                ein.readUTF();
                String name = ein.readUTF();
                ein.readByte();
                ein.readInt();
                ein.readInt();
                switch (name) {
                    case "endlos" -> Thread.sleep(Duration.ofHours(1));
                    case "unterprogramm" ->
                        new ProcessBuilder("sleep", "3600").start().waitFor();
                    case "speicher" -> System.err.println(new long[Integer.MAX_VALUE - 8].length);
                    case "absturz" -> Runtime.getRuntime().halt(1);
                    case "umgebung" ->
                        Lesung.ohneText(
                                        Ergebnis.GELESEN,
                                        String.join(",", System.getenv().keySet()))
                                .schreibe(aus);
                    default ->
                        Lesung.ohneText(
                                        Ergebnis.GELESEN,
                                        "" + ProcessHandle.current().pid())
                                .schreibe(aus);
                }
            }
        }
    }

    @Test
    void liestMitDemEchtenProgrammGenausoWieOhneProzess() throws Exception {
        try (var prozesse = new Offen(Duration.ofMinutes(1), Leseprogramm.class)) {
            for (String name : new String[] {"brief.pdf", "kaputt.pdf", "mail.eml"}) {
                Lesung erwartet = new Dateileser().lies(DateileserTest.datei(name), name);

                assertThat(prozesse.lies(DateileserTest.datei(name), name))
                        .usingRecursiveComparison()
                        .isEqualTo(erwartet);
            }
        }
    }

    @Test
    @ExtendWith(MitProgrammen.class)
    void erkenntTextMitDemEchtenProgramm(@TempDir Path ordner) throws Exception {
        Path scan = Testsatz.schreibe(Testsatz.dokument("kassenbon-supermarkt-1"), ordner);
        try (var prozesse = new Offen(Duration.ofMinutes(1), Leseprogramm.class)) {
            assertThat(prozesse.erkenne(scan, "bon.jpg", 1)).isEqualTo(new Dateileser().erkenne(scan, "bon.jpg", 1));
        }
    }

    @Test
    void benutztEinenProzessMehrmals() throws Exception {
        try (var prozesse = new Offen(Duration.ofSeconds(30), Stoerprogramm.class)) {
            assertThat(prozesse.lies(EGAL, "a").mime())
                    .isEqualTo(prozesse.lies(EGAL, "b").mime());
        }
    }

    @Test
    void nachAbsturzUndSpeichermangelGehtEsMitEinemNeuenProzessWeiter() throws Exception {
        try (var prozesse = new Offen(Duration.ofSeconds(30), Stoerprogramm.class)) {
            for (String name : new String[] {"absturz", "speicher"}) {
                String vorher = prozesse.lies(EGAL, "a").mime();

                assertThatThrownBy(() -> prozesse.lies(EGAL, name)).isInstanceOf(Leseprozesse.Abgebrochen.class);

                assertThat(prozesse.lies(EGAL, "a").mime()).isNotEqualTo(vorher);
            }
        }
    }

    @Test
    void beendetEinenProzessDerZuLangeBraucht() throws Exception {
        try (var prozesse = new Offen(Duration.ofSeconds(3), Stoerprogramm.class)) {
            long pid = Long.parseLong(prozesse.lies(EGAL, "a").mime());

            assertThatThrownBy(() -> prozesse.lies(EGAL, "endlos")).isInstanceOf(Leseprozesse.Abgebrochen.class);

            ProcessHandle.of(pid).ifPresent(prozess -> prozess.onExit().join());
        }
    }

    /** So läuft Tesseract. */
    @Test
    @DisabledOnOs(OS.WINDOWS)
    void beendetAuchProgrammeDieDerProzessGestartetHat() throws Exception {
        try (var prozesse = new Offen(Duration.ofSeconds(3), Stoerprogramm.class)) {
            CompletableFuture<ProcessHandle> unterprogramm = CompletableFuture.supplyAsync(() -> {
                while (true) {
                    var gefunden = ProcessHandle.current()
                            .descendants()
                            .filter(p -> p.info().command().orElse("").endsWith("sleep"))
                            .findFirst();
                    if (gefunden.isPresent()) {
                        return gefunden.get();
                    }
                    Thread.onSpinWait();
                }
            });

            assertThatThrownBy(() -> prozesse.lies(EGAL, "unterprogramm")).isInstanceOf(Leseprozesse.Abgebrochen.class);

            unterprogramm.join().onExit().join();
        }
    }

    @Test
    void gibtDieUmgebungNichtWeiter() throws Exception {
        try (var prozesse = new Offen(Duration.ofSeconds(30), Stoerprogramm.class)) {
            assertThat(System.getenv()).containsKey("PATH");
            assertThat(prozesse.lies(EGAL, "umgebung").mime()).doesNotContain("PATH");
        }
    }

    private static final class Offen extends Leseprozesse implements AutoCloseable {

        Offen(Duration hoechstdauer, Class<?> programm) {
            super(hoechstdauer, programm);
        }

        @Override
        public void close() {
            destroy();
        }
    }
}
