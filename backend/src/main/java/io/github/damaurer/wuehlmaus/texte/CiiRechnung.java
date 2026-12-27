package io.github.damaurer.wuehlmaus.texte;

import static java.util.function.Predicate.not;

import io.github.damaurer.wuehlmaus.texte.ERechnung.Feld;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Anlage;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Beteiligter;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Bezug;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Konto;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Partei;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Position;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Steuer;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Summen;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Zahlung;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Zeitraum;
import io.github.damaurer.wuehlmaus.texte.Rechnungsinhalt.Zuschlag;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Liest Rechnungen in der Sprache UN/CEFACT CII. Das ist ZUGFeRD ab Version 1, Factur-X und eine der beiden Sprachen
 * für XRechnung. In Version 1 heißen manche Elemente anders, daher stehen in den Wegen oft zwei Namen.
 */
final class CiiRechnung {

    private static final String RAUM = "urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:";
    private static final String RAUM_1 = "urn:ferd:CrossIndustryDocument:invoice:";

    /** Codes aus UNTDID 1001 für alle Arten von Gutschriften, die EN 16931 zulässt */
    private static final Set<String> GUTSCHRIFTEN = Set.of("81", "83", "261", "262", "296", "308", "381", "396", "532");

    private final XmlKnoten wurzel;
    private final XmlKnoten kopf;
    private final XmlKnoten geschaeft;
    private final XmlKnoten vereinbarung;
    private final XmlKnoten lieferung;
    private final XmlKnoten abrechnung;

    private CiiRechnung(XmlKnoten wurzel) {
        this.wurzel = wurzel;
        this.kopf = wurzel.erster("ExchangedDocument|HeaderExchangedDocument");
        this.geschaeft = wurzel.erster("SupplyChainTradeTransaction|SpecifiedSupplyChainTradeTransaction");
        this.vereinbarung = geschaeft.erster("ApplicableHeaderTradeAgreement|ApplicableSupplyChainTradeAgreement");
        this.lieferung = geschaeft.erster("ApplicableHeaderTradeDelivery|ApplicableSupplyChainTradeDelivery");
        this.abrechnung = geschaeft.erster("ApplicableHeaderTradeSettlement|ApplicableSupplyChainTradeSettlement");
    }

    static boolean passt(String raum, String name) {
        return name.equals("CrossIndustryInvoice") && raum.startsWith(RAUM)
                || name.equals("CrossIndustryDocument") && raum.startsWith(RAUM_1);
    }

    static Rechnungsinhalt lies(XmlKnoten wurzel) {
        return new CiiRechnung(wurzel).lies();
    }

    private Rechnungsinhalt lies() {
        String waehrung = abrechnung.wert("InvoiceCurrencyCode");
        XmlKnoten summen = abrechnung.erster(
                "SpecifiedTradeSettlementHeaderMonetarySummation|SpecifiedTradeSettlementMonetarySummation");
        List<XmlKnoten> steuersummen = summen.alle("TaxTotalAmount");
        String art = kopf.wert("TypeCode");
        return new Rechnungsinhalt(
                ERechnungLeser.format(
                        wurzel.wert("ExchangedDocumentContext|SpecifiedExchangedDocumentContext"
                                + "/GuidelineSpecifiedDocumentContextParameter/ID"),
                        "CII"),
                GUTSCHRIFTEN.contains(art),
                art,
                kopf.wert("ID"),
                kopf.wert("IssueDateTime/DateTimeString"),
                waehrung,
                werte(lieferung, "ActualDeliverySupplyChainEvent/OccurrenceDateTime/DateTimeString"),
                zeitraum(abrechnung),
                bezuege(),
                partei(vereinbarung.erster("SellerTradeParty")),
                partei(vereinbarung.erster("BuyerTradeParty")),
                weitere(),
                geschaeft.alle("IncludedSupplyChainTradeLineItem").stream()
                        .map(CiiRechnung::position)
                        .toList(),
                zuschlaege(abrechnung),
                abrechnung.alle("ApplicableTradeTax").stream()
                        .map(CiiRechnung::steuer)
                        .toList(),
                new Summen(
                        summen.wert("LineTotalAmount"),
                        summen.wert("TaxBasisTotalAmount"),
                        steuersummen.stream()
                                .filter(summe -> summe.attribut("currencyID").equals(waehrung))
                                .findFirst()
                                .or(() -> steuersummen.stream().findFirst())
                                .map(XmlKnoten::wert)
                                .orElse(""),
                        summen.wert("GrandTotalAmount"),
                        summen.wert("TotalPrepaidAmount"),
                        summen.wert("RoundingAmount"),
                        zahlbetrag(summen)),
                zahlung(),
                kopf.alle("IncludedNote/Content").stream()
                        .flatMap(hinweis -> hinweis.zeilen().stream())
                        .toList(),
                anlagen());
    }

    /** In den einfachen Profilen von ZUGFeRD 1 darf er fehlen. Ist nichts gezahlt, ist es der Rechnungsbetrag. */
    private static String zahlbetrag(XmlKnoten summen) {
        String zahlbetrag = summen.wert("DuePayableAmount");
        return zahlbetrag.isEmpty() && summen.wert("TotalPrepaidAmount").isEmpty()
                ? summen.wert("GrandTotalAmount")
                : zahlbetrag;
    }

    private static List<String> werte(XmlKnoten knoten, String weg) {
        return knoten.alle(weg).stream()
                .map(XmlKnoten::wert)
                .filter(not(String::isEmpty))
                .toList();
    }

    private static Zeitraum zeitraum(XmlKnoten knoten) {
        XmlKnoten zeitraum = knoten.erster("BillingSpecifiedPeriod");
        return new Zeitraum(zeitraum.wert("StartDateTime/DateTimeString"), zeitraum.wert("EndDateTime/DateTimeString"));
    }

    private List<Bezug> bezuege() {
        String nummer = "/IssuerAssignedID|ID";
        return Stream.of(
                        bezug(
                                "Vertragsnummer",
                                Feld.VERTRAGSNUMMER,
                                vereinbarung,
                                "ContractReferencedDocument" + nummer),
                        bezug(
                                "Bestellnummer",
                                Feld.BESTELLNUMMER,
                                vereinbarung,
                                "BuyerOrderReferencedDocument" + nummer),
                        bezug("Auftragsnummer", null, vereinbarung, "SellerOrderReferencedDocument" + nummer),
                        bezug("Referenz des Käufers", null, vereinbarung, "BuyerReference"),
                        bezug("Projekt", null, vereinbarung, "SpecifiedProcuringProject/ID"),
                        bezug("Lieferschein", null, lieferung, "DespatchAdviceReferencedDocument" + nummer),
                        bezug("Lieferschein", null, lieferung, "DeliveryNoteReferencedDocument" + nummer),
                        bezug("Wareneingang", null, lieferung, "ReceivingAdviceReferencedDocument" + nummer),
                        verweis("Ausschreibung", null, "50"),
                        bezug(
                                "Buchungskonto",
                                null,
                                abrechnung,
                                "ReceivableSpecifiedTradeAccountingAccount|SpecifiedTradeAccountingAccount/ID"),
                        abrechnung.alle("InvoiceReferencedDocument").stream()
                                .map(rechnung -> ERechnungLeser.fruehereRechnung(
                                        rechnung.wert("IssuerAssignedID|ID"),
                                        rechnung.wert("FormattedIssueDateTime/DateTimeString"))),
                        verweis("Abrechnungsobjekt", Feld.ABRECHNUNGSOBJEKT, "130"))
                .flatMap(bezuege -> bezuege)
                .toList();
    }

    private static Stream<Bezug> bezug(String name, Feld feld, XmlKnoten knoten, String weg) {
        return werte(knoten, weg).stream().map(wert -> new Bezug(name, feld, wert));
    }

    /** Anlagen, Ausschreibung und Abrechnungsobjekt stehen im selben Element und unterscheiden sich im Code. */
    private Stream<Bezug> verweis(String name, Feld feld, String code) {
        return vereinbarung.alle("AdditionalReferencedDocument").stream()
                .filter(verweis -> verweis.wert("TypeCode").equals(code))
                .map(verweis -> new Bezug(name, feld, verweis.wert("IssuerAssignedID|ID")));
    }

    private List<Beteiligter> weitere() {
        return Stream.of(
                        new Beteiligter("Zahlungsempfänger", partei(abrechnung.erster("PayeeTradeParty"))),
                        new Beteiligter(
                                "Steuerlicher Vertreter",
                                partei(vereinbarung.erster("SellerTaxRepresentativeTradeParty"))),
                        new Beteiligter("Rechnung an", partei(abrechnung.erster("InvoiceeTradeParty"))),
                        new Beteiligter("Lieferung von", partei(lieferung.erster("ShipFromTradeParty"))),
                        new Beteiligter("Lieferung an", partei(lieferung.erster("ShipToTradeParty"))))
                .toList();
    }

    private static Partei partei(XmlKnoten partei) {
        XmlKnoten kontakt = partei.erster("DefinedTradeContact");
        XmlKnoten ort = partei.erster("PostalTradeAddress");
        return new Partei(
                partei.wert("Name"),
                partei.wert("SpecifiedLegalOrganization/TradingBusinessName"),
                Stream.of(
                                ort.wert("LineOne"),
                                ort.wert("LineTwo"),
                                ort.wert("LineThree"),
                                ERechnungLeser.ort(
                                        ort.wert("PostcodeCode"),
                                        ort.wert("CityName"),
                                        ort.wert("CountrySubDivisionName"),
                                        ort.wert("CountryID")))
                        .filter(not(String::isEmpty))
                        .toList(),
                Stream.of(
                                "PersonName",
                                "DepartmentName",
                                "TelephoneUniversalCommunication/CompleteNumber",
                                "EmailURIUniversalCommunication/URIID")
                        .map(kontakt::wert)
                        .filter(not(String::isEmpty))
                        .toList(),
                partei.wert("ID"),
                Stream.of("GlobalID", "SpecifiedLegalOrganization/ID", "URIUniversalCommunication/URIID")
                        .flatMap(weg -> werte(partei, weg).stream())
                        .distinct()
                        .toList(),
                steuerkennung(partei, "FC"),
                steuerkennung(partei, "VA"),
                partei.erster("Description").zeilen());
    }

    private static String steuerkennung(XmlKnoten partei, String art) {
        return partei.alle("SpecifiedTaxRegistration/ID").stream()
                .filter(id -> id.attribut("schemeID").equals(art))
                .map(XmlKnoten::wert)
                .findFirst()
                .orElse("");
    }

    private static Position position(XmlKnoten zeile) {
        XmlKnoten ware = zeile.erster("SpecifiedTradeProduct");
        XmlKnoten vereinbarung = zeile.erster("SpecifiedLineTradeAgreement|SpecifiedSupplyChainTradeAgreement");
        XmlKnoten preis = vereinbarung.erster("NetPriceProductTradePrice");
        XmlKnoten lieferung = zeile.erster("SpecifiedLineTradeDelivery|SpecifiedSupplyChainTradeDelivery");
        XmlKnoten menge = lieferung.erster("BilledQuantity");
        Partei ziel = partei(lieferung.erster("ShipToTradeParty"));
        XmlKnoten abrechnung = zeile.erster("SpecifiedLineTradeSettlement|SpecifiedSupplyChainTradeSettlement");
        List<String> einzelheiten = Stream.of(
                        ware.erster("Description").zeilen().stream(),
                        zeile.alle("AssociatedDocumentLineDocument/IncludedNote/Content").stream()
                                .flatMap(hinweis -> hinweis.zeilen().stream()),
                        ware.alle("ApplicableProductCharacteristic").stream()
                                .map(merkmal -> merkmal.wert("Description") + ": " + merkmal.wert("Value")),
                        ERechnungLeser.nummern("Artikelnummer", ware.wert("SellerAssignedID"), ware.wert("GlobalID")),
                        ERechnungLeser.nummern("Artikelnummer des Käufers", ware.wert("BuyerAssignedID")),
                        ERechnungLeser.nummern(
                                "Bestellnummer", vereinbarung.wert("BuyerOrderReferencedDocument/IssuerAssignedID|ID")),
                        ERechnungLeser.nummern(
                                "Position der Bestellung", vereinbarung.wert("BuyerOrderReferencedDocument/LineID")),
                        ERechnungLeser.nummern(
                                "Lieferschein",
                                lieferung.wert("DeliveryNoteReferencedDocument/IssuerAssignedID|ID"),
                                lieferung.wert("DespatchAdviceReferencedDocument/IssuerAssignedID|ID")),
                        ERechnungLeser.nummern(
                                "Lieferung an",
                                ziel.name(),
                                String.join(", ", ziel.kontakt()),
                                String.join(", ", ziel.anschrift())),
                        ERechnungLeser.nummern(
                                "Abrechnungsobjekt",
                                werte(abrechnung, "AdditionalReferencedDocument/IssuerAssignedID")
                                        .toArray(String[]::new)),
                        ERechnungLeser.nummern(
                                "Buchungskonto",
                                abrechnung.wert(
                                        "ReceivableSpecifiedTradeAccountingAccount|SpecifiedTradeAccountingAccount/ID")),
                        ERechnungLeser.nummern("Herkunftsland", ware.wert("OriginTradeCountry/ID")),
                        ERechnungLeser.nummern("Warengruppe", ware.wert("DesignatedProductClassification/ClassCode")))
                .flatMap(texte -> texte)
                .toList();
        return new Position(
                zeile.wert("AssociatedDocumentLineDocument/LineID"),
                ware.wert("Name"),
                einzelheiten,
                menge.wert(),
                menge.attribut("unitCode"),
                preis.wert("ChargeAmount"),
                preis.wert("BasisQuantity"),
                abrechnung.wert("ApplicableTradeTax/RateApplicablePercent|ApplicablePercent"),
                zeitraum(abrechnung),
                zuschlaege(abrechnung),
                abrechnung.wert(
                        "SpecifiedTradeSettlementLineMonetarySummation|SpecifiedTradeSettlementMonetarySummation"
                                + "/LineTotalAmount"));
    }

    private static List<Zuschlag> zuschlaege(XmlKnoten knoten) {
        return Stream.concat(
                        knoten.alle("SpecifiedTradeAllowanceCharge").stream()
                                .map(z -> new Zuschlag(
                                        !z.wert("ChargeIndicator/Indicator").equals("true"),
                                        z.wert("Reason"),
                                        z.wert("CalculationPercent"),
                                        z.wert("ActualAmount"))),
                        // Versandkosten haben bei ZUGFeRD ein eigenes Element.
                        knoten.alle("SpecifiedLogisticsServiceCharge").stream()
                                .map(z -> new Zuschlag(false, z.wert("Description"), "", z.wert("AppliedAmount"))))
                .toList();
    }

    private static Steuer steuer(XmlKnoten steuer) {
        return new Steuer(
                steuer.wert("RateApplicablePercent|ApplicablePercent"),
                steuer.wert("BasisAmount"),
                steuer.wert("CalculatedAmount"),
                steuer.wert("ExemptionReason"));
    }

    private Zahlung zahlung() {
        List<XmlKnoten> wege = abrechnung.alle("SpecifiedTradeSettlementPaymentMeans");
        List<Konto> konten = wege.stream()
                .filter(weg ->
                        !weg.erster("PayeePartyCreditorFinancialAccount").name().isEmpty())
                .map(weg -> new Konto(
                        weg.wert("PayeePartyCreditorFinancialAccount/AccountName"),
                        weg.wert("PayeePartyCreditorFinancialAccount/IBANID|ProprietaryID"),
                        weg.wert("PayeeSpecifiedCreditorFinancialInstitution/BICID")))
                .toList();
        return new Zahlung(
                wege.stream()
                        .map(weg -> weg.wert("TypeCode"))
                        .filter(not(String::isEmpty))
                        .distinct()
                        .toList(),
                werte(abrechnung, "SpecifiedTradePaymentTerms/DueDateDateTime/DateTimeString"),
                konten,
                wege.stream()
                        .map(weg -> weg.erster("ApplicableTradeSettlementFinancialCard"))
                        .map(karte -> ERechnungLeser.karte(karte.wert("ID"), karte.wert("CardholderName")))
                        .filter(not(String::isEmpty))
                        .toList(),
                abrechnung.wert("PaymentReference"),
                abrechnung.wert("SpecifiedTradeSettlementPaymentMeans/PayerPartyDebtorFinancialAccount/IBANID"),
                abrechnung.wert("SpecifiedTradePaymentTerms/DirectDebitMandateID"),
                abrechnung.wert("CreditorReferenceID"),
                abrechnung.alle("SpecifiedTradePaymentTerms/Description").stream()
                        .flatMap(bedingung -> bedingung.zeilen().stream())
                        .toList());
    }

    private List<Anlage> anlagen() {
        return vereinbarung.alle("AdditionalReferencedDocument").stream()
                .filter(verweis -> !Set.of("50", "130").contains(verweis.wert("TypeCode")))
                .map(verweis -> {
                    XmlKnoten datei = verweis.erster("AttachmentBinaryObject");
                    return new Anlage(
                            ERechnungLeser.anlagenname(
                                    verweis.wert("Name"),
                                    verweis.wert("IssuerAssignedID|ID"),
                                    datei.attribut("filename")),
                            verweis.wert("URIID"),
                            !datei.name().isEmpty());
                })
                .toList();
    }
}
