package io.github.damaurer.wuehlmaus.texte;

import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Feldeintrag;
import io.github.damaurer.wuehlmaus.texte.Formularinhalt.Stelle;
import io.github.damaurer.wuehlmaus.texte.Leseprogramm.Aufgabe;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

/**
 * Liest Dateien und erkennt Text in eigenen Prozessen. Eine Datei, die den Speicher füllt oder das Lesen endlos dauern
 * lässt, trifft so nur ihren Prozess und nie die Anwendung.
 *
 * <p>Ein Prozess liest viele Dateien nacheinander, denn sein Start dauert länger als die meisten von
 * ihnen. Ohne Arbeit endet er nach einer Minute.
 */
@Component
class Leseprozesse implements DisposableBean {

    /** Der Prozess hat aufgegeben oder musste beendet werden. */
    static final class Abgebrochen extends IOException {

        Abgebrochen(String grund) {
            super(grund);
        }
    }

    /** Was eine Aufgabe über die üblichen Angaben hinaus braucht. */
    @FunctionalInterface
    private interface Zusatz {
        Zusatz KEINER = ziel -> {};

        void schreibe(DataOutputStream ziel) throws IOException;
    }

    @FunctionalInterface
    private interface Antwort<T> {
        T lies(DataInputStream quelle) throws IOException;
    }

    private static final Duration LEERLAUF = Duration.ofMinutes(1);

    /** Danach kommt ein frischer Prozess, falls eine Bibliothek Speicher oder Dateien nicht freigibt. */
    private static final int DATEIEN_JE_PROZESS = 500;

    private final Duration hoechstdauer;
    private final Class<?> programm;

    private final Deque<Prozess> freie = new ArrayDeque<>();
    private final ExecutorService gespraeche = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService aufseher = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("leseprozesse").factory());
    private boolean beendet;

    @Autowired
    Leseprozesse(@Value("${wuehlmaus.texte.hoechstdauer}") Duration hoechstdauer) {
        this(hoechstdauer, Leseprogramm.class);
    }

    Leseprozesse(Duration hoechstdauer, Class<?> programm) {
        this.hoechstdauer = hoechstdauer;
        this.programm = programm;
        long takt = LEERLAUF.toSeconds() / 2;
        aufseher.scheduleWithFixedDelay(this::beendeUntaetige, takt, takt, TimeUnit.SECONDS);
    }

    /**
     * @param name der eigentliche Name der Datei
     * @throws Abgebrochen wenn es zu lange dauert oder der Prozess dabei endet
     */
    Lesung lies(Path datei, String name) throws IOException, InterruptedException {
        return frage(datei, name, Aufgabe.LESEN, 0, 0, Lesung::lies);
    }

    /**
     * Erkennt den Text auf einer Seite, die ein Bild ist.
     *
     * @param nr beginnt bei 1
     * @throws Abgebrochen wenn es zu lange dauert oder der Prozess dabei endet
     */
    Erkennung erkenne(Path datei, String name, int nr) throws IOException, InterruptedException {
        return frage(datei, name, Aufgabe.ERKENNEN, nr, 0, Erkennung::lies);
    }

    /**
     * Zeichnet eine Seite zum Ansehen.
     *
     * @param nr beginnt bei 1
     * @param drehung in Grad im Uhrzeigersinn
     * @return JPEG, leer, wenn sich die Seite nicht zeichnen lässt
     * @throws Abgebrochen wenn es zu lange dauert oder der Prozess dabei endet
     */
    byte[] zeige(Path datei, String name, int nr, int drehung) throws IOException, InterruptedException {
        return frage(datei, name, Aufgabe.ZEIGEN, nr, drehung, Leseprozesse::liesDatei);
    }

    /**
     * Liest die Felder eines Formulars.
     *
     * @param blaetter Seiten, auf denen nach Linien und Kästchen zu suchen ist, falls die Datei keine Felder hat
     * @return {@code null}, wenn die Datei keines ist
     * @throws Abgebrochen wenn es zu lange dauert oder der Prozess dabei endet
     */
    @Nullable
    Formularinhalt liesFormular(Path datei, String name, List<Formularblatt> blaetter)
            throws IOException, InterruptedException {
        return frage(
                datei,
                name,
                Aufgabe.FORMULAR_LESEN,
                0,
                0,
                ziel -> Formularblatt.schreibe(ziel, blaetter),
                antwort -> antwort.readBoolean() ? Formularinhalt.lies(antwort) : null);
    }

    /**
     * Schreibt eine Kopie mit gefüllten Feldern.
     *
     * @param drehungen fehlt, wenn die Datei selbst Felder hat, sonst je Seite, siehe {@link Erkennung}
     * @return leer, wenn sich die Datei nicht ausfüllen lässt
     * @throws Abgebrochen wenn es zu lange dauert oder der Prozess dabei endet
     */
    byte[] fuelleFormular(Path datei, String name, @Nullable List<Integer> drehungen, List<Feldeintrag> eintraege)
            throws IOException, InterruptedException {
        return frage(
                datei, name, Aufgabe.FORMULAR_FUELLEN, 0, 0, zusatz(drehungen, eintraege), Leseprozesse::liesDatei);
    }

    /** Wie {@link #zeige}, nur mit gefüllten Feldern. Geht nicht mit Word. */
    byte[] zeigeFormular(
            Path datei,
            String name,
            @Nullable List<Integer> drehungen,
            List<Feldeintrag> eintraege,
            int nr,
            int drehung)
            throws IOException, InterruptedException {
        return frage(
                datei,
                name,
                Aufgabe.FORMULAR_ZEIGEN,
                nr,
                drehung,
                zusatz(drehungen, eintraege),
                Leseprozesse::liesDatei);
    }

    private static Zusatz zusatz(@Nullable List<Integer> drehungen, List<Feldeintrag> eintraege) {
        return ziel -> {
            ziel.writeInt(drehungen == null ? -1 : drehungen.size());
            for (int drehung : drehungen == null ? List.<Integer>of() : drehungen) {
                ziel.writeInt(drehung);
            }
            ziel.writeInt(eintraege.size());
            for (Feldeintrag eintrag : eintraege) {
                ziel.writeInt(eintrag.nr());
                ziel.writeUTF(eintrag.wert());
                ziel.writeInt(eintrag.option());
                ziel.writeBoolean(eintrag.ungeprueft());
                Stelle stelle = eintrag.stelle();
                ziel.writeBoolean(stelle != null);
                if (stelle != null) {
                    ziel.writeInt(stelle.seite());
                    for (int kante : stelle.lage()) {
                        ziel.writeInt(kante);
                    }
                    ziel.writeByte(stelle.art().ordinal());
                    ziel.writeBoolean(stelle.mehrzeilig());
                    ziel.writeInt(stelle.zellen());
                }
                byte[] bild = eintrag.bild();
                ziel.writeBoolean(bild != null);
                if (bild != null) {
                    ziel.writeInt(bild.length);
                    ziel.write(bild);
                }
            }
        };
    }

    private static byte[] liesDatei(DataInputStream antwort) throws IOException {
        byte[] inhalt = new byte[antwort.readInt()];
        antwort.readFully(inhalt);
        return inhalt;
    }

    private <T> T frage(Path datei, String name, Aufgabe aufgabe, int seite, int drehung, Antwort<T> form)
            throws IOException, InterruptedException {
        return frage(datei, name, aufgabe, seite, drehung, Zusatz.KEINER, form);
    }

    private <T> T frage(
            Path datei, String name, Aufgabe aufgabe, int seite, int drehung, Zusatz zusatz, Antwort<T> form)
            throws IOException, InterruptedException {
        Prozess prozess = nimm();
        boolean gelungen = false;
        try {
            // In einem eigenen Thread, denn das Warten auf eine Antwort lässt sich nicht unterbrechen.
            Future<T> antwort =
                    gespraeche.submit(() -> prozess.frage(datei, name, aufgabe, seite, drehung, zusatz, form));
            T ergebnis = antwort.get(hoechstdauer.toMillis(), TimeUnit.MILLISECONDS);
            gelungen = true;
            return ergebnis;
        } catch (TimeoutException e) {
            throw new Abgebrochen("Das Lesen hat zu lange gedauert");
        } catch (ExecutionException e) {
            throw new Abgebrochen("Der Leseprozess ist beim Lesen beendet worden");
        } finally {
            if (gelungen) {
                gibZurueck(prozess);
            } else {
                prozess.beende();
            }
        }
    }

    @Override
    public void destroy() {
        aufseher.shutdownNow();
        synchronized (this) {
            beendet = true;
            freie.forEach(Prozess::beende);
            freie.clear();
        }
        gespraeche.shutdownNow();
    }

    private Prozess nimm() throws IOException {
        synchronized (this) {
            while (!freie.isEmpty()) {
                Prozess prozess = freie.pop();
                if (prozess.lebt()) {
                    return prozess;
                }
                prozess.beende();
            }
        }
        return new Prozess(programm);
    }

    private synchronized void gibZurueck(Prozess prozess) {
        if (beendet || prozess.gelesen >= DATEIEN_JE_PROZESS) {
            prozess.beende();
        } else {
            prozess.freiSeit = System.nanoTime();
            freie.push(prozess);
        }
    }

    private synchronized void beendeUntaetige() {
        freie.removeIf(prozess -> {
            boolean untaetig = System.nanoTime() - prozess.freiSeit > LEERLAUF.toNanos();
            if (untaetig) {
                prozess.beende();
            }
            return untaetig;
        });
    }

    private static final class Prozess {

        private final Path ordner;
        private final Process prozess;
        private final DataOutputStream anfrage;
        private final DataInputStream antwort;
        private int gelesen;
        private long freiSeit;

        Prozess(Class<?> programm) throws IOException {
            // Bibliotheken legen hier Zwischendateien ab. Nach einem Abbruch räumt sie sonst niemand weg.
            ordner = Files.createTempDirectory("wuehlmaus-lesen");
            ProcessBuilder start = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Xmx512m",
                    "-XX:+UseSerialGC",
                    "-XX:+ExitOnOutOfMemoryError",
                    "-Djava.awt.headless=true",
                    "-Djava.io.tmpdir=" + ordner,
                    "-Dpdfbox.fontcache=" + ordner,
                    "-cp",
                    System.getProperty("java.class.path"),
                    programm.getName());
            // Das Passwort der Datenbank steht in der Umgebung und geht den Prozess nichts an.
            Map<String, String> umgebung = start.environment();
            umgebung.keySet().removeIf(angabe -> !angabe.equalsIgnoreCase("SystemRoot")); // braucht Windows
            try {
                prozess = start.redirectError(ProcessBuilder.Redirect.DISCARD).start();
            } catch (IOException e) {
                FileSystemUtils.deleteRecursively(ordner);
                throw e;
            }
            anfrage = new DataOutputStream(prozess.getOutputStream());
            antwort = new DataInputStream(new BufferedInputStream(prozess.getInputStream()));
        }

        boolean lebt() {
            return prozess.isAlive();
        }

        <T> T frage(Path datei, String name, Aufgabe aufgabe, int seite, int drehung, Zusatz zusatz, Antwort<T> form)
                throws IOException {
            anfrage.writeUTF(datei.toAbsolutePath().toString());
            anfrage.writeUTF(name);
            anfrage.writeByte(aufgabe.ordinal());
            anfrage.writeInt(seite);
            anfrage.writeInt(drehung);
            zusatz.schreibe(anfrage);
            anfrage.flush();
            gelesen++;
            return form.lies(antwort);
        }

        void beende() {
            // Die Texterkennung läuft als eigenes Programm darunter und bliebe sonst übrig.
            prozess.descendants().forEach(ProcessHandle::destroyForcibly);
            prozess.destroyForcibly();
            // Erst danach legt er nichts mehr in seinen Ordner.
            prozess.onExit().thenRun(() -> {
                try {
                    FileSystemUtils.deleteRecursively(ordner);
                } catch (IOException e) {
                    // Liegt im Ordner für Zwischendateien, den das System selbst aufräumt.
                }
            });
        }
    }
}
