package io.github.damaurer.wuehlmaus.betrieb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.damaurer.wuehlmaus.ablage.Dateiablage;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.betrieb.Geraetepruefung.Befund;
import io.github.damaurer.wuehlmaus.betrieb.Geraetepruefung.Ergebnis;
import io.github.damaurer.wuehlmaus.betrieb.Geraetepruefung.Punkt;
import io.github.damaurer.wuehlmaus.betrieb.Zugriffssperre.Abgelehnt;
import io.github.damaurer.wuehlmaus.betrieb.Zugriffssperre.Grund;
import io.github.damaurer.wuehlmaus.betrieb.Zugriffssperre.Stand;
import io.github.damaurer.wuehlmaus.einlesen.Bestandsueberwachung;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge;
import io.github.damaurer.wuehlmaus.zugaenge.Zugaenge.Abhilfe;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GeraetepruefungTest {

    private static final String NEU_STARTEN = "docker compose restart backend";

    private final Dateiablage ablage = mock();
    private final Bestandsueberwachung bestand = mock();
    private final Zugaenge zugaenge = mock();
    private final Zugriffssperre sperre = mock();

    @BeforeEach
    void allesInOrdnung() {
        when(ablage.hinweis()).thenReturn(Optional.empty());
        when(bestand.hinweis()).thenReturn(Optional.empty());
        when(zugaenge.hinweis()).thenReturn(Optional.empty());
        when(sperre.stand()).thenReturn(Optional.empty());
    }

    @Test
    void ohneAngabenGehtAllesUndDieVorschlaegeSindFreiwillig() {
        Geraetepruefung pruefung = pruefung("", "", "");
        assertThat(pruefung.erledigt()).isTrue();
        assertThat(befund(pruefung, Punkt.ABLAGE))
                .returns(Ergebnis.GUT, Befund::ergebnis)
                .returns("WUEHLMAUS_ABLAGE=/mnt/nas/wuehlmaus", Befund::zeile);
        assertThat(befund(pruefung, Punkt.BESTAND))
                .returns(Ergebnis.FREIWILLIG, Befund::ergebnis)
                .returns("WUEHLMAUS_BESTAND=/mnt/nas/dokumente", Befund::zeile);
        assertThat(befund(pruefung, Punkt.VERSCHLUESSELUNG).ergebnis()).isEqualTo(Ergebnis.FREIWILLIG);
        assertThat(pruefung.befunde(true).getLast().ergebnis()).isEqualTo(Ergebnis.GUT);
        // Auch der Name eines Volumes ist kein Ordner.
        assertThat(befund(pruefung("ablage", "", ""), Punkt.ABLAGE).text().schluessel())
                .isEqualTo("geraetepruefung.ablageVolume");
    }

    @Test
    void nenntZeileUndBefehlFuerDenEigenenOrdner() {
        when(ablage.hinweis()).thenReturn(Optional.of(Text.von("ablage.keineRechte")));
        Geraetepruefung pruefung = pruefung("/mnt/nas/Omas Ordner", "", "");
        assertThat(pruefung.erledigt()).isFalse();
        assertThat(befund(pruefung, Punkt.ABLAGE))
                .returns(Ergebnis.FEHLT, Befund::ergebnis)
                .returns("WUEHLMAUS_ABLAGE=/mnt/nas/Omas Ordner", Befund::zeile)
                .returns(List.of("sudo chown 10001 '/mnt/nas/Omas Ordner'"), Befund::befehle);
    }

    @Test
    void dasOffeneArchivIstEinEigenerPunkt() {
        assertThat(befund(pruefung("", "", ""), Punkt.ARCHIV))
                .returns(Ergebnis.FREIWILLIG, Befund::ergebnis)
                .returns("WUEHLMAUS_ARCHIV=/mnt/nas/archiv", Befund::zeile);
        Geraetepruefung pruefung = mitArchiv("/mnt/nas/intern", "/mnt/nas/archiv", "", "");
        assertThat(befund(pruefung, Punkt.ARCHIV).ergebnis()).isEqualTo(Ergebnis.GUT);

        when(ablage.hinweis()).thenReturn(Optional.of(Text.von("ablage.archivKeineRechte")));
        assertThat(pruefung.erledigt()).isFalse();
        assertThat(befund(pruefung, Punkt.ABLAGE).ergebnis()).isEqualTo(Ergebnis.GUT);
        assertThat(befund(pruefung, Punkt.ARCHIV))
                .returns(Ergebnis.FEHLT, Befund::ergebnis)
                .returns(List.of("sudo chown 10001 /mnt/nas/archiv"), Befund::befehle);
    }

    @Test
    void ordnerNamenKommenNichtAusDenAnfuehrungszeichen() {
        when(ablage.hinweis()).thenReturn(Optional.of(Text.von("ablage.keineRechte")));
        assertThat(befund(pruefung("/mnt/a'; rm -rf $HOME", "", ""), Punkt.ABLAGE)
                        .befehle())
                .containsExactly("sudo chown 10001 '/mnt/a'\\''; rm -rf $HOME'");
    }

    @Test
    void erklaertEinenUnlesbarenOderLeerenBestand() {
        Geraetepruefung pruefung = pruefung("", "/mnt/alt", "");
        assertThat(befund(pruefung, Punkt.BESTAND).ergebnis()).isEqualTo(Ergebnis.GUT);

        when(bestand.hinweis()).thenReturn(Optional.of(Text.von("bestand.nichtLesbar")));
        assertThat(pruefung.erledigt()).isFalse();
        assertThat(befund(pruefung, Punkt.BESTAND).befehle()).containsExactly("sudo setfacl -R -m u:10001:rX /mnt/alt");

        when(bestand.hinweis()).thenReturn(Optional.of(Text.von("bestand.leer")));
        assertThat(befund(pruefung, Punkt.BESTAND))
                .returns("WUEHLMAUS_BESTAND=/mnt/alt", Befund::zeile)
                .returns(List.of("docker compose up --detach --wait", NEU_STARTEN), Befund::befehle);
    }

    @Test
    void einNeuerHauptschluesselWirdNurVorgeschlagenWennKeinerErsetztWird() {
        when(zugaenge.hinweis()).thenReturn(Optional.of(Text.von("zugang.hauptschluesselFehlt")));
        when(zugaenge.abhilfe()).thenReturn(Abhilfe.ANLEGEN);
        assertThat(befund(pruefung("", "", ""), Punkt.HAUPTSCHLUESSEL).befehle())
                .containsExactly(
                        "(set -C; umask 077; echo \"1:$(openssl rand -base64 32)\" > schluessel/hauptschluessel)",
                        "sudo chown 10001 schluessel/hauptschluessel",
                        NEU_STARTEN);
        assertThat(befund(pruefung("", "", "/mnt/geheim/"), Punkt.HAUPTSCHLUESSEL)
                        .befehle())
                .contains("sudo chown 10001 /mnt/geheim/hauptschluessel");

        when(zugaenge.abhilfe()).thenReturn(Abhilfe.RECHTE);
        assertThat(befund(pruefung("", "", ""), Punkt.HAUPTSCHLUESSEL).befehle())
                .containsExactly("sudo chown 10001 schluessel/hauptschluessel", NEU_STARTEN);

        when(zugaenge.abhilfe()).thenReturn(Abhilfe.VON_HAND);
        assertThat(befund(pruefung("", "", ""), Punkt.HAUPTSCHLUESSEL).befehle())
                .isEmpty();
    }

    @Test
    void sagtWerHineinkommtUndWasDaranNichtStimmt() {
        assertThat(zugriff(null)).returns(Ergebnis.FREIWILLIG, Befund::ergebnis);
        assertThat(zugriff(new Stand(Map.of(), false, List.of())))
                .returns(Ergebnis.GUT, Befund::ergebnis)
                .returns(Text.von("geraetepruefung.zugriff"), Befund::text);
        Abgelehnt abgelehnt = new Abgelehnt(3, Instant.EPOCH);
        assertThat(zugriff(new Stand(Map.of(Grund.VERDECKT, abgelehnt, Grund.NAME, abgelehnt), false, List.of()))
                        .text()
                        .toString())
                .contains("zugriffVerdeckt", "zugriffName");
        assertThat(zugriff(new Stand(Map.of(), true, List.of())))
                .returns(Ergebnis.FREIWILLIG, Befund::ergebnis)
                .returns(Text.von("geraetepruefung.zugriffDocker"), Befund::text);
        assertThat(zugriff(new Stand(Map.of(), true, List.of("192.168.0/16", "*"))))
                .returns(Ergebnis.FEHLT, Befund::ergebnis)
                .returns(Text.von("geraetepruefung.zugriffUngueltig", "angaben", "192.168.0/16, *"), Befund::text);
    }

    private Befund zugriff(@Nullable Stand stand) {
        when(sperre.stand()).thenReturn(Optional.ofNullable(stand));
        return befund(pruefung("", "", ""), Punkt.ZUGRIFF);
    }

    private Geraetepruefung pruefung(String ablageOrdner, String bestandOrdner, String schluesselOrdner) {
        return mitArchiv(ablageOrdner, "", bestandOrdner, schluesselOrdner);
    }

    private Geraetepruefung mitArchiv(
            String ablageOrdner, String archivOrdner, String bestandOrdner, String schluesselOrdner) {
        return new Geraetepruefung(
                ablage, bestand, zugaenge, sperre, ablageOrdner, archivOrdner, bestandOrdner, schluesselOrdner);
    }

    private static Befund befund(Geraetepruefung pruefung, Punkt punkt) {
        return pruefung.befunde(false).stream()
                .filter(befund -> befund.punkt() == punkt)
                .findFirst()
                .orElseThrow();
    }
}
