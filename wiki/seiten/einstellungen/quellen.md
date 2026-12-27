---
stand: teilweise
---

# Quellen

Unter „Quellen“ legst du fest, woher neue Dokumente kommen. Bei jeder Quelle steht, wann Wühlmaus zuletzt nachgesehen hat und ob es ein Problem gibt. Jede lässt sich einzeln abschalten.

Überwachte Ordner richtet der Verwalter ein. Postfächer verbindet jede Person selbst.

## Scanner anschließen

1. Tippe unter „Quellen“ auf „Quelle hinzufügen“ und wähle „Neuer Ordner im Eingang“. Nenne ihn zum Beispiel „Scanner von Alex“.
2. Lege fest, wem gehört, was dort ankommt: einer Person, allen gemeinsam, oder nach Inhalt entscheiden. Am sichersten ist ein Ordner je Person. Dann sieht nur sie die Dokumente, bis sie eingeordnet sind.
3. Gib den Ordner im Heimnetz frei. Er liegt in der [Dateiablage](/einstellungen/speicherort) unter `Eingang`, dafür muss sie ein eigener Ordner sein und kein Docker-Volume. Der Scanner braucht Schreibrecht.
4. Trage die Freigabe am Scanner als Ziel ein.

Wühlmaus holt jede neue Datei nach etwa einer halben Minute ab und legt sie ins Archiv.

## Vorhandene Ordner überwachen

Für Fotosicherung, Downloads und alles, was an seinem Platz bleiben soll. Wühlmaus liest hier nur.

1. Trage in der `.env` den Ordner ein, unter dem sie alle liegen: `WUEHLMAUS_QUELLEN=/mnt/nas/quellen`
2. Führe `docker compose up --detach --wait` aus. Unter Linux muss die Kennung 10001 den Ordner lesen dürfen.
3. Tippe auf „Quelle hinzufügen“, „Vorhandener Ordner“ und wähle den Unterordner.

Diese Dateien gehören nicht zur [Sicherung](/start/aktualisieren-sichern).

## Postfächer

Wühlmaus liest Rechnungen und andere Belege aus deinen Postfächern. Dort bleibt alles, wie es ist, auch ungelesene Nachrichten bleiben ungelesen.

1. Schalte beim Anbieter IMAP ein, falls es dafür einen Schalter gibt.
2. Erzeuge dort ein App-Passwort, meist unter „Sicherheit“. Es gilt nur für Wühlmaus. Anbieter ohne App-Passwörter nehmen das normale.
3. Tippe unter „Quellen“ auf „Postfach verbinden“ und trage Adresse und Passwort ein.
4. Wähle, wer die Dokumente daraus sieht: „Nur ich“ oder „Alle Personen“.
5. Tippe auf „Anmelden und verbinden“.

| Anbieter | Was du brauchst |
| --- | --- |
| GMX, WEB.DE, Gmail, Telekom, Freenet, iCloud, Yahoo, AOL, Posteo, mailbox.org | Adresse und Passwort |
| Andere mit IMAP | zusätzlich den IMAP-Server |
| Outlook und Hotmail | geht noch nicht, Microsoft nimmt keine Passwörter mehr an |

Mit echten Konten dieser Anbieter ist die Anbindung noch nicht erprobt.

**Was ins Archiv kommt:** lesbare Anhänge und Nachrichten, die selbst ein Beleg sind, etwa eine Bestellbestätigung mit Betrag. Spam, Papierkorb und Entwürfe liest Wühlmaus nicht.

**Übersprungene E-Mails:** Werbung und Newsletter bleiben draußen. Bei jedem Postfach steht, wie viele es sind und warum. Mit „Doch einlesen“ holst du eine nach. Unter „Absender merken“ legst du fest, dass E-Mails einer Adresse immer eingelesen oder immer übersprungen werden.

**Ältere E-Mails** holt Wühlmaus im Hintergrund nach, die neuesten zuerst. Bei großen Postfächern dauert das Tage. Mit „Ältere anhalten“ machst du eine Pause, Neues kommt weiter an.

**Wer was sieht:** Dein Postfach siehst nur du, auch der Verwalter nicht. Bei „Alle Personen“ sehen die anderen zum Dokument auch Absender, Betreff und Datum, nie die ganze Nachricht.

**Senden erlauben** ist ab Werk aus. Du brauchst es, um [E-Mails zu beantworten oder zu verschicken](/benutzung/emails).

**Trennen** löscht das Passwort, die Dokumente bleiben. Für den ganzen Haushalt schaltet der Verwalter Postfächer mit `WUEHLMAUS_ABHOLER=0` in der `.env` ab.

## Kontoumsätze

Lade die Umsätze bei deiner Bank als CAMT oder CSV herunter und lege sie in einen überwachten Ordner, am besten je Person einen. Überschneidungen schaden nicht. Bei CSV fragt Wühlmaus einmal je Bank, welche Spalte was bedeutet. Was daraus entsteht, steht unter [Überblick im Alltag](/benutzung/alltag#kontobewegungen).

## Geplant: Cloud-Speicher

Google Drive, OneDrive, Dropbox und WebDAV, etwa Nextcloud, kann Wühlmaus noch nicht selbst abrufen. Bis dahin hilft ein Umweg: Gleiche den Ordner mit dem Programm des Anbieters auf das Gerät ab und überwache ihn als vorhandenen Ordner. Für iCloud Drive bleibt das voraussichtlich auch später der empfohlene Weg.
