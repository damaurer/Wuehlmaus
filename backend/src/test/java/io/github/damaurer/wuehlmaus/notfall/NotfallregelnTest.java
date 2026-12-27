package io.github.damaurer.wuehlmaus.notfall;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.notfall.Notfallregeln.Merkmale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class NotfallregelnTest {

    @ParameterizedTest
    @CsvSource({
        "Vorsorgevollmacht für Erika,,VOLLMACHTEN sicher",
        "Kontovollmacht,Vertrag,VOLLMACHTEN sicher",
        "Patientenverfügung,Sonstiges,VOLLMACHTEN sicher",
        "Testament vom 3. Mai,,VOLLMACHTEN sicher",
        "Widerruf der Vollmacht,Brief,VOLLMACHTEN vielleicht",
        "Versicherungsschein Hausrat,Vertrag,VERSICHERUNGEN sicher",
        "Antrag auf einen Versicherungsschein,Brief,VERSICHERUNGEN vielleicht",
        "Depotauszug 2025,Bescheinigung,KONTEN sicher",
        "Geburtsurkunde Lina,Bescheinigung,WICHTIGES sicher",
        "Zulassungsbescheinigung Teil II,Bescheinigung,WICHTIGES sicher",
        "Rechnung für den Reisepass,Rechnung,",
        "Stromabrechnung,Brief,"
    })
    void urteiltNachDemTitel(String titel, String art, String erwartet) {
        assertThat(urteil(art, titel, "")).isEqualTo(erwartet);
    }

    @Test
    void imTextZaehltNurEineUeberschrift() {
        assertThat(urteil(null, "Scan 12", "Erika Beispiel\nVorsorgevollmacht\nHiermit bevollmächtige ich"))
                .isEqualTo("VOLLMACHTEN vielleicht");
        assertThat(urteil(
                        "Brief",
                        "Termin im Bürgerbüro",
                        "Guten Tag, bitte bringen Sie zu Ihrem Termin den Personalausweis und ein Foto mit."))
                .isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "WLAN-Passwort: Maus2026",
                "Passwort ist geheim!1",
                "Die PIN lautet 4711",
                "Kennwort = „a1b2c3“",
                "Online-Banking, pin:9876."
            })
    void erkenntHineingeschriebeneGeheimnisse(String text) {
        assertThat(Geheimnispruefung.enthaeltGeheimnis(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Passwörter: im Notizbuch, 2. Schublade von oben",
                "Das Passwort steht in Ordner 7",
                "Kennwort: im Tresor",
                "Die PIN kennt Lina, Telefon 0151 2345",
                "Passwortmanager auf dem Handy, das Hauptpasswort liegt beim Notar"
            })
    void einOrtIstKeinGeheimnis(String text) {
        assertThat(Geheimnispruefung.enthaeltGeheimnis(text)).isFalse();
    }

    private static String urteil(String art, String titel, String kopf) {
        return Notfallregeln.urteile(new Merkmale(art, null, null, titel, kopf))
                .map(urteil -> urteil.thema() + (urteil.sicher() ? " sicher" : " vielleicht"))
                .orElse(null);
    }
}
