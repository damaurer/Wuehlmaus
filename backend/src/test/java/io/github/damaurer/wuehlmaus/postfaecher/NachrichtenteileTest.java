package io.github.damaurer.wuehlmaus.postfaecher;

import static java.util.stream.Collectors.joining;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.damaurer.wuehlmaus.postfaecher.Abrufsprache.Anhang;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class NachrichtenteileTest {

    private static final String BILD = "A".repeat(12_000);

    @TempDir
    private Path ordner;

    @Test
    void waehltDieFassungZumLesenUndLaesstBeiwerkWeg() throws IOException {
        try (var teile = teile("""
                Subject: x
                MIME-Version: 1.0
                Content-Type: multipart/mixed; boundary=a

                --a
                Content-Type: multipart/related; boundary=b

                --b
                Content-Type: multipart/alternative; boundary=c

                --c
                Content-Type: text/plain; charset=iso-8859-1
                Content-Transfer-Encoding: quoted-printable

                Gr=FC=DFe
                --c
                Content-Type: text/html; charset=utf-8

                <p>Andere Fassung <img src="cid:logo"></p>
                --c--
                --b
                Content-Type: image/png; name=logo.png
                Content-ID: <logo>
                Content-Transfer-Encoding: base64

                %1$s
                --b--
                --a
                Content-Type: image/jpeg; name=foto.jpg
                Content-Disposition: attachment; filename=foto.jpg
                Content-Transfer-Encoding: base64

                %1$s
                --a
                Content-Type: image/gif; name=punkt.gif
                Content-Disposition: attachment

                x
                --a
                Content-Type: application/pdf

                %%PDF-1.4
                --a
                Content-Type: application/pdf; name="=?utf-8?q?Bestellung_f=C3=BCr_Erika.pdf?="
                Content-Disposition: attachment; filename*=utf-8''Bestellung%%20f%%C3%%BCr%%20Erika.pdf

                %%PDF-1.4
                --a
                Content-Type: application/zip; name=alles.zip
                Content-Disposition: attachment; filename=alles.zip

                PK
                --a
                Content-Type: application/pkcs7-signature; name=smime.p7s
                Content-Disposition: attachment; filename=smime.p7s

                x
                --a
                Content-Type: message/rfc822

                Subject: Weitergeleitet

                Innen
                --a--
                """.formatted(BILD))) {
            assertThat(teile.inhalt().text().strip()).isEqualTo("Grüße");
            assertThat(teile.inhalt().anhaenge())
                    .extracting(Anhang::name)
                    .containsExactly("foto.jpg", "Anhang.pdf", "Bestellung für Erika.pdf", "Anhang.eml");
            assertThat(teile.inhalt().ausgelassen()).isOne();
            assertThat(teile.oeffne(0).readAllBytes())
                    .isEqualTo(Base64.getDecoder().decode(BILD));
            assertThat(new String(teile.oeffne(3).readAllBytes(), StandardCharsets.UTF_8))
                    .contains("Subject: Weitergeleitet", "Innen");
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "\n\n",
                "Kein Kopf, nur Text",
                "Content-Type: multipart/mixed\n\nohne Grenze",
                "Content-Type: multipart/mixed; boundary=a\n\n--a\nContent-Type: ;;;\n\nx",
                "Content-Type: text/plain; charset=gibtsnicht\n\nHallo",
                "Content-Type: application/pdf; name=a.pdf\nContent-Transfer-Encoding: unfug\n\n%PDF",
                "Content-Type: message/rfc822\n\nContent-Type: message/rfc822\n\n"
            })
    void auchKaputtesHaeltNichtsAuf(String nachricht) throws IOException {
        try (var teile = teile(nachricht)) {
            for (int nr = 0; nr < teile.inhalt().anhaenge().size(); nr++) {
                teile.oeffne(nr).readAllBytes();
            }
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            List-Unsubscribe: <mailto:ab@example.com> | true
            List-Id: Neues <neues.example.com>        | true
            Precedence: Bulk                          | true
            Precedence: first-class                   | false
            Subject: List-Unsubscribe                 | false
            """)
    void newsletterVerratenSichAmKopf(String zeile, boolean newsletter) throws IOException {
        try (var teile = teile(zeile + "\n\nHallo")) {
            assertThat(teile.inhalt().newsletter()).isEqualTo(newsletter);
        }
    }

    /** Was hier steht, kommt später in die Kopfzeilen der Antwort. Unpassendes darf dort nicht landen. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", textBlock = """
            Message-ID: <a@b>                                | <a@b> |             | -
            Message-ID: a@b                                  | -     |             | -
            Message-ID: <a b@c>                              | -     |             | -
            Message-ID: <ä@c>                                | -     |             | -
            References: <1@a>%n <2@a>%nIn-Reply-To: <3@a>    | -     | <1@a> <2@a> | -
            References: <1@a> Bcc: x@example.com <2@a>       | -     | <1@a> <2@a> | -
            In-Reply-To: <3@a>                               | -     | <3@a>       | -
            In-Reply-To: <3@a> <4@a>                         | -     |             | -
            Reply-To: Amt <Antwort@Example.com>              | -     |             | antwort@example.com
            Reply-To: a@example.com, b@example.com           | -     |             | a@example.com
            Reply-To: unfug                                  | -     |             | -
            From: amt@example.com                            | -     |             | -
            """)
    void merktSichWasEineAntwortBraucht(
            String kopf, @Nullable String nachrichtId, @Nullable String verweise, @Nullable String adresse)
            throws IOException {
        try (var teile = teile(kopf.replace("%n", "\n") + "\n\nHallo")) {
            var angaben = teile.inhalt().antwortangaben();
            assertThat(angaben.nachrichtId()).isEqualTo(nachrichtId);
            assertThat(String.join(" ", angaben.verweise())).isEqualTo(verweise == null ? "" : verweise);
            assertThat(angaben.adresse()).isEqualTo(adresse);
        }
    }

    @Test
    void vonEinemLangenVerlaufBleibenDerAnfangUndDasEnde() throws IOException {
        String verlauf =
                IntStream.rangeClosed(1, 50).mapToObj(nr -> "<" + nr + "@a>").collect(joining("\n "));
        try (var teile = teile("References: " + verlauf + "\n\nHallo")) {
            assertThat(teile.inhalt().antwortangaben().verweise())
                    .hasSize(20)
                    .startsWith("<1@a>", "<32@a>")
                    .endsWith("<50@a>");
        }
    }

    @Test
    void zuTiefVerschachteltesBleibtAlsGanzesErhalten() throws IOException {
        var nachricht = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            nachricht.append("Content-Type: multipart/mixed; boundary=g%1$d\n\n--g%1$d\n".formatted(i));
        }
        try (var teile = teile(nachricht + "Content-Type: text/plain\n\nTief")) {
            assertThat(teile.inhalt().ausgelassen()).isPositive();
            assertThat(teile.inhalt().anhaenge()).isEmpty();
        }
    }

    @Test
    void angabenBleibenEineZeileAusGanzenZeichen() {
        assertThat(Nachrichtenteile.sauber("Rechnung\r\nBcc: x\u0000 \uD83D", 100))
                .isEqualTo("Rechnung Bcc: x ?");
        assertThat(Nachrichtenteile.sauber("ab\uD83D\uDE00", 3)).isEqualTo("ab");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Spam",
                "Spamverdacht",
                "Junk-E-Mail",
                "Unerwünscht",
                "Unbekannt",
                "Trash",
                "Papierkorb",
                "Gelöschte Elemente",
                "Deleted Messages",
                "Entwürfe",
                "Drafts"
            })
    void spamPapierkorbUndEntwuerfeBleibenUngelesen(String name) {
        assertThat(Postfachleser.ungelesen(name)).isTrue();
        assertThat(Postfachleser.ungelesen("Ordner", "\\HasNoChildren", "\\Junk"))
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"INBOX", "Rechnungen", "Gesendet", "Archiv", "Binnenschifffahrt", "Alle Nachrichten"})
    void alleAnderenOrdnerWerdenGelesen(String name) {
        assertThat(Postfachleser.ungelesen(name, "\\HasNoChildren")).isFalse();
    }

    private Nachrichtenteile teile(String nachricht) throws IOException {
        return Nachrichtenteile.aus(Files.write(
                ordner.resolve("n.eml"), nachricht.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8)));
    }
}
