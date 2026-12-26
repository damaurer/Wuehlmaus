package io.github.damaurer.wuehlmaus.postfaecher;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Verschluesselung;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AnbieterTest {

    @ParameterizedTest
    @CsvSource(textBlock = """
            erika@gmx.de,       mail.gmx.net,            465, TLS,      erika@gmx.de
            Erika@WEB.DE,       smtp.web.de,             465, TLS,      Erika
            erika@gmail.com,    smtp.gmail.com,          465, TLS,      erika@gmail.com
            erika@t-online.de,  securesmtp.t-online.de,  465, TLS,      erika@t-online.de
            erika@icloud.com,   smtp.mail.me.com,        587, STARTTLS, erika@icloud.com
            """)
    void derServerZumVerschickenErgibtSichAusDerAdresse(
            String adresse, String rechner, int port, Verschluesselung verschluesselung, String benutzer) {
        assertThat(Anbieter.sendeserver(adresse))
                .contains(new Anbieter.Server(rechner, port, verschluesselung, benutzer));
    }
}
