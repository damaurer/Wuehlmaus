package io.github.damaurer.wuehlmaus.texte;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.mime.MediaType;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.jspecify.annotations.Nullable;

/** Erkennt Formulare und füllt Kopien davon. Läuft nur im {@link Leseprogramm}. */
final class Formularleser {

    static final String PDF = "application/pdf";

    /** Word-Dokumente und -Vorlagen, auch mit Makros. Die führt hier nichts aus. */
    static final List<String> WORD = List.of(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.template",
            "application/vnd.ms-word.document.macroenabled.12",
            "application/vnd.ms-word.template.macroenabled.12");

    private final AutoDetectParser formate = new AutoDetectParser();

    Formularleser() {
        Umwandler.melde();
    }

    /**
     * @param blaetter Seiten, auf denen nach Linien und Kästchen zu suchen ist, falls die Datei keine Felder hat
     * @return {@code null}, wenn es kein Formular ist
     */
    @Nullable
    Formularinhalt lies(Path datei, String name, List<Formularblatt> blaetter) {
        try {
            String format = format(datei, name);
            if (WORD.contains(format)) {
                return nurFormular(WordFormular.lies(datei));
            }
            boolean pdf = format.equals(PDF);
            Formularinhalt mitFeldern = pdf ? nurFormular(PdfFormular.lies(datei)) : null;
            return mitFeldern != null || blaetter.isEmpty() || !pdf && !istBild(format)
                    ? mitFeldern
                    : Papierformular.lies(datei, pdf, blaetter);
        } catch (Exception | StackOverflowError e) {
            return null;
        }
    }

    private static @Nullable Formularinhalt nurFormular(@Nullable Formularinhalt inhalt) {
        return inhalt != null && inhalt.istFormular() ? inhalt : null;
    }

    static boolean istBild(String format) {
        return format.startsWith("image/");
    }

    /**
     * @param drehungen fehlt, wenn die Datei selbst Felder hat
     * @return {@code null}, wenn es nicht geht
     */
    byte @Nullable [] fuelle(
            Path datei, String name, @Nullable List<Integer> drehungen, List<Formularinhalt.Feldeintrag> eintraege) {
        try {
            boolean pdf = format(datei, name).equals(PDF);
            if (drehungen != null) {
                return Papierformular.fuelle(datei, pdf, drehungen, eintraege);
            }
            return pdf ? PdfFormular.fuelle(datei, eintraege) : WordFormular.fuelle(datei, eintraege);
        } catch (Exception | StackOverflowError e) {
            return null;
        }
    }

    /** Eine Seite der gefüllten Kopie als JPEG, {@code null}, wenn es nicht geht. */
    byte @Nullable [] zeige(
            Path datei,
            String name,
            @Nullable List<Integer> drehungen,
            List<Formularinhalt.Feldeintrag> eintraege,
            int nr,
            int drehung) {
        try {
            boolean pdf = format(datei, name).equals(PDF);
            if (drehungen != null) {
                // Ein Foto liegt in der Kopie schon aufrecht.
                byte[] kopie = Papierformular.fuelle(datei, pdf, drehungen, eintraege);
                return kopie == null ? null : Seitenbild.zeigePdf(kopie, nr, pdf ? drehung : 0);
            }
            byte[] kopie = pdf ? PdfFormular.fuelle(datei, eintraege) : null;
            return kopie == null ? null : Seitenbild.zeigePdf(kopie, nr, drehung);
        } catch (Exception | StackOverflowError e) {
            return null;
        }
    }

    private String format(Path datei, String name) throws IOException {
        Metadata angaben = new Metadata();
        angaben.set(TikaCoreProperties.RESOURCE_NAME_KEY, name);
        try (TikaInputStream inhalt = TikaInputStream.get(datei, angaben)) {
            MediaType format = formate.getDetector().detect(inhalt, angaben, new ParseContext());
            return format.getBaseType().toString();
        }
    }
}
