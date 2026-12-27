package io.github.damaurer.wuehlmaus.zahlungen;

import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.fakten.Faktart;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft;
import io.github.damaurer.wuehlmaus.fakten.Faktenauskunft.Fund;
import io.github.damaurer.wuehlmaus.fakten.Fristen;
import io.github.damaurer.wuehlmaus.fakten.Fristen.Frist;
import io.github.damaurer.wuehlmaus.fakten.Pruefziffern;
import io.github.damaurer.wuehlmaus.fakten.Rechnungsvergleich;
import io.github.damaurer.wuehlmaus.fakten.Rechnungsvergleich.Widerspruch;
import io.github.damaurer.wuehlmaus.texte.ERechnung;
import io.github.damaurer.wuehlmaus.texte.ERechnungen;
import io.github.damaurer.wuehlmaus.zahlungen.Kontovergleich.Art;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlung.Feld;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlung.Frage;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlung.Hindernis;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlungsangaben.Bestaetigt;
import io.github.damaurer.wuehlmaus.zahlungen.Zahlungsvorschlag.Textseite;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Womit eine Rechnung zu bezahlen ist, samt GiroCode. Überweisen kann die Wühlmaus nicht. Einen Code gibt es nur, wenn
 * die Angaben feststehen oder jemand sie bestätigt hat.
 */
@Component
public class Zahlungen {

    private static final BigDecimal BETRAG_HOECHSTENS = new BigDecimal("999999999.99");

    /** Von dort an sind es Anhänge. */
    private static final int SEITEN_HOECHSTENS = 20;

    private final Dokumente dokumente;
    private final Faktenauskunft fakten;
    private final Fristen fristen;
    private final ERechnungen erechnungen;
    private final Rechnungsvergleich rechnungsvergleich;
    private final Kontenvergleich kontenvergleich;
    private final Zahlungsangaben angaben;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;

    Zahlungen(
            Dokumente dokumente,
            Faktenauskunft fakten,
            Fristen fristen,
            ERechnungen erechnungen,
            Rechnungsvergleich rechnungsvergleich,
            Kontenvergleich kontenvergleich,
            Zahlungsangaben angaben,
            JdbcClient jdbc,
            TransactionTemplate transaktion) {
        this.dokumente = dokumente;
        this.fakten = fakten;
        this.fristen = fristen;
        this.erechnungen = erechnungen;
        this.rechnungsvergleich = rechnungsvergleich;
        this.kontenvergleich = kontenvergleich;
        this.angaben = angaben;
        this.jdbc = jdbc;
        this.transaktion = transaktion;
    }

    public Zahlung zu(UUID ich, long nummer) {
        Dokument dokument = dokumente.finde(ich, nummer);
        ERechnung erechnung = erechnungen.zu(dokument.id()).orElse(null);
        List<Fund> funde = fakten.zahlungsangaben(ich, dokument.id());
        Zahlungsvorschlag vorschlag = new Zahlungsvorschlag(
                funde, seiten(dokument.id()), dokument.absender(), erechnung, istRechnung(dokument.id()));
        Bestaetigt bestaetigt = angaben.zu(dokument.id()).orElse(null);
        List<Frist> tage = fristen.zahlungen(ich, nummer);
        Frist frist = tage.stream()
                .filter(eine -> eine.erledigt() == null)
                .findFirst()
                .orElse(tage.isEmpty() ? null : tage.getLast());

        Zahlung zahlung = bestaetigt == null
                ? vorgeschlagen(ich, dokument, vorschlag, erechnung, frist)
                : bestaetigt(ich, dokument, funde, vorschlag, bestaetigt, frist);
        Hindernis hindernis = hindernis(zahlung, erechnung, vorschlag);
        GiroCode code = hindernis == null && (bestaetigt != null || zahlung.stehtFest())
                ? GiroCode.aus(new Zahlungsdaten(
                                zahlung.empfaenger().wert(),
                                zahlung.iban().wert(),
                                zahlung.betrag().wert(),
                                zahlung.zweck().wert()))
                        .orElse(null)
                : null;
        return new Zahlung(
                dokument,
                zahlung.empfaenger(),
                zahlung.iban(),
                zahlung.betrag(),
                zahlung.zweck(),
                zahlung.konto(),
                zahlung.abbuchung(),
                hindernis,
                zahlung.bestaetigt(),
                frist,
                code);
    }

    /** Wie {@link #zu}, dazu die Nummern, an denen sich eine Überweisung erkennen lässt. */
    public Erkennungszeichen erkennungszeichen(UUID ich, long nummer) {
        Zahlung zahlung = zu(ich, nummer);
        Zahlungsvorschlag vorschlag = new Zahlungsvorschlag(
                fakten.zahlungsangaben(ich, zahlung.dokument().id()), List.of(), null, null, false);
        return new Erkennungszeichen(zahlung, vorschlag.rechnungsnummern(), vorschlag.nummern());
    }

    /**
     * Speichert, was jemand mit dem Dokument verglichen hat. Es gilt für alle, die das Dokument sehen.
     *
     * @param neuesKonto die Person weiß, dass der Absender bisher ein anderes Konto genannt hat
     */
    void bestaetige(
            UUID ich,
            long nummer,
            @Nullable String empfaenger,
            @Nullable String iban,
            @Nullable BigDecimal betrag,
            @Nullable String zweck,
            boolean neuesKonto) {
        Dokument dokument = dokumente.finde(ich, nummer);
        Zahlungsdaten daten = pruefe(empfaenger, iban, betrag, zweck);
        if (!neuesKonto
                && kontenvergleich
                                .vergleiche(ich, dokument, daten.empfaenger(), daten.iban())
                                .art()
                        == Art.ABWEICHEND) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("zahlung.fehler.neuesKonto"));
        }
        Zugriff.alsDienst(() -> transaktion.execute(status -> {
            angaben.setze(ich, dokument.id(), daten);
            return null;
        }));
    }

    private Zahlung vorgeschlagen(
            UUID ich,
            Dokument dokument,
            Zahlungsvorschlag vorschlag,
            @Nullable ERechnung erechnung,
            @Nullable Frist frist) {
        Feld iban = vorschlag.iban();
        Feld betrag = vorschlag.betrag();
        Kontovergleich konto = Pruefziffern.iban(iban.wert())
                ? kontenvergleich.vergleiche(
                        ich, dokument, vorschlag.empfaenger().wert(), iban.wert())
                : null;
        if (konto != null && konto.art() == Art.ABWEICHEND) {
            iban = iban.mitFrage(Frage.NEUES_KONTO);
        }
        if (erechnung != null) {
            Set<ERechnung.Feld> widersprochen = rechnungsvergleich.widersprueche(ich, dokument.nummer()).stream()
                    .map(Widerspruch::feld)
                    .collect(Collectors.toSet());
            if (widersprochen.contains(ERechnung.Feld.IBAN)) {
                iban = iban.mitFrage(Frage.WIDERSPRUCH);
            }
            if (widersprochen.contains(ERechnung.Feld.ZAHLBETRAG)
                    || widersprochen.contains(ERechnung.Feld.RECHNUNGSBETRAG)) {
                betrag = betrag.mitFrage(Frage.WIDERSPRUCH);
            }
        }
        return new Zahlung(
                dokument,
                vorschlag.empfaenger(),
                iban,
                betrag,
                vorschlag.zweck(),
                konto,
                vorschlag.abbuchung(),
                null,
                null,
                frist,
                null);
    }

    private Zahlung bestaetigt(
            UUID ich,
            Dokument dokument,
            List<Fund> funde,
            Zahlungsvorschlag vorschlag,
            Bestaetigt bestaetigt,
            @Nullable Frist frist) {
        Zahlungsdaten daten = bestaetigt.daten();
        Feld empfaenger = vorschlag.empfaenger();
        return new Zahlung(
                dokument,
                feld(daten.empfaenger(), empfaenger.wert().equals(daten.empfaenger()) ? empfaenger.stelle() : null),
                feld(daten.iban(), Zahlungsvorschlag.stelle(funde, Faktart.IBAN, daten.iban())),
                feld(daten.betrag(), Zahlungsvorschlag.stelle(funde, Faktart.BETRAG, daten.betrag())),
                feld(daten.zweck(), Zahlungsvorschlag.stelle(funde, Faktart.NUMMER, daten.zweck())),
                kontenvergleich.vergleiche(ich, dokument, daten.empfaenger(), daten.iban()),
                vorschlag.abbuchung(),
                null,
                bestaetigt.wer(),
                frist,
                null);
    }

    private static Feld feld(String wert, Zahlung.@Nullable Wertstelle stelle) {
        return new Feld(wert, stelle, null, List.of());
    }

    private static @Nullable Hindernis hindernis(
            Zahlung zahlung, @Nullable ERechnung erechnung, Zahlungsvorschlag vorschlag) {
        if (erechnung != null && erechnung.gutschrift()) {
            return Hindernis.GUTSCHRIFT;
        }
        if (zahlung.bestaetigt() == null && vorschlag.schonBezahlt()) {
            return Hindernis.SCHON_BEZAHLT;
        }
        return Pruefziffern.iban(zahlung.iban().wert())
                        && !GiroCode.moeglich(zahlung.iban().wert())
                ? Hindernis.LAND
                : null;
    }

    private static Zahlungsdaten pruefe(
            @Nullable String empfaenger, @Nullable String iban, @Nullable BigDecimal betrag, @Nullable String zweck) {
        String name = Zahlungsvorschlag.einzeilig(empfaenger);
        String wofuer = Zahlungsvorschlag.einzeilig(zweck);
        String konto = Zahlungsvorschlag.ohneLeerzeichen(iban);
        if (name.isEmpty() || name.length() > GiroCode.NAME_HOECHSTENS) {
            throw abgelehnt(Text.von("zahlung.fehler.empfaenger", "hoechstens", GiroCode.NAME_HOECHSTENS));
        }
        if (!Pruefziffern.iban(konto)) {
            throw abgelehnt(Text.von("fakt.fehler.pruefziffer"));
        }
        if (betrag == null
                || betrag.signum() <= 0
                || betrag.compareTo(BETRAG_HOECHSTENS) > 0
                || betrag.stripTrailingZeros().scale() > 2) {
            throw abgelehnt(Text.von("zahlung.fehler.betrag"));
        }
        if (wofuer.length() > GiroCode.ZWECK_HOECHSTENS) {
            throw abgelehnt(Text.von("zahlung.fehler.zweck", "hoechstens", GiroCode.ZWECK_HOECHSTENS));
        }
        Zahlungsdaten daten = new Zahlungsdaten(
                name, konto, betrag.setScale(2, RoundingMode.UNNECESSARY).toPlainString(), wofuer);
        if (GiroCode.moeglich(konto) && GiroCode.aus(daten).isEmpty()) {
            throw abgelehnt(Text.von("zahlung.fehler.zuLang"));
        }
        return daten;
    }

    private static Abgelehnt abgelehnt(Text text) {
        return new Abgelehnt(HttpStatus.BAD_REQUEST, text);
    }

    private List<Textseite> seiten(UUID dokument) {
        return jdbc.sql("""
                        select nr, text, gewinnung in ('texterkennung', 'textebene_scan') as vom_bild from seite
                         where dokument_id = ? and text is not null order by nr limit ?
                        """)
                .params(dokument, SEITEN_HOECHSTENS)
                .query(Textseite.class)
                .list();
    }

    private boolean istRechnung(UUID dokument) {
        return jdbc.sql("""
                        select exists (select from dokument d join dokumenttyp t on t.id = d.dokumenttyp_id
                                        where d.id = ? and t.name in ('Rechnung', 'Mahnung'))
                        """).param(dokument).query(Boolean.class).single();
    }
}
