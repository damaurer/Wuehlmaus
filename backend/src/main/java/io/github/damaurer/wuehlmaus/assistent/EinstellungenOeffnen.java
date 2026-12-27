package io.github.damaurer.wuehlmaus.assistent;

import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.assistent.Chatfunktion.Springen;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Führt zur richtigen Stelle der Einstellungen. Eingestellt wird dort, nie im Chat. */
@Component
class EinstellungenOeffnen implements Springen {

    /** Auch „Wo kann ich …“ sucht den Weg. */
    private static final String ANFANG =
            "(?:(?:wo|wie) (?:kann|muss|soll) (?:ich|man) |" + Auftrag.BITTE + ")(?:hier )?";

    private static final String LLM =
            "(?:(?:ein|das|dein|mein|unser|den|die)(?:e[mnrs]?)? )?(?:andere[snr]? |neue[snr]? )?"
                    + "(?:llm|sprachmodell|ki-modell)";
    private static final String SCHLUESSEL = "(?:den |einen )?(?:neuen )?(?:api-?schlüssel|api-?key)(?: .*)?";
    private static final String KONTO =
            "(?:(?:ein|eine|einen|das|den|die) )?(?:neue[snr]? )?(?:benutzerkonto|benutzer|nutzer|person|konto)";

    private static final String GRUPPE = "(?:(?:eine?|die|meine|unsere) )?(?:neue )?(?:personen)?gruppen?";

    /** Wörter danach dürfen der Name der Gruppe sein. */
    private static final String FUER_GRUPPE = "(?: (?:für (?:die |unsere |meine )?)?[\\p{L}-]+)?";

    /** Ein Wort danach darf der Name der Person sein, „Konto bei der Bank“ ist etwas anderes. */
    private static final String FUER = "(?: (?:für|von) (?:mein\\w* )?[\\p{L}-]+)?";

    private static final String ROLLE = "(?:die (?:rolle (?:als )?(?:verwalter|admin)|verwalterrolle))(?: weg)?";

    private static final String ABLAGE =
            "(?:(?:den|die) )?(?:ablage|dateiablage|speicherort)(?: (?:der|meiner|für die) (?:dokumente|dateien))?";

    private static final String EINRICHTUNG = "(?:(?:die|den|der) )?(?:einrichtung|einrichtungsassistent(?:en)?)";

    private static final String SICHERUNG =
            "(?:(?:die|der|das|eine?|meine?|unsere) )?(?:sicherung(?:en)?|backups?|datensicherung)";

    private static final String FRIST = "(?:(?:die|diese|eine|meine|unsere|alle) )?(?:neuen? |nächsten? )?frist(?:en)?";
    private static final String KALENDER = "(?:(?:den|meinen|unseren|dem|meinem) )?(?:handy-?|google[ -]?)?kalender";

    private static final String REGELN = "(?:(?:die|deine|meine) )?(?:gelernten? )?regeln";

    private static final String VERANTWORTLICHE =
            "(?:(?:die|den|alle) )?(?:verantwortlichen?|zuständigen?|verantwortung(?:en)?|zuständigkeit(?:en)?)"
                    + "(?: für .{1,60})?";

    private static final String VERLAUF = "(?:(?:den|der|meinen) )?(?:(?:ganzen|gesamten) )?verlauf";

    private static final String PAPIERKORB = "(?:(?:den|der|meinen|unseren) )?papierkorb";

    private static final String BESTAND =
            "(?:(?:den|die|meinen?|unseren?|alle)(?: vorhandenen| alten)? )?(?:bestand|altbestand"
                    + "|(?:vorhandenen|alten) (?:dokumente|dateien|unterlagen)|dokumentenbestand)";

    /** Den Ordner in der App meint „Lege einen Ordner an“ meistens, deshalb zählt er hier nicht. */
    private static final String MOEBEL =
            "(?:einen?|den|die|das) (?:neuen? |neues )?(?:schrank|regal|raum|zimmer|fach|kiste|papierordner|ablageort)";

    private static final String ABLAGEORTE =
            "(?:(?:die|alle|unsere|meine) )?(?:ablageorte|papierordner|schränke|räume)";

    private static final String PAPIERREGEL =
            "(?:(?:eine|die|meine) )?(?:neue )?regeln? für (?:(?:die|den|einen|meine) )?(?:papier(?:ordner)?|ablageorte?|das abheften)";

    private static final String ETIKETT =
            "(?:(?:eine?|die|das|neue|ein paar) )?(?:qr-?(?:codes?|etiketten|etikett)|etiketten|etikett|aufkleber)"
                    + "(?: (?:für|auf) [\\p{L}\\d ,-]{1,60})?";

    private static final String UNTERSCHRIFT = "(?:meine|die|eine|meine eigene) (?:hinterlegte |neue )?unterschrift";

    private static final String QUELLE =
            "(?:(?:eine|die) (?:neue |weitere )?quelle|(?:einen|den|unseren|meinen) (?:neuen |weiteren )?"
                    + "(?:überwachten ordner|(?:netzwerk|dokumenten)?scanner))(?: [\\p{L}\\d -]{1,60})?";

    private static final String DATEI = "(?:(?:eine?n?|die|meine|mehrere|einige|neue) )?(?:ganzen? )?"
            + "(?:dateien?|dokumente?|pdfs?|fotos?|bilder?|bild|scans?|ordner|zip(?:-(?:datei|archiv)e?n?)?)";

    private static final String POSTFACH = "(?:(?:ein|das|mein|unser)e? )?(?:neues |neuen |weiteres |weiteren )?"
            + "(?:(?:e-?mail-?)?(?:postfach|postfächer)|e-?mail-?konto)(?: (?:bei|von) [\\p{L}\\d. -]{1,40})?";

    private static final String ALTE_MAILS = "(?:(?:die|der|meine[rn]?|den) )?(?:alten|älteren|früheren) e-?mails";

    /** Ein Formular verschickt {@link FormularSenden}. */
    private static final String KEIN_FORMULAR = "(?!(?:das|dieses|mein) (?:\\p{L}+ )?formular\\b)";

    private static final String MAILS = "(?:e-?mails?|mails?|newsletter|werbung|werbemails?)";

    private static final String POSTAUSGANG =
            "(?:(?:den|der|meinen|die|meine) )?(?:postausgang" + "|(?:gesendeten|verschickten|versendeten) e-?mails)";

    private static final String WEBSUCHE = "(?:(?:die|eine) )?(?:websuche|internetsuche)";

    private static final String LLM_PC =
            "(?:(?:den|das|dass der) )?(?:(?:llm-?|ki-?|modell-?)(?: )?(?:pc|computer|rechner)|wake[- ]on[- ]lan)";

    private static final String AUFGABEN =
            "(?:(?:die|alle) )?(?:gescheiterten?|fehlgeschlagenen?) (?:hintergrund)?(?:aufgaben?|aufträge?)";

    private static final String AENDERUNG =
            "(?:(?:das|es|alles)|(?:die|deine|meine) (?:letzten? )?änderung(?:en)?|die letzte aktion)";

    private record Weg(
            List<Pattern> muster, Text text, @Nullable Sprungziel ziel, boolean nurVerwalter) {}

    private static final List<Weg> WEGE = List.of(
            new Weg(
                    Auftrag.muster(
                            ANFANG + "ändere (?:bitte )?mein (?:passwort|kennwort)(?: .*)?",
                            ANFANG + "mein (?:passwort|kennwort) (?:.* )?(?:ändern|zurücksetzen|neu setzen)",
                            "wo ändere ich mein (?:passwort|kennwort)"),
                    Text.von("chat.weg.passwort"),
                    Sprungziel.KONTO,
                    false),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "(?:lege?|richte?|erstelle?) (?:bitte )?" + KONTO + FUER + "(?: an| ein)?",
                            ANFANG + "(?:sperre?|lösche?|entferne?) (?:bitte )?" + KONTO + " (?:von|für) [\\p{L}-]+",
                            ANFANG + KONTO + FUER + " (?:anlegen|einrichten|erstellen|sperren|entfernen|löschen)",
                            ANFANG + "setze? (?:bitte )?das passwort (?:von|für) [\\p{L}-]+ zurück",
                            ANFANG + "das passwort (?:von|für) [\\p{L}-]+ zurücksetzen",
                            ANFANG
                                    + "(?:mach(?:e)?|ernenne) (?:bitte )?[\\p{L}-]+ (?:zum|zur) (?:verwalter(?:in)?|admin)",
                            ANFANG + "[\\p{L}-]+ (?:zum|zur) (?:verwalter(?:in)?|admin) (?:machen|ernennen)",
                            ANFANG + "(?:nimm|entziehe?|gib) (?:bitte )?[\\p{L}-]+ " + ROLLE,
                            ANFANG + "[\\p{L}-]+ " + ROLLE + " (?:nehmen|wegnehmen|entziehen|geben)",
                            ANFANG + "ändere (?:bitte )?die rolle (?:von|für) [\\p{L}-]+",
                            ANFANG + "die rolle (?:von|für) [\\p{L}-]+ ändern",
                            ANFANG + "personen verwalten"),
                    Text.von("chat.weg.konten"),
                    Sprungziel.PERSONEN,
                    true),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "(?:lege?|erstelle?|mach(?:e)?|richte?) (?:mir )?(?:bitte )?" + GRUPPE
                                    + FUER_GRUPPE + "(?: an| ein)?",
                            ANFANG + "(?:öffne|zeige?|ändere|lösche?|entferne?|verwalte)(?: mir)?(?: bitte)? " + GRUPPE
                                    + FUER_GRUPPE + "(?: an)?",
                            ANFANG + GRUPPE + FUER_GRUPPE
                                    + " (?:anlegen|erstellen|einrichten|öffnen|zeigen|anzeigen|ändern|verwalten"
                                    + "|löschen|entfernen)",
                            ANFANG + "(?:nimm|füge?|entferne?|lösche?) (?:bitte )?[\\p{L}-]+"
                                    + " (?:in|zu|zur|aus|von) (?:der |die )?gruppe(?: [\\p{L}-]+)?(?: auf| hinzu)?",
                            "(?:welche gruppen gibt es|wo (?:sind|finde ich) (?:die )?gruppen)"),
                    Text.von("chat.weg.gruppen"),
                    Sprungziel.GRUPPEN,
                    true),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "(?:stelle?|richte?|ändere|wechsle|verbinde|tausche) (?:bitte )?" + LLM
                                    + "(?: (?:ein|um|aus))?",
                            "(?:wo|wie) (?:stelle|richte|ändere|wechsle|verbinde) ich " + LLM + "(?: (?:ein|um|aus))?",
                            ANFANG + LLM + " (?:einstellen|umstellen|einrichten|ändern|wechseln|verbinden|austauschen)",
                            ANFANG + "(?:ändere|trage?|hinterlege?) (?:bitte )?" + SCHLUESSEL,
                            ANFANG + SCHLUESSEL + " (?:ändern|eintragen|hinterlegen)"),
                    Text.von("chat.weg.llm"),
                    Sprungziel.LLM,
                    true),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "(?:ändere|wechsle|verlege?) (?:bitte )?" + ABLAGE,
                            ANFANG + ABLAGE + " (?:ändern|wechseln|verlegen)"),
                    Text.von("chat.weg.ablage"),
                    null,
                    false),
            new Weg(
                    Auftrag.muster(
                            ANFANG
                                    + "(?:trage?|übernimm|übertrage?|speichere?|setze?|packe?|schreibe?) (?:mir )?(?:bitte )?"
                                    + FRIST + " (?:in|im) " + KALENDER + "(?: ein)?",
                            ANFANG + FRIST + " (?:in|im) " + KALENDER
                                    + " (?:eintragen|übernehmen|übertragen|speichern|haben)",
                            "wie (?:kommen|kommt|bekomme ich|kriege ich) " + FRIST + " in " + KALENDER,
                            ANFANG + "(?:hake?|markiere?|kennzeichne?) (?:bitte )?" + FRIST + " (?:ab|als erledigt)",
                            FRIST + " (?:ist|sind|habe ich|haben wir) (?:schon |bereits |jetzt )?erledigt",
                            "welche fristen (?:sind|habe ich|haben wir) (?:schon |bereits )?erledigt"),
                    Text.von("chat.weg.fristen"),
                    Sprungziel.FRISTEN,
                    false),
            new Weg(
                    Auftrag.muster(
                            "(?:welche regeln|was) hast du (?:bisher )?(?:aus .+ )?gelernt",
                            "welche regeln (?:gibt es|kennst du|gelten)",
                            ANFANG + "(?:öffne|zeige?)(?: mir)?(?: bitte)? " + REGELN + "(?: an)?",
                            ANFANG + "(?:ändere|lösche?|schalte?) (?:bitte )?" + REGELN + "(?: (?:ab|aus|an|ein))?",
                            ANFANG + REGELN
                                    + " (?:öffnen|zeigen|anzeigen|ansehen|ändern|abschalten|ausschalten|einschalten|löschen)",
                            "wo (?:sind|finde ich|stehen) " + REGELN),
                    Text.von("chat.weg.regeln"),
                    Sprungziel.REGELN,
                    false),
            new Weg(
                    Auftrag.muster(
                            "wer (?:ist|kümmert sich) (?:hier )?(?:für was|um was|wofür|worum)"
                                    + "(?: verantwortlich| zuständig)?",
                            "(?:wofür|für was) bin ich (?:verantwortlich|zuständig)",
                            "(?:worum|um was) (?:muss|soll) ich mich kümmern",
                            ANFANG + "(?:öffne|zeige?|ändere|lege?)(?: mir)?(?: bitte)? " + VERANTWORTLICHE
                                    + "(?: (?:an|fest))?",
                            ANFANG + VERANTWORTLICHE
                                    + " (?:öffnen|zeigen|anzeigen|ändern|festlegen|einstellen|eintragen)",
                            ANFANG + "festlegen,? wer (?:wofür|für was) (?:verantwortlich|zuständig) ist",
                            ANFANG + "festlegen,? wer sich (?:um was|worum|um .{1,60}) kümmert",
                            "(?:bitte )?(?:nur )?[\\p{L}-]+(?: und [\\p{L}-]+)? (?:soll|sollen) sich (?:bitte |künftig |ab jetzt )?"
                                    + "um .{1,60} kümmern",
                            "(?:bitte )?(?:nur )?[\\p{L}-]+(?: und [\\p{L}-]+)? (?:soll|sollen) (?:bitte |künftig |ab jetzt )?"
                                    + "für .{1,60} (?:verantwortlich|zuständig) sein"),
                    Text.von("chat.weg.verantwortliche"),
                    Sprungziel.VERANTWORTLICHE,
                    false),
            new Weg(
                    Auftrag.muster(
                            "was hast du (?:heute |gestern |zuletzt |alles )?(?:gemacht|getan|geändert)",
                            ANFANG + "(?:öffne|zeige?)(?: mir)?(?: bitte)? " + VERLAUF + "(?: an)?",
                            ANFANG + "(?:zeige?)(?: mir)?(?: bitte)? die letzten änderungen(?: an)?",
                            ANFANG + VERLAUF + " (?:öffnen|zeigen|anzeigen|ansehen)",
                            "wo (?:ist|finde ich|steht) " + VERLAUF,
                            ANFANG + "(?:mach(?:e)?|nimm) (?:bitte )?" + AENDERUNG
                                    + " (?:bitte )?(?:wieder )?(?:rückgängig|zurück)",
                            ANFANG + AENDERUNG + " (?:wieder )?(?:rückgängig machen|zurücknehmen)"),
                    Text.von("chat.weg.verlauf"),
                    Sprungziel.VERLAUF,
                    false),
            new Weg(
                    Auftrag.muster(
                            PAPIERKORB,
                            ANFANG + "(?:öffne|zeige?|leere?)(?: mir)?(?: bitte)? " + PAPIERKORB + "(?: an)?",
                            ANFANG + PAPIERKORB + " (?:öffnen|zeigen|anzeigen|ansehen|leeren)",
                            "wo (?:ist|finde ich) " + PAPIERKORB,
                            "was (?:ist|liegt) (?:im|in unserem|in meinem) papierkorb",
                            ANFANG + "(?:hole?|stelle?|nimm) .{1,80} (?:aus dem papierkorb(?: zurück)?|wieder her)",
                            ANFANG + ".{1,80} (?:aus dem papierkorb (?:zurück)?(?:holen|nehmen)|wiederherstellen)",
                            "wo (?:sind|finde ich) (?:die |meine )?gelöschten? (?:dokumente|dateien|notizen)"),
                    Text.von("chat.weg.papierkorb"),
                    Sprungziel.PAPIERKORB,
                    false),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "(?:sortiere?|räume?|ordne) (?:bitte )?" + BESTAND + " (?:neu|um|auf)",
                            ANFANG + BESTAND + " (?:neu )?(?:umsortieren|sortieren|ordnen|aufräumen)",
                            ANFANG + "(?:nimm|mach(?:e)?) (?:bitte )?(?:das|die) (?:umsortieren|umsortierung)"
                                    + " (?:wieder )?(?:zurück|rückgängig)",
                            ANFANG + "(?:halte?|stoppe?) (?:bitte )?(?:das|die) (?:umsortieren|umsortierung)(?: an)?"),
                    Text.von("chat.weg.umsortieren"),
                    Sprungziel.UMSORTIEREN,
                    true),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "(?:öffne|starte|zeige?)(?: mir)?(?: bitte)? " + EINRICHTUNG,
                            ANFANG + EINRICHTUNG + " (?:öffnen|starten|fortsetzen|abschließen|zeigen|anzeigen)",
                            ANFANG + "(?:setze?|führe?) (?:bitte )?" + EINRICHTUNG + " fort",
                            "was (?:ist|muss) (?:noch|alles noch) (?:einzurichten|eingerichtet werden)",
                            "wo (?:ist|finde ich) " + EINRICHTUNG),
                    Text.von("chat.weg.einrichtung"),
                    Sprungziel.EINRICHTUNG,
                    true),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "(?:öffne|starte|zeige?|erstelle?|mach(?:e)?)(?: mir)?(?: bitte| jetzt)* "
                                    + SICHERUNG,
                            ANFANG + "(?:stelle?|richte?) (?:bitte )?" + SICHERUNG + " ein",
                            ANFANG + SICHERUNG
                                    + " (?:öffnen|starten|erstellen|machen|einrichten|einstellen|zeigen|anzeigen)",
                            "wann war die letzte (?:sicherung|datensicherung)",
                            "wann war das letzte backup",
                            "wo (?:ist|sind|finde ich) " + SICHERUNG),
                    Text.von("chat.weg.sicherung"),
                    Sprungziel.SICHERUNG,
                    true),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "(?:lege?|erstelle?) (?:bitte )?" + MOEBEL + "(?: [\\p{L}\\d -]{1,60})?(?: an)?",
                            ANFANG + MOEBEL + "(?: [\\p{L}\\d -]{1,60})? (?:anlegen|erstellen)",
                            ANFANG + "(?:öffne|zeige?|ändere|verwalte)(?: mir)?(?: bitte)? " + ABLAGEORTE + "(?: an)?",
                            ANFANG + ABLAGEORTE + " (?:öffnen|zeigen|anzeigen|ändern|verwalten|anlegen)",
                            "(?:welche ablageorte gibt es|wo (?:sind|finde ich) (?:die )?ablageorte)",
                            ANFANG + "(?:lege?|erstelle?) (?:bitte )?" + PAPIERREGEL + "(?: (?:fest|an))?",
                            ANFANG + "(?:öffne|zeige?|ändere)(?: mir)?(?: bitte)? " + PAPIERREGEL + "(?: an)?",
                            ANFANG + PAPIERREGEL + " (?:festlegen|anlegen|erstellen|zeigen|ändern|entfernen)",
                            ANFANG + "festlegen,? was in welchen (?:papier)?ordner gehört",
                            "was gehört in welchen papierordner"),
                    Text.von("chat.weg.ablageorte"),
                    Sprungziel.ABLAGEORTE,
                    false),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "(?:drucke?|erstelle?|mach(?:e)?)(?: mir| uns)?(?: bitte)? " + ETIKETT
                                    + "(?: aus)?",
                            ANFANG + ETIKETT + " (?:drucken|ausdrucken|erstellen|machen)"),
                    Text.von("chat.weg.etiketten"),
                    Sprungziel.ETIKETTEN,
                    false),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "(?:füge?|lege?|richte?|schließe?|binde?) (?:bitte )?" + QUELLE
                                    + " (?:hinzu|an|ein)",
                            ANFANG + QUELLE + " (?:hinzufügen|anlegen|einrichten|anschließen|anbinden)",
                            ANFANG + "überwache (?:bitte )?(?:einen|den) (?:neuen |weiteren )?ordner"
                                    + "(?: [\\p{L}\\d -]{1,60})?",
                            ANFANG + "(?:einen|den) (?:neuen |weiteren )?ordner(?: [\\p{L}\\d -]{1,60})? überwachen"),
                    Text.von("chat.weg.quellen"),
                    Sprungziel.QUELLEN,
                    true),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "lade? (?:bitte )?" + DATEI + " (?:hoch|rauf)",
                            ANFANG + DATEI + " (?:hochladen|hinzufügen|einlesen lassen)",
                            "ich (?:möchte|will|würde gerne?) " + DATEI + " hochladen"),
                    Text.von("chat.weg.hochladen"),
                    Sprungziel.EINGANG,
                    false),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "(?:verbinde?|füge?|richte?|binde?|trenne?|entferne?) (?:bitte )?" + POSTFACH
                                    + "(?: (?:hinzu|ein|an))?",
                            ANFANG + POSTFACH + " (?:verbinden|hinzufügen|einrichten|anbinden|trennen|entfernen)",
                            ANFANG + "(?:lies|lese?|rufe?) (?:bitte )?meine e-?mails(?: (?:ein|ab))?",
                            ANFANG + "meine e-?mails (?:einlesen|abrufen|lesen lassen)",
                            ANFANG + "(?:lies|lese?|hole?) (?:bitte )?(?:auch )?" + ALTE_MAILS + "(?: (?:ein|nach))?",
                            ANFANG + "(?:halte?|stoppe?|setze?) (?:bitte )?das (?:ein)?lesen " + ALTE_MAILS
                                    + "(?: (?:an|fort))?",
                            ANFANG + "das (?:ein)?lesen " + ALTE_MAILS + " (?:anhalten|stoppen|fortsetzen)",
                            "wie weit (?:bist du|ist die wühlmaus) mit " + ALTE_MAILS),
                    Text.von("chat.weg.postfach"),
                    Sprungziel.QUELLEN,
                    false),
            new Weg(
                    Auftrag.muster(
                            "welche " + MAILS + " hast du (?:nicht eingelesen|(?:heute |zuletzt )?übersprungen)",
                            ANFANG + "(?:öffne|zeige?)(?: mir)?(?: bitte)? (?:die |alle )?übersprungenen? " + MAILS
                                    + "(?: an)?",
                            ANFANG + "(?:die |alle )?übersprungenen? " + MAILS + " (?:öffnen|zeigen|anzeigen|ansehen)",
                            "wo (?:sind|finde ich|stehen) (?:die )?übersprungenen? " + MAILS,
                            ANFANG + "(?:überspringe?|ignoriere?) (?:bitte )?(?:immer |künftig )?(?:alle |die )?"
                                    + MAILS + "(?: (?:von|vom) .{1,60})?",
                            ANFANG + "(?:alle |die )?" + MAILS + "(?: (?:von|vom) .{1,60})? (?:immer |künftig )?"
                                    + "(?:überspringen|ignorieren)"),
                    Text.von("chat.weg.uebersprungen"),
                    Sprungziel.UEBERSPRUNGEN,
                    false),
            new Weg(
                    Auftrag.muster(
                            POSTAUSGANG,
                            ANFANG + "(?:öffne|zeige?)(?: mir)?(?: bitte)? " + POSTAUSGANG + "(?: an)?",
                            ANFANG + POSTAUSGANG + " (?:öffnen|zeigen|anzeigen|ansehen)",
                            "wo (?:ist|finde ich|stehen|sind) " + POSTAUSGANG,
                            "welche e-?mails (?:habe ich|hast du) (?:verschickt|gesendet|geschickt)",
                            "(?:wo|wie) (?:schreibe|verschicke|sende|schicke) ich (?:hier )?(?:eine )?e-?mails?",
                            ANFANG + "(?:verschicke?|schicke?|sende?) (?:bitte )?" + KEIN_FORMULAR
                                    + ".{1,100} per e-?mail(?: an .{1,60})?",
                            ANFANG + KEIN_FORMULAR
                                    + ".{1,100} per e-?mail (?:an .{1,60} )?(?:verschicken|schicken|senden)",
                            ANFANG + "(?:schreibe?|verfasse) (?:bitte )?(?:eine )?(?:neue )?e-?mail(?: an .{1,60})?",
                            ANFANG + "(?:eine )?(?:neue )?e-?mail(?: an .{1,60})? (?:schreiben|verfassen)"),
                    Text.von("chat.weg.postausgang"),
                    Sprungziel.POSTAUSGANG,
                    false),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "(?:hinterlege?|speichere?|ändere|lösche?|entferne?|zeige?|öffne|lade?)(?: mir)?"
                                    + "(?: bitte)? " + UNTERSCHRIFT + "(?: (?:an|hoch))?",
                            ANFANG + UNTERSCHRIFT
                                    + " (?:hinterlegen|speichern|ändern|löschen|entfernen|zeigen|hochladen|zeichnen)",
                            "wo (?:ist|finde ich) " + UNTERSCHRIFT,
                            "wo(?:für|zu) (?:hast du|wurde) " + UNTERSCHRIFT + " (?:verwendet|benutzt|eingesetzt)"),
                    Text.von("chat.weg.unterschrift"),
                    Sprungziel.UNTERSCHRIFT,
                    false),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "(?:richte?|schalte?|stelle?) (?:bitte )?" + WEBSUCHE + " (?:ein|an|aus|ab)",
                            ANFANG + WEBSUCHE + " (?:einrichten|einstellen|einschalten|anschalten|ausschalten"
                                    + "|abschalten|ändern)"),
                    Text.von("chat.weg.websuche"),
                    Sprungziel.WEBSUCHE,
                    true),
            new Weg(
                    Auftrag.muster(
                            ANFANG + "(?:weck(?:e|en)?|schalte|starte|richte) (?:bitte )?" + LLM_PC
                                    + "(?: (?:ein|an|auf))?",
                            ANFANG + LLM_PC
                                    + "(?: automatisch)? (?:(?:auf)?wecken|einschalten|anschalten|starten|einrichten)"),
                    Text.von("chat.weg.llmPc"),
                    Sprungziel.LLM_PC,
                    true),
            new Weg(
                    Auftrag.muster(
                            "welche (?:hintergrund)?(?:aufgaben|aufträge) sind (?:im hintergrund )?"
                                    + "(?:gescheitert|fehlgeschlagen)",
                            "(?:ist|sind) (?:im hintergrund )?(?:etwas|aufgaben|aufträge) (?:im hintergrund )?"
                                    + "(?:gescheitert|fehlgeschlagen)",
                            "was ist im hintergrund (?:gescheitert|fehlgeschlagen|schiefgegangen)",
                            ANFANG + "(?:öffne|zeige?|wiederhole?|starte|verwirf)(?: mir)?(?: bitte)? " + AUFGABEN
                                    + "(?: (?:an|noch einmal|neu|erneut))?",
                            ANFANG + AUFGABEN
                                    + " (?:noch einmal |neu |erneut )?(?:öffnen|zeigen|ansehen|wiederholen|starten|verwerfen)"),
                    Text.von("chat.weg.gescheiterteAufgaben"),
                    Sprungziel.GESCHEITERTE_AUFGABEN,
                    true),
            new Weg(
                    Auftrag.muster(
                            "einstellungen",
                            ANFANG + "(?:öffne|zeige?)(?: mir)?(?: bitte)? (?:die |deine )?einstellungen(?: an)?",
                            ANFANG + "(?:die )?einstellungen (?:öffnen|zeigen|anzeigen|ändern)",
                            "wo (?:sind|finde ich|stehen) (?:die |deine )?einstellungen"),
                    Text.von("chat.weg.einstellungen"),
                    Sprungziel.EINSTELLUNGEN,
                    false));

    private final JdbcClient jdbc;

    EinstellungenOeffnen(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<String> beispiele() {
        return List.of(
                "Öffne die Einstellungen.",
                "Wo sind die Einstellungen?",
                "Trag die Fristen in meinen Kalender ein",
                "Wie kommen die Fristen in den Kalender?",
                "Die Frist ist erledigt",
                "Wie kann ich mein Passwort ändern?",
                "Ändere mein Passwort auf [Passwort entfernt]",
                "Lege ein Konto für Lina an",
                "Lösche das Konto von Max",
                "Setze das Passwort von Max zurück",
                "Mach Max zum Verwalter",
                "Nimm Max die Verwalterrolle",
                "Wie kann ich die Rolle von Max ändern?",
                "Lege eine Gruppe für die Kinder an",
                "Erstelle eine neue Gruppe",
                "Lösche die Gruppe Eltern",
                "Nimm Max aus der Gruppe Eltern",
                "Wo kann ich Gruppen verwalten?",
                "Wo kann ich das LLM einstellen?",
                "Ändere den API-Schlüssel",
                "Wechsle die Ablage",
                "Was hast du gelernt?",
                "Zeig mir die Regeln",
                "Wo kann ich die Regeln ändern?",
                "Wofür bin ich verantwortlich?",
                "Wer kümmert sich um was?",
                "Zeig mir die Verantwortlichen",
                "Wo kann ich die Verantwortlichen für Rechnungen festlegen?",
                "Max soll sich um die Versicherungen kümmern",
                "Zeig mir den Verlauf",
                "Was hast du gemacht?",
                "Mach die letzte Änderung rückgängig",
                "Mach das rückgängig",
                "Kannst du die letzte Änderung rückgängig machen?",
                "Zeig mir den Papierkorb",
                "Was ist im Papierkorb?",
                "Hol Dokument 12 aus dem Papierkorb zurück",
                "Wo finde ich gelöschte Dokumente?",
                "Sortiere meinen Bestand um",
                "Kannst du die alten Dokumente neu ordnen?",
                "Nimm die Umsortierung zurück",
                "Zeig mir die Ablageorte",
                "Lege einen neuen Schrank im Keller an",
                "Wo kann ich die Ablageorte ändern?",
                "Lege eine Regel für einen Papierordner an",
                "Was gehört in welchen Papierordner?",
                "Drucke Etiketten für die Ordner",
                "Wie kann ich QR-Codes für meine Kisten drucken?",
                "Mach mir bitte ein Etikett für Ordner 5",
                "Füge eine neue Quelle hinzu",
                "Überwache einen neuen Ordner",
                "Wie kann ich einen Scanner anschließen?",
                "Wie kann ich Dateien hochladen?",
                "Ich möchte ein Dokument hochladen",
                "Wo kann ich einen ganzen Ordner hochladen?",
                "Verbinde mein Postfach",
                "Wie kann ich ein neues E-Mail-Postfach verbinden?",
                "Trenne mein Postfach bei GMX",
                "Kannst du meine E-Mails einlesen?",
                "Lies auch meine alten E-Mails ein",
                "Halte das Einlesen der alten E-Mails an",
                "Wie weit bist du mit meinen alten E-Mails?",
                "Hinterlege meine Unterschrift",
                "Wie kann ich meine Unterschrift ändern?",
                "Wofür hast du meine Unterschrift verwendet?",
                "Welche E-Mails hast du übersprungen?",
                "Zeig mir die übersprungenen E-Mails",
                "Überspringe Newsletter von Stadtwerke",
                "Öffne die Einrichtung",
                "Setze die Einrichtung fort",
                "Mach jetzt eine Sicherung",
                "Wann war die letzte Sicherung?",
                "Wo kann ich die Sicherung einrichten?",
                "Wo kann ich die Websuche einrichten?",
                "Schalte die Websuche aus",
                "Wo kann ich den LLM-PC einrichten?",
                "Wecke den LLM-PC",
                "Zeig mir die gescheiterten Aufgaben",
                "Was ist im Hintergrund gescheitert?",
                "Wiederhole die gescheiterten Aufträge");
    }

    @Override
    public @Nullable Hinweis zeigeWeg(Auftrag auftrag) {
        return WEGE.stream()
                .filter(weg -> auftrag.passtZu(weg.muster()))
                .findFirst()
                .map(weg -> weg.nurVerwalter() && !istVerwalter(auftrag)
                        ? new Hinweis(Text.von("chat.weg.nurVerwalter"), null)
                        : new Hinweis(weg.text(), weg.ziel()))
                .orElse(null);
    }

    private boolean istVerwalter(Auftrag auftrag) {
        return jdbc.sql("select rolle = 'verwalter' from person where id = ?")
                .param(auftrag.ich())
                .query(Boolean.class)
                .single();
    }
}
