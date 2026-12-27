package io.github.damaurer.wuehlmaus.texte;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ruft das Programm {@code tesseract} auf, das im Image steckt. Es arbeitet ganz ohne Netz. */
final class Tesseract implements Texterkennung {

    private static final String PROGRAMM = "tesseract";
    private static final String SPRACHE = "deu";

    /** Nimmt eine Spalte mit Text in wechselnder Größe an. So bleiben Zeilen von Tabellen zusammen. */
    private static final String SEITENAUFBAU = "4";

    /** So nennt Tesseract die Aufgabe, nur die Drehung zu bestimmen. */
    private static final String NUR_DREHUNG = "0";

    private static final Pattern DREHUNG = Pattern.compile("^Rotate: (90|180|270)$", Pattern.MULTILINE);

    private static final String EBENE_WORT = "5";
    private static final int SPALTEN = 12;

    /** Ob das Programm und das deutsche Sprachpaket da sind. */
    static boolean vorhanden() {
        try {
            Process prozess = new ProcessBuilder(PROGRAMM, "--list-langs")
                    .redirectErrorStream(true)
                    .start();
            prozess.getOutputStream().close();
            String ausgabe = new String(prozess.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return ausgabe.lines().anyMatch(SPRACHE::equals);
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public List<Wort> erkenne(Graubild bild) throws IOException {
        List<Wort> woerter = new ArrayList<>();
        String bisherigerAbsatz = "";
        String bisherigeZeile = "";
        int absatz = 0;
        int zeile = 0;
        for (String satz :
                rufeAuf(bild, "-l", SPRACHE, "--psm", SEITENAUFBAU, "tsv").split("\n")) {
            // Ebene, Seite, Block, Absatz, Zeile, Wort, links, oben, Breite, Höhe, Sicherheit, Text
            String[] felder = satz.split("\t", SPALTEN);
            if (felder.length < SPALTEN || !felder[0].equals(EBENE_WORT) || felder[11].isBlank()) {
                continue;
            }
            String dieserAbsatz = felder[2] + "/" + felder[3];
            String dieseZeile = dieserAbsatz + "/" + felder[4];
            absatz += dieserAbsatz.equals(bisherigerAbsatz) ? 0 : 1;
            zeile += dieseZeile.equals(bisherigeZeile) ? 0 : 1;
            bisherigerAbsatz = dieserAbsatz;
            bisherigeZeile = dieseZeile;
            int links = Integer.parseInt(felder[6]);
            int oben = Integer.parseInt(felder[7]);
            woerter.add(new Wort(
                    felder[11].strip(),
                    links,
                    oben,
                    links + Integer.parseInt(felder[8]),
                    oben + Integer.parseInt(felder[9]),
                    Math.clamp(Math.round(Float.parseFloat(felder[10])), 0, 100),
                    zeile,
                    absatz));
        }
        return woerter;
    }

    @Override
    public int vierteldrehungen(Graubild bild) {
        try {
            Matcher drehung = DREHUNG.matcher(rufeAuf(bild, "-l", "osd", "--psm", NUR_DREHUNG));
            return drehung.find() ? Integer.parseInt(drehung.group(1)) / 90 : 0;
        } catch (IOException e) {
            return 0; // Bei zu wenig Schrift gibt Tesseract auf.
        }
    }

    private static String rufeAuf(Graubild bild, String... angaben) throws IOException {
        List<String> befehl = new ArrayList<>(List.of(PROGRAMM, "stdin", "stdout", "--dpi", "300"));
        befehl.addAll(List.of(angaben));
        ProcessBuilder start = new ProcessBuilder(befehl).redirectError(ProcessBuilder.Redirect.DISCARD);
        // Mehr Kerne machen eine Seite kaum schneller und nehmen sie der übrigen Anwendung weg.
        start.environment().put("OMP_THREAD_LIMIT", "1");
        Process prozess = start.start();
        try {
            // Tesseract liest erst das ganze Bild und schreibt dann.
            try (OutputStream ziel = prozess.getOutputStream()) {
                ziel.write("P5\n%d %d\n255\n"
                        .formatted(bild.breite(), bild.hoehe())
                        .getBytes(StandardCharsets.US_ASCII));
                ziel.write(bild.punkte());
            }
            String ausgabe = new String(prozess.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (prozess.waitFor() != 0) {
                throw new IOException("Tesseract ist gescheitert");
            }
            return ausgabe;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } finally {
            prozess.destroyForcibly();
        }
    }
}
