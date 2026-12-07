# QR-Kartenspiel

Karten mit QR-Code scannen. Spotify-Songs laufen verdeckt, ohne dass Titel oder Interpret auf dem Bildschirm erscheinen. YouTube-Videos laufen direkt in der App.

Es gibt zwei Varianten. Beide haben dieselbe Oberfläche:

| | Web-App (`docs/index.html`) | Android-App (`android/`) |
|---|---|---|
| Läuft auf | iPhone und Android, im Browser | Android |
| Spotify | Spotify-App wird ferngesteuert (Spotify Connect). Nach längerer Pause muss man die Spotify-App kurz öffnen und zurückkommen. | Direkte Verbindung zur Spotify-App im Hintergrund, man bleibt in der App |
| YouTube | im Browser eingebettet | in der App eingebettet, Vollbild möglich |

Funktionen: Start an einer zufälligen Stelle, automatischer Stopp nach X Sekunden, Pause, Stopp, „Von vorn“, „Nächste Karte“. Alles stellst du in den Einstellungen (Zahnrad) ein.

**Was trotzdem zu sehen ist:** Spotify zeigt den laufenden Song in der Benachrichtigung und auf dem Sperrbildschirm an. Das kann keine fremde App abschalten. Also: Benachrichtigungsleiste nicht herunterziehen.

---

## Einrichtung (einmalig, ca. 30 Minuten)

Du brauchst: ein kostenloses GitHub-Konto und dein Spotify-Premium-Konto.

### 1. Projekt auf GitHub hochladen

1. Auf github.com anmelden, oben rechts **+ → New repository**.
2. Name: `qr-kartenspiel`, Sichtbarkeit **Public** (sonst geht GitHub Pages im Gratis-Konto nicht). **Create repository**.
3. Auf der leeren Seite **uploading an existing file** anklicken und den **Inhalt** des entpackten Ordners `qr-kartenspiel` hineinziehen (die Ordner `android`, `docs`, `.github` und die Dateien `README.md`, `.gitignore`). **Commit changes**.

   Der Ordner `.github` ist auf manchen Computern versteckt (Mac: im Finder `Cmd + Shift + .` drücken). Fehlt er nach dem Hochladen, lege die Datei von Hand an: **Add file → Create new file**, als Namen `.github/workflows/android.yml` eintippen und den Inhalt der Datei hineinkopieren.

### 2. Web-App online stellen (GitHub Pages)

1. Im Repository **Settings → Pages**.
2. Bei *Source* „Deploy from a branch“, Branch **main**, Ordner **/docs**, **Save**.
3. Nach ein bis zwei Minuten steht oben die Adresse, etwa `https://DEINNAME.github.io/qr-kartenspiel/`. Diese Adresse brauchst du gleich.

### 3. Signaturschlüssel als Secret hinterlegen

Die App wird mit einem festen Schlüssel signiert, damit Spotify sie wiedererkennt. Den Schlüssel bekommst du als separate Datei, er gehört **nicht** ins Repository.

1. Im Repository **Settings → Secrets and variables → Actions → New repository secret**.
2. Name: `KEYSTORE_BASE64`
3. Wert: den kompletten Inhalt der Datei `KEYSTORE_BASE64.txt` hineinkopieren. **Add secret**.

Hebe `release.keystore` gut auf. Ohne ihn kannst du keine Updates derselben App mehr installieren.

### 4. App bei Spotify anmelden

1. Auf <https://developer.spotify.com/dashboard> mit deinem Spotify-Konto anmelden, Nutzungsbedingungen bestätigen.
2. **Create app**:
   - *App name*: QR-Kartenspiel, *App description*: Privates Kartenspiel
   - *Redirect URIs* (beide hinzufügen, jeweils mit **Add**):
     - deine Pages-Adresse aus Schritt 2, genau so mit `/` am Ende, z. B. `https://DEINNAME.github.io/qr-kartenspiel/`
     - `qrkartenspiel://callback`
   - *Which API/SDKs are you planning to use?*: **Web API** und **Android** ankreuzen
   - *Android package*: Package name `de.qrkarten.spiel`, SHA1-Fingerabdruck aus der Datei `SHA1.txt`
   - Bedingungen akzeptieren, **Save**.
3. In der App-Übersicht unter *Basic Information* die **Client ID** kopieren.
4. Unter **User Management** deine eigene Spotify-E-Mail-Adresse eintragen (und die von bis zu vier weiteren Personen, die mitspielen sollen, falls sie ein eigenes Konto verbinden).

Spotify erlaubt im Entwicklermodus höchstens 5 Konten pro App, und der Besitzer der App braucht Premium. Für dich reicht das.

### 5. Android-App bauen und installieren

1. Nach dem Hochladen (oder unter **Actions → Android-App bauen → Run workflow**) baut GitHub die App, das dauert etwa 5 Minuten. Ein grüner Haken heißt fertig.
2. Auf dem Handy die Repository-Seite öffnen, rechts **Releases**, neueste Version, **QR-Kartenspiel.apk** herunterladen.
3. Datei öffnen. Android fragt, ob der Browser Apps installieren darf: erlauben, installieren.
4. App öffnen, Client ID eintragen, **Mit Spotify verbinden**. Beim ersten Mal öffnet sich kurz ein Spotify-Fenster zur Zustimmung.
5. Kamera erlauben, Karte scannen.

Jede Änderung im Ordner `android` oder `docs` baut automatisch eine neue Version.

### 6. iPhone (Web-App)

1. In Safari die Pages-Adresse öffnen (die mit `/` am Ende, genau wie im Spotify-Dashboard eingetragen).
2. Zahnrad → Client ID eintragen → **Mit Spotify verbinden**, anmelden, zustimmen.
3. Die Spotify-App einmal öffnen (sonst ist das Handy für Spotify nicht „erreichbar“), dann zurück in Safari.
4. Karte scannen. Meldet die Seite, Spotify sei nicht bereit: auf **Spotify-App öffnen** tippen und zurückkehren, der Song startet dann von selbst.

Über **Teilen → Zum Home-Bildschirm** bekommst du ein Symbol. Klappt die Spotify-Anmeldung darüber nicht, melde dich einmal direkt in Safari an.

---

## Play Store (optional)

- Einmalig 25 US-Dollar für ein Entwicklerkonto in der Play Console, mit Identitätsprüfung.
- Für dich allein reicht der Track **Interner Test**: bis zu 100 Tester per E-Mail, ohne Prüfung. Danach installierst du die App über einen Link ganz normal aus dem Play Store, inklusive automatischer Updates.
- Ein öffentlicher Eintrag (Produktion) verlangt bei neuen privaten Konten vorher einen geschlossenen Test mit mindestens 12 Testern über 14 Tage.
- Hochladen musst du die Datei **QR-Kartenspiel-PlayStore.aab** aus dem Release.
- **Wichtig:** Google signiert Play-Store-Apps mit einem eigenen Schlüssel neu. In der Play Console unter **Testen und veröffentlichen → App-Integrität → App-Signatur** steht der SHA-1 des „App-Signaturschlüssels“. Den trägst du im Spotify-Dashboard **zusätzlich** ein (bei Android package einfach einen zweiten Fingerabdruck hinzufügen). Sonst verbindet sich die Play-Store-Version nicht mit Spotify.

---

## Lokal in Android Studio bauen (statt GitHub)

1. Ordner `android` in Android Studio öffnen.
2. `release.keystore` nach `android/app/` kopieren.
3. `spotify-app-remote-release-0.8.0.aar` von <https://github.com/spotify/android-sdk/releases> (Version v0.8.0) nach `android/app/libs/` legen.
4. Bauen und aufs Handy spielen.

## Hilfe bei Fehlern

| Meldung | Lösung |
|---|---|
| „Spotify hat die Verbindung abgelehnt“ | Im Dashboard Paketname `de.qrkarten.spiel`, SHA1 und Redirect URI `qrkartenspiel://callback` prüfen, Konto unter User Management eintragen |
| „INVALID_CLIENT: Invalid redirect URI“ (Web) | Die Adresse im Browser muss exakt der im Dashboard entsprechen, inklusive `/` am Ende |
| „Die Spotify-App ist gerade nicht bereit“ (Web) | Spotify-App kurz öffnen, zurückkommen |
| Video zeigt „Fehler 153“ oder „nicht verfügbar“ | Beim Hochladen auf YouTube „Einbetten zulassen“ aktiviert lassen. Ungelistete Videos funktionieren, private nicht |
| Build auf GitHub rot | Unter Actions den Lauf öffnen, Fehlertext kopieren und mir schicken |
