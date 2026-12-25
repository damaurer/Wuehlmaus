package io.github.damaurer.wuehlmaus.ablage;

import io.github.damaurer.wuehlmaus.api.Text;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Der Ordner, unter dem die überwachten Ordner anderer Geräte und Programme eingehängt sind, etwa die
 * Fotosicherung. Die Wühlmaus liest darin nur, und nur in den Ordnern, die der Verwalter ausgewählt hat.
 */
@Component
public class Quellenordner {

    /**
     * Ordner, in denen die Wühlmaus selbst etwas ablegt. Liegen sie unter dem eingehängten, läse sie sonst ihr
     * eigenes Archiv noch einmal ein.
     */
    private static final List<String> EIGENE = List.of(OrdnerAblage.KENNZEICHEN, Ablagepfad.EIGENE + "sicherung");

    private final @Nullable Leser oberster;

    /** @param ordner leer, wenn keiner eingestellt ist */
    Quellenordner(@Value("${wuehlmaus.quellen.ordner}") String ordner) {
        oberster = ordner.isBlank()
                ? null
                : new Leser(Path.of(ordner).toAbsolutePath().normalize(), Ablagepfad.WURZEL);
    }

    public boolean eingestellt() {
        return oberster != null;
    }

    /**
     * Pfade darin beginnen beim ausgewählten Ordner.
     *
     * @return leer, wenn kein Ordner eingestellt ist
     */
    public Optional<Dateiquelle> quelle(Ablagepfad ordner) {
        return Optional.ofNullable(oberster).map(leser -> new Leser(leser.oben, ordner));
    }

    /** Warum sich ein ausgewählter Ordner nicht lesen lässt. Kann bei einer Freigabe lange dauern. */
    public Optional<Text> sucheProblem(Ablagepfad ordner) {
        if (oberster == null) {
            return Optional.of(Text.von("quellen.problem.nichtEingestellt"));
        }
        try {
            Leser leser = new Leser(oberster.oben, ordner);
            leser.pruefeErreichbar();
            return leser.gehoertDerWuehlmaus()
                    ? Optional.of(Text.von("quellen.problem.eigenerOrdner"))
                    : Optional.empty();
        } catch (IOException e) {
            return Optional.of(Text.von("quellen.problem.nichtLesbar"));
        }
    }

    /**
     * Zum Auswählen, nach Namen sortiert. Verstecktes und Eigenes der Wühlmaus fehlt.
     *
     * @throws AblageNichtErreichbar auch, wenn keiner eingestellt ist
     */
    public List<Ablagepfad> unterordner(Ablagepfad ordner) throws IOException {
        if (oberster == null) {
            throw new AblageNichtErreichbar("Es ist kein Ordner für Quellen eingestellt.");
        }
        try (Stream<Eintrag> inhalt = oberster.listeAuf(ordner)) {
            return inhalt.filter(Eintrag.Ordner.class::isInstance)
                    .map(Eintrag::pfad)
                    .filter(pfad -> !name(pfad).startsWith("."))
                    .filter(pfad -> !oberster.istEigener(pfad))
                    .sorted((a, b) -> name(a).compareToIgnoreCase(name(b)))
                    .toList();
        }
    }

    private static String name(Ablagepfad pfad) {
        return pfad.teile().getLast();
    }

    private static final class Leser extends Ordnerleser {

        private final Path oben;
        private final Ablagepfad ausgewaehlt;

        Leser(Path oben, Ablagepfad ausgewaehlt) {
            super(ausgewaehlt.istWurzel() ? oben : oben.resolve(ausgewaehlt.wert()));
            this.oben = oben;
            this.ausgewaehlt = ausgewaehlt;
        }

        /** Ordner der Wühlmaus selbst sind leer, auch wenn sie erst später dazugekommen sind. */
        @Override
        public Stream<Eintrag> listeAuf(Ablagepfad ordner) throws IOException {
            Stream<Eintrag> inhalt = super.listeAuf(ordner);
            if (istEigener(ordner)) {
                inhalt.close();
                return Stream.empty();
            }
            return inhalt;
        }

        boolean istEigener(Ablagepfad ordner) {
            Path pfad = ordner.istWurzel() ? wurzel : wurzel.resolve(ordner.wert());
            return istEigener(pfad);
        }

        private static boolean istEigener(Path ordner) {
            return EIGENE.stream().anyMatch(name -> Files.exists(ordner.resolve(name), LinkOption.NOFOLLOW_LINKS));
        }

        /** Auch, wenn erst ein Ordner darüber das Kennzeichen trägt. */
        boolean gehoertDerWuehlmaus() {
            for (Path pfad = wurzel; !pfad.equals(oben); pfad = pfad.getParent()) {
                if (istEigener(pfad)) {
                    return true;
                }
            }
            return istEigener(oben);
        }

        @Override
        void pruefeErreichbar() throws AblageNichtErreichbar {
            Path pfad = oben;
            boolean verweis = false;
            for (String teil : ausgewaehlt.teile()) {
                pfad = pfad.resolve(teil);
                verweis |= Files.isSymbolicLink(pfad);
            }
            if (verweis || !Files.isDirectory(wurzel)) {
                throw new AblageNichtErreichbar("Der überwachte Ordner ist nicht da.");
            }
            try (DirectoryStream<Path> inhalt = Files.newDirectoryStream(wurzel)) {
                inhalt.iterator().hasNext();
            } catch (IOException | DirectoryIteratorException e) {
                throw new AblageNichtErreichbar("Der überwachte Ordner lässt sich nicht lesen.");
            }
        }
    }
}
