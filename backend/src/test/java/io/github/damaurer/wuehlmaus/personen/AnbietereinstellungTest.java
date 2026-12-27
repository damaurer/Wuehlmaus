package io.github.damaurer.wuehlmaus.personen;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.api.Text;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

class AnbietereinstellungTest {

    private final MockEnvironment umgebung = new MockEnvironment();

    AnbietereinstellungTest() {
        setze(Map.of(
                "adresse", "https://Keycloak.example:443/realms/haushalt/",
                "kennung", "wuehlmaus",
                "geheimnis", " erfunden ",
                "eigene-adresse", "http://wuehlmaus.example:80/"));
    }

    @Test
    void vollstaendigeAngabenGelten() {
        Anbietereinstellung einstellung = Anbietereinstellung.lies(umgebung).einstellung();

        assertThat(einstellung.adresse()).hasToString("https://keycloak.example/realms/haushalt");
        assertThat(einstellung.geheimnis()).isEqualTo("erfunden");
        assertThat(einstellung.name()).isEqualTo("keycloak.example");
        assertThat(einstellung.ruecksprung()).hasToString("http://wuehlmaus.example/api/anmeldung/anbieter/antwort");
        assertThat(einstellung.istEigene("wuehlmaus.example")).isTrue();
        assertThat(einstellung.istEigene("192.168.178.20:8080")).isFalse();
        assertThat(einstellung).asString().doesNotContain("erfunden");
    }

    @Test
    void ohneAngabenIstNichtsEingestelltUndNichtsFalsch() {
        for (Anbietereinstellung.Gelesen gelesen : new Anbietereinstellung.Gelesen[] {
            Anbietereinstellung.lies(new MockEnvironment()),
            Anbietereinstellung.lies(new MockEnvironment().withProperty("wuehlmaus.anbieter.name", "Keycloak"))
        }) {
            assertThat(gelesen.einstellung()).isNull();
            assertThat(gelesen.fehler()).isNull();
        }
    }

    @Test
    void fehlendeAngabenWerdenGenannt() {
        setze(Map.of("geheimnis", " ", "eigene-adresse", ""));

        Anbietereinstellung.Gelesen gelesen = Anbietereinstellung.lies(umgebung);

        assertThat(gelesen.einstellung()).isNull();
        assertThat(gelesen.fehler())
                .isEqualTo(
                        Text.von("anbieter.fehlt", "zeilen", "WUEHLMAUS_ANBIETER_GEHEIMNIS, WUEHLMAUS_EIGENE_ADRESSE"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "keycloak.example/realms/haushalt",
                "ftp://keycloak.example",
                "https://",
                "https://jemand@keycloak.example",
                "https://keycloak.example?x=y",
                "https://keycloak example"
            })
    void unbrauchbareAdressenFallenAuf(String adresse) {
        setze(Map.of("adresse", adresse));
        assertThat(Anbietereinstellung.lies(umgebung).fehler())
                .isEqualTo(Text.von("anbieter.ungueltig", "zeile", "WUEHLMAUS_ANBIETER_ADRESSE"));
    }

    @Test
    void dieEigeneAdresseHatKeinenPfad() {
        setze(Map.of("eigene-adresse", "http://nas:8080/wuehlmaus"));
        assertThat(Anbietereinstellung.lies(umgebung).fehler())
                .isEqualTo(Text.von("anbieter.ungueltig", "zeile", "WUEHLMAUS_EIGENE_ADRESSE"));
    }

    private void setze(Map<String, String> angaben) {
        angaben.forEach((name, wert) -> umgebung.setProperty("wuehlmaus.anbieter." + name, wert));
    }
}
