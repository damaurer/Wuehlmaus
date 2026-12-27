package io.github.damaurer.wuehlmaus.personen;

import io.github.damaurer.wuehlmaus.datenbank.Geraetebefehl;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Befehl am Gerät: gibt einem Verwalterkonto ein neues vorläufiges Passwort und hebt eine Sperre auf. */
public final class Zugangsbefehl {

    /** So heißt er in der Befehlszeile. */
    public static final String NAME = "zugang-wiederherstellen";

    private record Verwalter(UUID id, String name, String anmeldename, boolean aktiv) {}

    private final JdbcClient jdbc;
    private final TransactionTemplate transaktion;
    private final Sitzungen sitzungen;
    private final Passwoerter passwoerter = new Passwoerter();

    private Zugangsbefehl(DataSource datenbank) {
        jdbc = JdbcClient.create(datenbank);
        transaktion = new TransactionTemplate(new JdbcTransactionManager(datenbank));
        sitzungen = new Sitzungen(jdbc);
    }

    /** @return ob ein Konto wieder zugänglich ist */
    public static boolean fuehreAus() throws IOException {
        return Geraetebefehl.fuehreAus(datenbank -> new Zugangsbefehl(datenbank).frageUndSetzeZurueck());
    }

    private boolean frageUndSetzeZurueck() throws IOException {
        List<Verwalter> alle = jdbc.sql(
                        "select id, name, anmeldename, aktiv from person where rolle = 'verwalter' order by id")
                .query(Verwalter.class)
                .list();
        if (alle.isEmpty()) {
            System.out.println("Es gibt noch kein Konto. Öffne die Wühlmaus im Browser und lege das erste an.");
            return false;
        }
        System.out.println("Konten mit der Rolle Verwalter:");
        for (int i = 0; i < alle.size(); i++) {
            Verwalter einer = alle.get(i);
            System.out.printf(
                    "  %d  %s, Anmeldename: %s%s%n",
                    i + 1, einer.name(), einer.anmeldename(), einer.aktiv() ? "" : " (gesperrt)");
        }
        System.out.println("Das gewählte Konto bekommt ein neues Passwort und wird überall abgemeldet.");
        System.out.print("Nummer des Kontos, zum Abbrechen nur die Eingabetaste: ");
        System.out.flush();
        Verwalter gewaehlt = waehle(alle);
        if (gewaehlt == null) {
            System.out.println("Es ist nichts geändert.");
            return false;
        }

        String passwort = Zufallsgeheimnis.neu();
        if (!setzeZurueck(gewaehlt.id(), passwoerter.verschluessele(passwort))) {
            System.out.println("Dieses Konto ist kein Verwalter mehr. Es ist nichts geändert.");
            return false;
        }
        System.out.println();
        System.out.println("Anmeldename:            " + gewaehlt.anmeldename());
        System.out.println("Vorläufiges Passwort:   " + passwort);
        System.out.println();
        System.out.println("Es wird nur dieses eine Mal angezeigt. Melde dich damit im Browser an.");
        System.out.println("Dort legst du gleich ein eigenes fest.");
        return true;
    }

    private static Verwalter waehle(List<Verwalter> alle) throws IOException {
        var eingabe = new BufferedReader(
                new InputStreamReader(System.in, Charset.forName(System.getProperty("stdin.encoding", "UTF-8"))));
        String zeile = eingabe.readLine();
        return IntStream.range(0, alle.size())
                .filter(i -> zeile != null && zeile.strip().equals(String.valueOf(i + 1)))
                .mapToObj(alle::get)
                .findFirst()
                .orElse(null);
    }

    private boolean setzeZurueck(UUID id, String hash) {
        return Boolean.TRUE.equals(transaktion.execute(status -> {
            boolean gesperrt = jdbc.sql("select not aktiv from person where id = ? for update")
                    .param(id)
                    .query(Boolean.class)
                    .optional()
                    .orElse(false);
            int geaendert = jdbc.sql("""
                            update person set passwort_hash = ?, passwort_vorlaeufig = true, aktiv = true
                             where id = ? and rolle = 'verwalter'
                            """).params(hash, id).update();
            if (geaendert == 0) {
                return false;
            }
            sitzungen.beendeAlle(id);
            Anbieteranmeldung.loese(jdbc, id);
            if (gesperrt) {
                protokolliere("konto_entsperrt", id);
            }
            protokolliere("passwort_zurueckgesetzt", id);
            return true;
        }));
    }

    /** Ohne {@code person_id}: Am Gerät ist niemand angemeldet. Daran erkennt {@link Konten} den Befehl. */
    private void protokolliere(String art, UUID betroffen) {
        jdbc.sql("insert into protokoll (art, betroffene_person_id) values (?, ?)")
                .params(art, betroffen)
                .update();
    }
}
