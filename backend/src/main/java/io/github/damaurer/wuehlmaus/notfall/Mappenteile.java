package io.github.damaurer.wuehlmaus.notfall;

import io.github.damaurer.wuehlmaus.ablage.Pruefsumme;
import io.github.damaurer.wuehlmaus.api.Abgelehnt;
import io.github.damaurer.wuehlmaus.api.Text;
import io.github.damaurer.wuehlmaus.datenbank.Zugriff;
import io.github.damaurer.wuehlmaus.dokumente.AusgegebeneMappen;
import io.github.damaurer.wuehlmaus.dokumente.Dokumente.Dokument;
import io.github.damaurer.wuehlmaus.notfall.Notfallmappen.Notfalleintrag;
import io.github.damaurer.wuehlmaus.notfall.Notfallmappen.Notfallmappe;
import io.github.damaurer.wuehlmaus.notfall.Notfallmappen.Themenliste;
import io.github.damaurer.wuehlmaus.personen.Konten;
import io.github.damaurer.wuehlmaus.personen.Konten.Mitglied;
import io.github.damaurer.wuehlmaus.texte.Seitenansicht;
import io.github.damaurer.wuehlmaus.texte.Seitenansicht.Inhalt;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Macht aus dem Teil einer Person oder aus allen freigegebenen ein PDF. Es liegt danach nirgends in der Wühlmaus. */
@Component
class Mappenteile {

    /** @param jpeg fehlt, wenn es nur den Text gibt */
    record Kopieseite(byte @Nullable [] jpeg, String text) {}

    /** @param vollstaendig sonst fehlt am Ende etwas */
    record Kopie(Dokument dokument, List<Kopieseite> seiten, boolean vollstaendig) {}

    record Teil(UUID person, String name, Notfallmappe mappe, List<Kopie> kopien) {}

    /** Dann hilft es, es später noch einmal zu versuchen. Bei allem anderen kommt statt des Bilds der Text hinein. */
    private static final Set<String> VORUEBERGEHEND =
            Set.of("dokument.fehler.ordnerNichtErreichbar", "dokument.fehler.vielZuTun");

    private final Notfallmappen mappen;
    private final Notfalleintraege eintraege;
    private final Seitenansicht ansicht;
    private final Konten konten;
    private final AusgegebeneMappen ausgegebene;
    private final Clock uhr;

    Mappenteile(
            Notfallmappen mappen,
            Notfalleintraege eintraege,
            Seitenansicht ansicht,
            Konten konten,
            AusgegebeneMappen ausgegebene,
            Clock uhr) {
        this.mappen = mappen;
        this.eintraege = eintraege;
        this.ansicht = ansicht;
        this.konten = konten;
        this.ausgegebene = ausgegebene;
        this.uhr = uhr;
    }

    /** Namen aller, deren Teil in der Mappe des Haushalts steht. */
    List<String> imHaushalt() {
        Map<UUID, String> namen = namen();
        return Zugriff.alsDienst(eintraege::freigegebene).stream()
                .map(person -> namen.getOrDefault(person, "?"))
                .toList();
    }

    byte[] eigene(UUID ich) throws IOException {
        Notfallmappe mappe = mappen.zeige(ich);
        if (!mappe.eingerichtet()) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("notfall.fehler.nichtEingerichtet"));
        }
        String name = namen().getOrDefault(ich, "?");
        return merke(Mappendruck.pdf(List.of(teil(ich, name, mappe)), false, LocalDate.now(uhr)));
    }

    /** Jeder Teil entsteht mit den Rechten der Person, der er gehört. So steht darin nur, was sie selbst freigegeben hat. */
    byte[] haushalt() throws IOException {
        Map<UUID, String> namen = namen();
        List<Teil> teile = new ArrayList<>();
        for (UUID person : Zugriff.alsDienst(eintraege::freigegebene)) {
            Teil teil = Zugriff.alsPerson(
                    person, () -> teil(person, namen.getOrDefault(person, "?"), mappen.zeige(person)));
            if (teil.mappe().haushalt()) {
                teile.add(teil);
            }
        }
        if (teile.isEmpty()) {
            throw new Abgelehnt(HttpStatus.CONFLICT, Text.von("notfall.fehler.niemandFreigegeben"));
        }
        return merke(Mappendruck.pdf(teile, true, LocalDate.now(uhr)));
    }

    /** Bevor sie das Backend verlässt, siehe {@link AusgegebeneMappen}. */
    private byte[] merke(byte[] pdf) throws IOException {
        ausgegebene.merke(Pruefsumme.uebertrage(new ByteArrayInputStream(pdf), OutputStream.nullOutputStream()));
        return pdf;
    }

    private Map<UUID, String> namen() {
        return konten.mitglieder().stream().collect(Collectors.toMap(Mitglied::id, Mitglied::name));
    }

    private Teil teil(UUID person, String name, Notfallmappe mappe) throws IOException {
        List<Kopie> kopien = new ArrayList<>();
        for (Themenliste liste : mappe.themen()) {
            for (Notfalleintrag eintrag : liste.eintraege()) {
                if (eintrag.kopie()) {
                    kopien.add(kopie(person, eintrag.dokument()));
                }
            }
        }
        return new Teil(person, name, mappe, kopien);
    }

    private Kopie kopie(UUID person, Dokument dokument) throws IOException {
        Inhalt inhalt = ansicht.inhalt(person, dokument.nummer());
        // Seit dem Einschalten kann eine längere Fassung dazugekommen sein.
        int anzahl = Math.min(inhalt.seiten(), Notfallmappen.KOPIE_SEITEN);
        List<Kopieseite> seiten = new ArrayList<>();
        for (int nr = 1; nr <= anzahl; nr++) {
            boolean alsBild = inhalt.alsBild() && (inhalt.rechnungsseite() == null || inhalt.rechnungsseite() != nr);
            seiten.add(new Kopieseite(
                    alsBild ? bild(person, dokument.nummer(), nr) : null,
                    ansicht.seite(person, dokument.nummer(), nr).text()));
        }
        return new Kopie(dokument, seiten, anzahl > 0 && anzahl == inhalt.seiten() && !inhalt.unvollstaendig());
    }

    /** @return {@code null}, wenn sich die Seite nicht zeigen lässt oder die Datei verschwunden ist */
    private byte @Nullable [] bild(UUID person, long nummer, int nr) throws IOException {
        try {
            return ansicht.bild(person, nummer, nr);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Beim Zeichnen der Kopien abgebrochen");
        } catch (Abgelehnt e) {
            if (VORUEBERGEHEND.contains(e.text().schluessel())) {
                throw e;
            }
            return null;
        }
    }
}
