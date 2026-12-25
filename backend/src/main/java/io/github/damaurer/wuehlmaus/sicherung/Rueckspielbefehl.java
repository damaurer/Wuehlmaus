package io.github.damaurer.wuehlmaus.sicherung;

import io.github.damaurer.wuehlmaus.ablage.Ablage;
import io.github.damaurer.wuehlmaus.ablage.AblageNichtErreichbar;
import io.github.damaurer.wuehlmaus.ablage.Ablagewiederherstellung;
import io.github.damaurer.wuehlmaus.ablage.Bereiche;
import io.github.damaurer.wuehlmaus.datenbank.Geraetebefehl;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungslauf.Lesefehler;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungslauf.Quelle;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsspeicher.Datei;
import io.github.damaurer.wuehlmaus.sicherung.Sicherungsspeicher.Verzeichnis;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.flywaydb.core.api.FlywayException;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Befehl am Gerät: spielt eine Sicherung auf ein leeres System zurück und prüft danach, ob alles da ist.
 *
 * <p>Er läuft anstelle des Backends, nicht daneben. Bis zum letzten Schritt bleibt die Datenbank des Systems leer, bei
 * jedem Abbruch lässt er sich deshalb einfach wiederholen.
 */
public final class Rueckspielbefehl {

    /** So heißt er in der Befehlszeile. */
    public static final String NAME = "sicherung-zurueckspielen";

    private static final DateTimeFormatter ZEITPUNKT =
            DateTimeFormatter.ofPattern("EE dd.MM.uuuu, HH:mm 'Uhr'", Locale.GERMANY);
    private static final Duration MELDE_ALLE = Duration.ofSeconds(10);
    private static final int HOECHSTENS_PFADE = 20;

    private record Angebot(Instant zeit, Sicherungsspeicher speicher) {}

    private final Environment angaben;
    private final ZoneId zeitzone;
    private Instant gemeldet = Instant.now();

    private Rueckspielbefehl(Environment angaben) {
        this.angaben = angaben;
        this.zeitzone = ZoneId.of(angaben.getRequiredProperty("wuehlmaus.zeitzone"));
    }

    /** @return ob alles aus der Sicherung wieder da ist */
    public static boolean fuehreAus() throws IOException {
        return Geraetebefehl.mitAngaben(angaben -> new Rueckspielbefehl(angaben).frageUndSpieleZurueck());
    }

    private boolean frageUndSpieleZurueck() throws IOException {
        try {
            List<Angebot> angebote = sucheSicherungen();
            Angebot gewaehlt = frage(angebote);
            if (gewaehlt == null) {
                System.out.println("Es ist nichts geändert.");
                return false;
            }
            return spieleZurueck(gewaehlt);
        } catch (Rueckspielfehler e) {
            System.err.println(e.getMessage());
        } catch (Lesefehler e) {
            System.err.println(
                    "Diese Sicherung ist beschädigt oder nicht mehr erreichbar. Prüfe, ob der Ordner noch eingehängt ist,"
                            + " und nimm sonst eine andere.");
        } catch (Ablagewiederherstellung.GehoertAnderer e) {
            System.err.println(
                    "Im Ordner für die Dokumente liegen Dateien einer anderen Installation. Trage in der .env als"
                            + " WUEHLMAUS_ABLAGE einen leeren Ordner ein.");
        } catch (AblageNichtErreichbar e) {
            System.err.println(
                    "Der Ordner für die Dokumente fehlt, oder die Wühlmaus darf ihn nicht beschreiben. Unter Linux hilft"
                            + " \"sudo chown 10001\" mit dem Ordner dahinter.");
        } catch (SQLException | DataAccessException | TransactionException | FlywayException e) {
            System.err.println(
                    "Die Datenbank antwortet nicht wie erwartet. Prüfe mit \"docker compose ps\", ob sie läuft.\n"
                            + e.getMessage());
        } catch (IOException e) {
            System.err.println("Beim Lesen oder Schreiben ist etwas schiefgegangen: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        System.err.println("Es ist nichts zurückgespielt. Schon kopierte Dateien bleiben liegen und stören nicht.");
        return false;
    }

    private List<Angebot> sucheSicherungen() throws IOException, Rueckspielfehler {
        String ordner = angaben.getRequiredProperty("wuehlmaus.sicherung.ordner");
        if (ordner.isBlank()) {
            throw new Rueckspielfehler(
                    "Trage in der .env als WUEHLMAUS_SICHERUNG den Ordner ein, in dem die Sicherungen liegen.");
        }
        Path wurzel = Path.of(ordner);
        if (!Files.isReadable(wurzel)) {
            throw new Rueckspielfehler("Der Ordner mit den Sicherungen fehlt, oder die Wühlmaus darf ihn nicht lesen.");
        }
        List<SecretKey> schluessel = Zugaenge.ableitungen(
                Path.of(angaben.getRequiredProperty("wuehlmaus.hauptschluessel")), Sicherungslauf.SCHLUESSELZWECK);
        if (schluessel.isEmpty()) {
            throw new Rueckspielfehler("""
                    Der Hauptschlüssel fehlt oder ist unbrauchbar. Lege deine Kopie als schluessel/hauptschluessel ab, mit der
                    Nummer und dem Doppelpunkt am Anfang. Die Kennung 10001 muss die Datei lesen dürfen.
                    Ein neu erzeugter Schlüssel hilft nicht, mit ihm lässt sich keine Sicherung lesen.""");
        }
        JsonMapper json = JsonMapper.builder().build();
        List<Angebot> angebote = new ArrayList<>();
        int alle = 0;
        for (SecretKey einer : schluessel) {
            Sicherungsspeicher speicher = new Sicherungsspeicher(wurzel, new Chiffre(einer), json);
            alle = speicher.zeiten().size();
            speicher.lesbareZeiten().forEach(zeit -> angebote.add(new Angebot(zeit, speicher)));
        }
        if (alle == 0) {
            throw new Rueckspielfehler(
                    "Im Ordner für die Sicherung liegt keine. Prüfe, ob die Freigabe oder Festplatte eingehängt ist.");
        }
        if (angebote.isEmpty()) {
            throw new Rueckspielfehler("""
                    Keine der Sicherungen lässt sich mit diesem Hauptschlüssel lesen. Nimm die Kopie des Schlüssels, der beim
                    Sichern galt.""");
        }
        angebote.sort(Comparator.comparing(Angebot::zeit).reversed());
        System.out.println("Sicherungen, die neueste zuerst:");
        for (int i = 0; i < angebote.size(); i++) {
            System.out.printf("  %2d  %s%n", i + 1, zeitpunkt(angebote.get(i)));
        }
        if (angebote.size() < alle) {
            System.out.printf(
                    "Weitere %d brauchen einen anderen Hauptschlüssel, vermutlich einen früheren.%n",
                    alle - angebote.size());
        }
        return angebote;
    }

    private static @Nullable Angebot frage(List<Angebot> angebote) throws IOException {
        System.out.print("Nummer der Sicherung, zum Abbrechen nur die Eingabetaste: ");
        System.out.flush();
        String zeile = new BufferedReader(new InputStreamReader(
                        System.in, Charset.forName(System.getProperty("stdin.encoding", "UTF-8"))))
                .readLine();
        System.out.println();
        for (int i = 0; zeile != null && i < angebote.size(); i++) {
            if (zeile.strip().equals(String.valueOf(i + 1))) {
                return angebote.get(i);
            }
        }
        return null;
    }

    private boolean spieleZurueck(Angebot gewaehlt)
            throws IOException, InterruptedException, SQLException, Rueckspielfehler {
        Instant beginn = Instant.now();
        Verzeichnis verzeichnis;
        try {
            verzeichnis = gewaehlt.speicher().liesVerzeichnis(gewaehlt.zeit());
        } catch (IOException e) {
            throw new Lesefehler(e);
        }
        if (verzeichnis.fassung() != Sicherungsspeicher.FASSUNG) {
            throw new Rueckspielfehler(
                    "Diese Sicherung hat ein neueres Format. Hole dir eine neuere Version der Wühlmaus.");
        }
        try (var datenbank =
                new Rueckspieldatenbank(ziel(), angaben.getRequiredProperty("wuehlmaus.sicherung.pg-restore"))) {
            datenbank.bereiteVor();
            System.out.println("Spiele die Datenbank ein.");
            try (InputStream abzug = oeffneDatenbank(gewaehlt)) {
                datenbank.spieleEin(abzug);
            }
            pruefeDatenbank(datenbank, verzeichnis);

            Set<String> fehlende = new HashSet<>(verzeichnis.fehlende());
            Rueckspieldateien.Ergebnis dateien =
                    spieleDateienZurueck(gewaehlt.speicher(), verzeichnis, datenbank, fehlende);
            datenbank.vermerkeSicherung(verzeichnis, ZonedDateTime.now(zeitzone));
            long dokumente = datenbank.dokumente();
            datenbank.uebernimm();
            return berichte(
                    gewaehlt, verzeichnis, dokumente, dateien, fehlende, Duration.between(beginn, Instant.now()));
        }
    }

    private static void pruefeDatenbank(Rueckspieldatenbank datenbank, Verzeichnis verzeichnis)
            throws Rueckspielfehler {
        System.out.println("Prüfe Zeilen und Rechte.");
        Map<String, Long> zeilen = verzeichnis.zeilen();
        if (zeilen != null) {
            Set<String> andere = datenbank.andereZeilenzahl(zeilen);
            if (!andere.isEmpty()) {
                throw new Rueckspielfehler("In diesen Tabellen fehlen Zeilen oder sind zu viele: "
                        + String.join(", ", andere) + ". Nimm eine andere Sicherung.");
            }
        }
        datenbank.bringeAufStand();
        Set<String> andere = datenbank.andereRechte();
        if (!andere.isEmpty()) {
            throw new Rueckspielfehler("Hier weichen die Rechte von denen einer neuen Installation ab: "
                    + String.join(", ", andere)
                    + ". Beschränkte Dokumente wären vielleicht für andere sichtbar.");
        }
    }

    /** @param fehlende bekommt dazu, was die Datenbank nennt und das Verzeichnis nicht */
    private Rueckspieldateien.Ergebnis spieleDateienZurueck(
            Sicherungsspeicher speicher, Verzeichnis verzeichnis, Rueckspieldatenbank datenbank, Set<String> fehlende)
            throws IOException, Rueckspielfehler {
        Map<String, Long> bekannte = datenbank.dateien();
        fehlende.addAll(bekannte.keySet());
        verzeichnis.dateien().stream().map(Datei::pfad).forEach(fehlende::remove);

        UUID kennung = datenbank.ablage().orElse(null);
        if (kennung == null) {
            return new Rueckspieldateien.Ergebnis(0, List.of());
        }
        Path ordner = Path.of(angaben.getRequiredProperty("wuehlmaus.ablage"));
        String archiv = angaben.getRequiredProperty("wuehlmaus.archiv.ordner");
        Path archivordner = archiv.isBlank() ? null : Path.of(archiv);
        Ablage ablage = Ablagewiederherstellung.oeffne(ordner, archivordner, kennung);
        Rueckspieldateien dateien = new Rueckspieldateien(speicher, verzeichnis, ablage);
        List<String> andere = dateien.vergleiche();
        if (!andere.isEmpty()) {
            zeige(andere);
            throw new Rueckspielfehler(
                    "Unter diesen Namen liegt im Ordner für die Dokumente schon etwas anderes. Die Wühlmaus überschreibt nichts."
                            + " Verschiebe es an einen anderen Ort, oder nimm als WUEHLMAUS_ABLAGE einen leeren Ordner.");
        }
        Map<FileStore, Long> noetig = new HashMap<>();
        for (Map.Entry<String, Long> datei : bekannte.entrySet()) {
            if (!fehlende.contains(datei.getKey()) && !dateien.schonDa(datei.getKey())) {
                boolean insArchiv = archivordner != null && datei.getKey().startsWith(Bereiche.OFFEN + "/");
                noetig.merge(Files.getFileStore(insArchiv ? archivordner : ordner), datei.getValue(), Long::sum);
            }
        }
        for (Map.Entry<FileStore, Long> speicherort : noetig.entrySet()) {
            long frei = speicherort.getKey().getUsableSpace();
            // Manche Freigaben kennen den freien Platz nicht und melden 0.
            if (frei > 0 && speicherort.getValue() > frei) {
                throw new Rueckspielfehler(String.format(
                        Locale.GERMANY,
                        "Im Ordner für die Dokumente ist zu wenig Platz: %,d MB sind frei, nötig sind %,d MB.",
                        frei / 1_000_000,
                        speicherort.getValue() / 1_000_000 + 1));
            }
        }
        int alle = verzeichnis.dateien().size();
        System.out.printf(Locale.GERMANY, "Kopiere und prüfe die Dateien: %,d%n", alle);
        gemeldet = Instant.now();
        return dateien.schreibe(erledigt -> {
            if (Duration.between(gemeldet, Instant.now()).compareTo(MELDE_ALLE) > 0) {
                gemeldet = Instant.now();
                System.out.printf(Locale.GERMANY, "  %,d von %,d%n", erledigt, alle);
            }
        });
    }

    private boolean berichte(
            Angebot gewaehlt,
            Verzeichnis verzeichnis,
            long dokumente,
            Rueckspieldateien.Ergebnis dateien,
            Set<String> fehlende,
            Duration dauer) {
        System.out.println();
        System.out.printf("Zurückgespielt ist die Sicherung vom %s.%n", zeitpunkt(gewaehlt));
        System.out.printf(Locale.GERMANY, "  Dokumente:  %,d%n", dokumente);
        System.out.println(
                verzeichnis.zeilen() == null
                        ? "  Datenbank:  eingespielt. Zum Nachzählen fehlen in dieser älteren Sicherung die Angaben"
                        : "  Datenbank:  jede Tabelle hat so viele Zeilen wie beim Sichern");
        System.out.println("  Rechte:     wie bei einer neuen Installation");
        System.out.printf(Locale.GERMANY, "  Dateien:    %,d mit richtiger Prüfsumme%n", dateien.stimmen());
        System.out.printf("  Dauer:      %d min %d s%n", dauer.toMinutes(), dauer.toSecondsPart());
        if (!fehlende.isEmpty()) {
            System.out.println();
            System.out.printf(Locale.GERMANY, "Schon beim Sichern fehlten Dateien: %,d%n", fehlende.size());
            zeige(fehlende.stream().sorted().toList());
        }
        if (!dateien.beschaedigte().isEmpty()) {
            System.out.println();
            System.out.printf(
                    Locale.GERMANY,
                    "In der Sicherung beschädigt und deshalb nicht oder falsch zurückgespielt: %,d%n",
                    dateien.beschaedigte().size());
            zeige(dateien.beschaedigte());
        }
        System.out.println();
        System.out.println("Starte jetzt die Wühlmaus: docker compose up --detach --wait");
        System.out.println("Es gelten die Konten und Passwörter von damals.");
        return dateien.beschaedigte().isEmpty();
    }

    private Datenbankzugang ziel() {
        return Datenbankzugang.aus(
                angaben.getRequiredProperty("spring.datasource.url"),
                angaben.getRequiredProperty("spring.datasource.username"),
                angaben.getRequiredProperty("spring.datasource.password"));
    }

    private static InputStream oeffneDatenbank(Angebot gewaehlt) throws Lesefehler {
        try {
            return new Quelle(gewaehlt.speicher().liesDatenbank(gewaehlt.zeit()));
        } catch (IOException e) {
            throw new Lesefehler(e);
        }
    }

    private String zeitpunkt(Angebot angebot) {
        return ZEITPUNKT.format(angebot.zeit().atZone(zeitzone));
    }

    private static void zeige(List<String> pfade) {
        pfade.stream().limit(HOECHSTENS_PFADE).forEach(pfad -> System.out.println("  " + pfad));
        if (pfade.size() > HOECHSTENS_PFADE) {
            System.out.printf(Locale.GERMANY, "  und %,d weitere%n", pfade.size() - HOECHSTENS_PFADE);
        }
    }
}
