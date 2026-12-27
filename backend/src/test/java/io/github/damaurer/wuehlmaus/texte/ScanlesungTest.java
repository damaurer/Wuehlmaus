package io.github.damaurer.wuehlmaus.texte;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.damaurer.wuehlmaus.ablage.Ablagepfad;
import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.auftraege.Auftraege;
import io.github.damaurer.wuehlmaus.auftraege.Auftrag;
import io.github.damaurer.wuehlmaus.dokumente.Originale;
import io.github.damaurer.wuehlmaus.dokumente.Originale.Original;
import io.github.damaurer.wuehlmaus.texte.Arbeitskopien.Arbeit;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.stubbing.OngoingStubbing;

/** Eine Seite, an der die Texterkennung scheitert, darf die übrigen nicht aufhalten. */
@ExtendWith(MitProgrammen.class)
class ScanlesungTest {

    private static final UUID DOKUMENT = UUID.randomUUID();
    private static final Pruefsumme INHALT = new Pruefsumme("ab".repeat(32));
    private static final Erkennung TEXT = new Erkennung("Text", 95, 0, List.of());

    private final Leseprozesse leseprozesse = mock();
    private final Texte texte = mock();
    private final Auftraege auftraege = mock();
    private final Arbeitskopien arbeitskopien = mock();
    private final Originale originale = mock();
    private final Scanlesung scanlesung =
            new Scanlesung(originale, arbeitskopien, leseprozesse, texte, mock(), auftraege);

    @BeforeEach
    void legeDreiSeitenBereit() throws Exception {
        when(texte.aktuell(DOKUMENT)).thenReturn(true);
        when(texte.wartendeSeiten(DOKUMENT)).thenReturn(List.of(2, 3, 5));
        when(originale.zu(DOKUMENT))
                .thenReturn(
                        List.of(new Original(UUID.randomUUID(), new Ablagepfad("a/scan.pdf"), INHALT, 1, true, null)));
        when(arbeitskopien.mit(any(), any(), any()))
                .thenAnswer(aufruf -> aufruf.getArgument(2, Arbeit.class).erledige(Path.of("kopie"), "scan.pdf"));
        for (int nr : List.of(2, 3, 5)) {
            seite(nr).thenReturn(TEXT);
        }
    }

    @Test
    void speichertAlleSeitenAufEinmal() throws Exception {
        fuehreAus(1);

        verify(texte).speichereErkannte(DOKUMENT, INHALT, Map.of(2, TEXT, 3, TEXT, 5, TEXT));
        verify(auftraege, never()).stelleEin(any());
    }

    @Test
    void brichtEineSpaetereSeiteAbBleibtDasBisherige() throws Exception {
        seite(3).thenThrow(new Leseprozesse.Abgebrochen("Absturz"));

        fuehreAus(1);

        verify(texte).speichereErkannte(DOKUMENT, INHALT, Map.of(2, TEXT));
        verify(auftraege).stelleEin(Scanlesung.fuer(DOKUMENT, false));
    }

    @Test
    void fragtJemandEtwasBleibenDieFertigenSeiten() throws Exception {
        seite(5).thenThrow(new InterruptedException());

        fuehreAus(1);

        verify(texte).speichereErkannte(DOKUMENT, INHALT, Map.of(2, TEXT, 3, TEXT));
        verify(auftraege).stelleEin(Scanlesung.fuer(DOKUMENT, false));
    }

    @Test
    void ohneFertigeSeiteMachtEsNurPlatz() throws Exception {
        seite(2).thenThrow(new InterruptedException());

        assertThatThrownBy(() -> fuehreAus(1)).isInstanceOf(InterruptedException.class);
        assertThat(scanlesung.machtPlatz()).isTrue();
    }

    @Test
    void brichtDieErsteSeiteZweimalAbGiltSieAlsUnlesbar() throws Exception {
        seite(2).thenThrow(new Leseprozesse.Abgebrochen("Absturz"));

        assertThatThrownBy(() -> fuehreAus(1)).isInstanceOf(Leseprozesse.Abgebrochen.class);
        fuehreAus(2);

        verify(texte).speichereErkannte(DOKUMENT, INHALT, Map.of(2, Erkennung.UNLESBAR, 3, TEXT, 5, TEXT));
    }

    @Test
    void ohneWartendeSeitenGibtEsNichtsZuTun() throws Exception {
        when(texte.wartendeSeiten(DOKUMENT)).thenReturn(List.of());

        fuehreAus(1);

        verify(arbeitskopien, never()).mit(any(), any(), any());
        assertThat(scanlesung.name()).isEqualTo("text_erkennen");
    }

    private OngoingStubbing<Erkennung> seite(int nr) throws Exception {
        return when(leseprozesse.erkenne(any(), anyString(), eq(nr)));
    }

    private void fuehreAus(int versuch) throws Exception {
        scanlesung
                .fuehreAus(new Auftrag(
                        UUID.randomUUID(), Scanlesung.NAME, Map.of("dokument", DOKUMENT.toString()), versuch))
                .speichere();
    }
}
