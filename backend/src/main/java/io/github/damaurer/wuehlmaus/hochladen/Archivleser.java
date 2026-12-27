package io.github.damaurer.wuehlmaus.hochladen;

import java.io.BufferedInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipMethod;
import org.jspecify.annotations.Nullable;

/**
 * Liest ein fremdes ZIP-Archiv der Reihe nach, ohne ihm zu trauen.
 *
 * <p>Es zählt nur, was wirklich herauskommt, nie was das Archiv über seine Größe behauptet. Das Verzeichnis am Ende
 * bleibt ungelesen: Es ganz in den Speicher zu laden, wäre schon ein Weg, ihn zu füllen. Und weil jede Stelle des
 * Archivs nur einmal gelesen wird, können sich darin auch keine Dateien überlappen.
 */
final class Archivleser {

    /** Das ganze Archiv lässt sich nicht verwenden. */
    static final class Unbrauchbar extends IOException {

        private final transient Ergebnis ergebnis;

        Unbrauchbar(Ergebnis ergebnis) {
            super("Archiv nicht verwendbar: " + ergebnis);
            this.ergebnis = ergebnis;
        }

        Ergebnis ergebnis() {
            return ergebnis;
        }
    }

    /** @param eintraege Dateien und Ordner zusammen */
    record Grenzen(long entpackt, int eintraege) {}

    /** @param groesste die größte Datei darin */
    record Umfang(int dateien, long entpackt, long groesste) {}

    @FunctionalInterface
    interface Besucher {
        /**
         * @param nr beginnt bei 1 und bleibt für dieselbe Datei immer gleich
         * @param pfad so, wie er im Archiv steht. Er kann überallhin zeigen und taugt nur zum Anzeigen
         * @param inhalt muss nicht zu Ende gelesen werden
         */
        void nimm(int nr, String pfad, InputStream inhalt) throws IOException, InterruptedException;
    }

    /** So benannten ältere Programme unter Windows ihre Dateien. */
    private static final Charset WINDOWS = Charset.forName("IBM850");

    private Archivleser() {}

    /** Entpackt alles einmal ins Leere. Erst danach steht fest, dass das Archiv heil und nicht zu groß ist. */
    static Umfang pruefe(Path archiv, Grenzen grenzen) throws IOException, InterruptedException {
        long[] groesste = {0};
        int[] dateien = {0};
        long entpackt = lies(archiv, grenzen, (nr, pfad, inhalt) -> {
            groesste[0] = Math.max(groesste[0], inhalt.transferTo(OutputStream.nullOutputStream()));
            dateien[0]++;
        });
        if (dateien[0] == 0) {
            throw new Unbrauchbar(Ergebnis.ARCHIV_UNLESBAR);
        }
        return new Umfang(dateien[0], entpackt, groesste[0]);
    }

    /** @return wie viele Byte herauskamen */
    static long lies(Path archiv, Grenzen grenzen, Besucher besucher) throws IOException, InterruptedException {
        long entpackt = 0;
        int nr = 0;
        try (ZipArchiveInputStream zip = new ZipArchiveInputStream(
                new BufferedInputStream(Files.newInputStream(archiv), 1 << 16), "UTF-8", true, false)) {
            Eintrag bisher = null;
            while (true) {
                ZipArchiveEntry naechster = naechster(zip);
                if (bisher != null) {
                    bisher.pruefe(); // Bei manchen Archiven steht die Prüfsumme erst hinter dem Inhalt.
                }
                if (naechster == null) {
                    return entpackt;
                }
                if (++nr > grenzen.eintraege()) {
                    throw new Unbrauchbar(Ergebnis.ARCHIV_ZU_GROSS);
                }
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }
                pruefeLesbar(zip, naechster);
                bisher = new Eintrag(zip, naechster, grenzen.entpackt() - entpackt);
                if (!naechster.isDirectory() && !naechster.isUnixSymlink()) {
                    besucher.nimm(nr, pfad(naechster), bisher);
                }
                bisher.transferTo(OutputStream.nullOutputStream());
                entpackt += bisher.gelesen;
            }
        }
    }

    private static @Nullable ZipArchiveEntry naechster(ZipArchiveInputStream zip) throws Unbrauchbar {
        try {
            return zip.getNextEntry();
        } catch (IOException | RuntimeException e) {
            throw new Unbrauchbar(Ergebnis.ARCHIV_UNLESBAR);
        }
    }

    private static void pruefeLesbar(ZipArchiveInputStream zip, ZipArchiveEntry eintrag) throws Unbrauchbar {
        if (eintrag.getGeneralPurposeBit().usesEncryption()) {
            throw new Unbrauchbar(Ergebnis.ARCHIV_GESCHUETZT);
        }
        // Andere Verfahren nutzt kaum jemand, und manche davon brauchen viel Speicher.
        boolean bekannt = eintrag.getMethod() == ZipMethod.STORED.getCode()
                || eintrag.getMethod() == ZipMethod.DEFLATED.getCode()
                || eintrag.getMethod() == ZipMethod.ENHANCED_DEFLATED.getCode();
        if (!bekannt || !zip.canReadEntryData(eintrag)) {
            throw new Unbrauchbar(Ergebnis.ARCHIV_UNLESBAR);
        }
    }

    private static String pfad(ZipArchiveEntry eintrag) {
        byte[] roh = eintrag.getRawName();
        if (roh == null
                || eintrag.getNameSource() != ZipArchiveEntry.NameSource.NAME
                || eintrag.getGeneralPurposeBit().usesUTF8ForNames()) {
            return eintrag.getName();
        }
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .decode(ByteBuffer.wrap(roh))
                    .toString();
        } catch (CharacterCodingException e) {
            return new String(roh, WINDOWS);
        }
    }

    /** Der Inhalt einer Datei im Archiv. Hört auf, sobald insgesamt zu viel herauskommt. */
    private static final class Eintrag extends FilterInputStream {

        private final ZipArchiveEntry angaben;
        private final long hoechstens;
        private final CRC32 summe = new CRC32();
        private long gelesen;

        Eintrag(ZipArchiveInputStream zip, ZipArchiveEntry angaben, long hoechstens) {
            super(zip);
            this.angaben = angaben;
            this.hoechstens = hoechstens;
        }

        @Override
        public int read() throws IOException {
            byte[] eines = new byte[1];
            return read(eines, 0, 1) < 0 ? -1 : eines[0] & 0xff;
        }

        @Override
        public int read(byte[] ziel, int ab, int anzahl) throws IOException {
            int stueck;
            try {
                stueck = super.read(ziel, ab, anzahl);
            } catch (IOException | RuntimeException e) {
                throw new Unbrauchbar(Ergebnis.ARCHIV_UNLESBAR);
            }
            if (stueck > 0) {
                gelesen += stueck;
                summe.update(ziel, ab, stueck);
                if (gelesen > hoechstens) {
                    throw new Unbrauchbar(Ergebnis.ARCHIV_ZU_GROSS);
                }
            }
            return stueck;
        }

        @Override
        public long skip(long anzahl) throws IOException {
            return readNBytes((int) Math.min(anzahl, 1 << 16)).length;
        }

        @Override
        public boolean markSupported() {
            return false;
        }

        /** Das Archiv bleibt offen, danach kommt die nächste Datei. */
        @Override
        public void close() {}

        private void pruefe() throws Unbrauchbar {
            if (angaben.getCrc() >= 0 && angaben.getCrc() != summe.getValue()) {
                throw new Unbrauchbar(Ergebnis.ARCHIV_UNLESBAR);
            }
        }
    }
}
