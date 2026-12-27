---
stand: fertig
---

# Zugriff im Heimnetz

Wühlmaus antwortet nur Geräten im Heimnetz und solchen, die über ein VPN dort sind. Alle anderen bekommen keine Antwort, auch nicht die Anmeldeseite.

::: warning Trotzdem keine Portfreigabe
Gib Wühlmaus am Router nicht frei und stelle keinen Tunnel davor. Die Sperre ist nur ein zusätzliches Netz: Hinter einem Tunnel sieht Wühlmaus dessen Adresse und nicht, wer wirklich kommt.
:::

## Von unterwegs

Richte ein VPN in dein Heimnetz ein, zum Beispiel mit WireGuard. Viele Router können das selbst. Mit eingeschaltetem VPN rufst du dieselbe Adresse auf wie zu Hause.

## Einstellen

Diese Zeilen gehören in die `.env` im Ordner `deploy`, danach `docker compose up --detach --wait`.

**`WUEHLMAUS_NETZE`** nennt weitere Netze, mit Leerzeichen getrennt. Für Tailscale ist das zum Beispiel:

```sh
WUEHLMAUS_NETZE=100.64.0.0/10
```

**`WUEHLMAUS_NAMEN`** nennt eigene Namen, unter denen du das Gerät im Browser aufrufst, zum Beispiel `wuehlmaus.example`. Ohne Eintrag gehen IP-Adressen, einfache Namen wie `nas` und Namen, die auf `.local`, `.lan`, `.home`, `.internal`, `.home.arpa`, `.localdomain` oder `.fritz.box` enden.

**`WUEHLMAUS_IPV6=false`** brauchst du nur, wenn Docker beim Start das Netz `heimnetz` nicht anlegen kann und die Meldung „IPv6“ nennt.

## HTTPS mit eigener Domain

Damit sich Wühlmaus auf dem Handy als App installieren lässt und die Kamera geht, braucht sie HTTPS. Das übernimmt ein Reverse-Proxy im Heimnetz, zum Beispiel Nginx Proxy Manager oder Caddy, mit einem Zertifikat von Let's Encrypt über die DNS-Prüfung. Eine Portfreigabe ist dafür nicht nötig.

```sh
WUEHLMAUS_NAMEN=wuehlmaus.example
WUEHLMAUS_PROXY=192.168.178.20
```

**`WUEHLMAUS_PROXY`** ist die Adresse, mit der der Proxy bei Wühlmaus ankommt, immer eine einzelne und kein Netz. Nur ihm glaubt Wühlmaus, von welchem Gerät eine Anfrage kommt. Läuft er in Docker auf demselben Gerät, gib ihm und dem Container `frontend` ein gemeinsames Netz und dem Proxy darin eine feste Adresse.

## Docker verdeckt den Absender

Unter Windows und macOS, bei Docker ohne Root-Rechte und überall bei `localhost` sieht Wühlmaus statt des Absenders nur eine Adresse von Docker. Es kann dann nicht erkennen, ob jemand von außerhalb kommt, und lehnt ab. Diese Zeile lässt solche Zugriffe zu:

```sh
WUEHLMAUS_NETZE=docker
```

Trage sie nur ein, wenn dein Router keinen Zugriff aus dem Internet auf das Gerät erlaubt.

## Ausgesperrt?

1. Rufe Wühlmaus über die IPv4-Adresse des Geräts auf, nicht über einen Namen.
2. Sieh mit `docker compose logs frontend` nach, welche Adresse abgelehnt wurde. Sie steht am Anfang der Zeile, der Status ist 444 oder 403.
3. Berichtige oder entferne `WUEHLMAUS_NETZE`, `WUEHLMAUS_NAMEN` und `WUEHLMAUS_PROXY` in der `.env` und starte neu. Ohne diese Zeilen gilt wieder die Voreinstellung.

## Hinweis „Die Wühlmaus könnte aus dem Internet erreichbar sein“

Ein Verwalter sieht ihn, wenn Zugriffe von außerhalb kamen. Prüfe dann, ob dein Router eine Portfreigabe auf das Gerät hat. Sieben Tage nach dem letzten solchen Zugriff verschwindet der Hinweis.
