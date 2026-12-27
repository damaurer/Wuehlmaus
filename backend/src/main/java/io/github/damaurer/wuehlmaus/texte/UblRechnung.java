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
import java.util.stream.Stream;

/** Liest Rechnungen in der Sprache UBL 2.1, eine der beiden für XRechnung. */
final class UblRechnung {

    private static final String RAUM = "urn:oasis:names:specification:ubl:schema:xsd:";

    /** In diesem Feld steht laut XRechnung das Kennzeichen, dass es die Gläubiger-ID ist. */
    private static final String SEPA = "SEPA";

    private final XmlKnoten wurzel;

    private UblRechnung(XmlKnoten wurzel) {
        this.wurzel = wurzel;
    }

    static boolean passt(String raum, String name) {
        return (name.equals("Invoice") || name.equals("CreditNote")) && raum.equals(RAUM + name + "-2");
    }

    static Rechnungsinhalt lies(XmlKnoten wurzel) {
        return new UblRechnung(wurzel).lies();
    }

    private Rechnungsinhalt lies() {
        boolean gutschrift = wurzel.name().equals("CreditNote");
        String waehrung = wurzel.wert("DocumentCurrencyCode");
        XmlKnoten steuer = wurzel.alle("TaxTotal").stream()
                .filter(summe ->
                        summe.erster("TaxAmount").attribut("currencyID").equals(waehrung))
                .findFirst()
                .orElseGet(() -> wurzel.erster("TaxTotal"));
        XmlKnoten summen = wurzel.erster("LegalMonetaryTotal");
        return new Rechnungsinhalt(
                ERechnungLeser.format(wurzel.wert("CustomizationID"), "UBL"),
                gutschrift,
                wurzel.wert("InvoiceTypeCode|CreditNoteTypeCode"),
                wurzel.wert("ID"),
                wurzel.wert("IssueDate"),
                waehrung,
                werte("Delivery/ActualDeliveryDate"),
                zeitraum(wurzel.erster("InvoicePeriod")),
                bezuege(),
                partei(wurzel.erster("AccountingSupplierParty/Party")),
                partei(wurzel.erster("AccountingCustomerParty/Party")),
                weitere(),
                wurzel.alle("InvoiceLine|CreditNoteLine").stream()
                        .map(UblRechnung::position)
                        .toList(),
                zuschlaege(wurzel),
                steuer.alle("TaxSubtotal").stream().map(UblRechnung::steuer).toList(),
                new Summen(
                        summen.wert("LineExtensionAmount"),
                        summen.wert("TaxExclusiveAmount"),
                        steuer.wert("TaxAmount"),
                        summen.wert("TaxInclusiveAmount"),
                        summen.wert("PrepaidAmount"),
                        summen.wert("PayableRoundingAmount"),
                        summen.wert("PayableAmount")),
                zahlung(),
                wurzel.alle("Note").stream()
                        .flatMap(hinweis -> hinweis.zeilen().stream())
                        // Davor steht oft ein Code für die Art des Hinweises.
                        .map(zeile -> zeile.replaceFirst("^#[A-Z]{3}#", ""))
                        .toList(),
                anlagen());
    }

    private List<String> werte(String weg) {
        return wurzel.alle(weg).stream()
                .map(XmlKnoten::wert)
                .filter(not(String::isEmpty))
                .toList();
    }

    private static Zeitraum zeitraum(XmlKnoten knoten) {
        return new Zeitraum(knoten.wert("StartDate"), knoten.wert("EndDate"));
    }

    private List<Bezug> bezuege() {
        return Stream.of(
                        bezug("Vertragsnummer", Feld.VERTRAGSNUMMER, "ContractDocumentReference/ID"),
                        bezug("Bestellnummer", Feld.BESTELLNUMMER, "OrderReference/ID"),
                        bezug("Auftragsnummer", null, "OrderReference/SalesOrderID"),
                        bezug("Referenz des Käufers", null, "BuyerReference"),
                        bezug("Projekt", null, "ProjectReference/ID"),
                        bezug("Lieferschein", null, "DespatchDocumentReference/ID"),
                        bezug("Wareneingang", null, "ReceiptDocumentReference/ID"),
                        bezug("Ausschreibung", null, "OriginatorDocumentReference/ID"),
                        bezug("Buchungskonto", null, "AccountingCost"),
                        wurzel.alle("BillingReference/InvoiceDocumentReference").stream()
                                .map(rechnung -> ERechnungLeser.fruehereRechnung(
                                        rechnung.wert("ID"), rechnung.wert("IssueDate"))),
                        wurzel.alle("AdditionalDocumentReference").stream()
                                .filter(UblRechnung::nenntAbrechnungsobjekt)
                                .map(knoten ->
                                        new Bezug("Abrechnungsobjekt", Feld.ABRECHNUNGSOBJEKT, knoten.wert("ID"))))
                .flatMap(bezuege -> bezuege)
                .toList();
    }

    private Stream<Bezug> bezug(String name, Feld feld, String weg) {
        return werte(weg).stream().map(wert -> new Bezug(name, feld, wert));
    }

    /** Zum Beispiel ein Zähler oder Anschluss. Steht im selben Element wie Anlagen, aber mit eigenem Code. */
    private static boolean nenntAbrechnungsobjekt(XmlKnoten knoten) {
        return knoten.wert("DocumentTypeCode").equals("130");
    }

    private List<Beteiligter> weitere() {
        XmlKnoten lieferung = wurzel.erster("Delivery");
        Partei ziel = partei(lieferung.erster("DeliveryParty"));
        return Stream.of(
                        new Beteiligter("Zahlungsempfänger", partei(wurzel.erster("PayeeParty"))),
                        new Beteiligter("Steuerlicher Vertreter", partei(wurzel.erster("TaxRepresentativeParty"))),
                        new Beteiligter(
                                "Lieferung an",
                                new Partei(
                                        ziel.name(),
                                        "",
                                        anschrift(lieferung.erster("DeliveryLocation/Address")),
                                        List.of(),
                                        lieferung.wert("DeliveryLocation/ID"),
                                        List.of(),
                                        "",
                                        "",
                                        List.of())))
                .toList();
    }

    private static Partei partei(XmlKnoten partei) {
        String firma = partei.wert("PartyLegalEntity/RegistrationName");
        String name = partei.wert("PartyName/Name");
        List<XmlKnoten> kennungen = partei.alle("PartyIdentification/ID").stream()
                .filter(id -> !id.attribut("schemeID").equals(SEPA))
                .toList();
        XmlKnoten kontakt = partei.erster("Contact");
        return new Partei(
                firma.isEmpty() ? name : firma,
                name.equals(firma) || firma.isEmpty() ? "" : name,
                anschrift(partei.erster("PostalAddress")),
                Stream.of("Name", "Telephone", "ElectronicMail")
                        .map(kontakt::wert)
                        .filter(not(String::isEmpty))
                        .toList(),
                kennungen.stream()
                        .filter(id -> id.attribut("schemeID").isEmpty())
                        .map(XmlKnoten::wert)
                        .findFirst()
                        .orElse(""),
                Stream.concat(
                                kennungen.stream()
                                        .filter(id -> !id.attribut("schemeID").isEmpty())
                                        .map(XmlKnoten::wert),
                                Stream.of(partei.wert("PartyLegalEntity/CompanyID"), partei.wert("EndpointID")))
                        .filter(not(String::isEmpty))
                        .distinct()
                        .toList(),
                steuerkennung(partei, false),
                steuerkennung(partei, true),
                partei.erster("PartyLegalEntity/CompanyLegalForm").zeilen());
    }

    private static String steuerkennung(XmlKnoten partei, boolean umsatzsteuerId) {
        return partei.alle("PartyTaxScheme").stream()
                .filter(steuer -> steuer.wert("TaxScheme/ID").equals("VAT") == umsatzsteuerId)
                .map(steuer -> steuer.wert("CompanyID"))
                .findFirst()
                .orElse("");
    }

    private static List<String> anschrift(XmlKnoten ort) {
        return Stream.of(
                        ort.wert("StreetName"),
                        ort.wert("AdditionalStreetName"),
                        ort.wert("AddressLine/Line"),
                        ERechnungLeser.ort(
                                ort.wert("PostalZone"),
                                ort.wert("CityName"),
                                ort.wert("CountrySubentity"),
                                ort.wert("Country/IdentificationCode")))
                .filter(not(String::isEmpty))
                .toList();
    }

    private static Position position(XmlKnoten zeile) {
        XmlKnoten ware = zeile.erster("Item");
        XmlKnoten menge = zeile.erster("InvoicedQuantity|CreditedQuantity");
        List<String> einzelheiten = Stream.of(
                        ware.erster("Description").zeilen().stream(),
                        zeile.alle("Note").stream().flatMap(hinweis -> hinweis.zeilen().stream()),
                        ware.alle("AdditionalItemProperty").stream()
                                .map(merkmal -> merkmal.wert("Name") + ": " + merkmal.wert("Value")),
                        ERechnungLeser.nummern(
                                "Artikelnummer",
                                ware.wert("SellersItemIdentification/ID"),
                                ware.wert("StandardItemIdentification/ID")),
                        ERechnungLeser.nummern("Artikelnummer des Käufers", ware.wert("BuyersItemIdentification/ID")),
                        ERechnungLeser.nummern("Position der Bestellung", zeile.wert("OrderLineReference/LineID")),
                        ERechnungLeser.nummern("Abrechnungsobjekt", zeile.wert("DocumentReference/ID")),
                        ERechnungLeser.nummern("Buchungskonto", zeile.wert("AccountingCost")),
                        ERechnungLeser.nummern("Herkunftsland", ware.wert("OriginCountry/IdentificationCode")),
                        ERechnungLeser.nummern(
                                "Warengruppe", ware.wert("CommodityClassification/ItemClassificationCode")))
                .flatMap(texte -> texte)
                .toList();
        return new Position(
                zeile.wert("ID"),
                ware.wert("Name"),
                einzelheiten,
                menge.wert(),
                menge.attribut("unitCode"),
                zeile.wert("Price/PriceAmount"),
                zeile.wert("Price/BaseQuantity"),
                ware.wert("ClassifiedTaxCategory/Percent"),
                zeitraum(zeile.erster("InvoicePeriod")),
                zuschlaege(zeile),
                zeile.wert("LineExtensionAmount"));
    }

    private static List<Zuschlag> zuschlaege(XmlKnoten knoten) {
        return knoten.alle("AllowanceCharge").stream()
                .map(z -> new Zuschlag(
                        !z.wert("ChargeIndicator").equals("true"),
                        z.wert("AllowanceChargeReason"),
                        z.wert("MultiplierFactorNumeric"),
                        z.wert("Amount")))
                .toList();
    }

    private static Steuer steuer(XmlKnoten steuer) {
        return new Steuer(
                steuer.wert("TaxCategory/Percent"),
                steuer.wert("TaxableAmount"),
                steuer.wert("TaxAmount"),
                steuer.wert("TaxCategory/TaxExemptionReason"));
    }

    private Zahlung zahlung() {
        List<String> faellig = Stream.concat(werte("DueDate").stream(), werte("PaymentMeans/PaymentDueDate").stream())
                .distinct()
                .toList();
        return new Zahlung(
                werte("PaymentMeans/PaymentMeansCode"),
                faellig,
                wurzel.alle("PaymentMeans/PayeeFinancialAccount").stream()
                        .map(konto -> new Konto(
                                konto.wert("Name"), konto.wert("ID"), konto.wert("FinancialInstitutionBranch/ID")))
                        .toList(),
                wurzel.alle("PaymentMeans/CardAccount").stream()
                        .map(karte ->
                                ERechnungLeser.karte(karte.wert("PrimaryAccountNumberID"), karte.wert("HolderName")))
                        .filter(not(String::isEmpty))
                        .toList(),
                wurzel.wert("PaymentMeans/PaymentID"),
                wurzel.wert("PaymentMeans/PaymentMandate/PayerFinancialAccount/ID"),
                wurzel.wert("PaymentMeans/PaymentMandate/ID"),
                Stream.of("AccountingSupplierParty/Party", "PayeeParty")
                        .flatMap(weg -> wurzel.alle(weg + "/PartyIdentification/ID").stream())
                        .filter(id -> id.attribut("schemeID").equals(SEPA))
                        .map(XmlKnoten::wert)
                        .findFirst()
                        .orElse(""),
                wurzel.alle("PaymentTerms/Note").stream()
                        .flatMap(bedingung -> bedingung.zeilen().stream())
                        .toList());
    }

    private List<Anlage> anlagen() {
        return wurzel.alle("AdditionalDocumentReference").stream()
                .filter(not(UblRechnung::nenntAbrechnungsobjekt))
                .map(knoten -> {
                    XmlKnoten datei = knoten.erster("Attachment/EmbeddedDocumentBinaryObject");
                    return new Anlage(
                            ERechnungLeser.anlagenname(
                                    knoten.wert("DocumentDescription"), knoten.wert("ID"), datei.attribut("filename")),
                            knoten.wert("Attachment/ExternalReference/URI"),
                            !datei.name().isEmpty());
                })
                .toList();
    }
}
