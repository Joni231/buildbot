# Bau-Bot (Litematica-Builder) 3.0.0

Fabric-Mod für **Minecraft 26.3 (Java Edition)**.

Baut .litematic-Schematics im Überlebensmodus Layer für Layer nach. **Taste B:** Menü öffnen.

## ⬇️ Download

**[Alle Downloads (Mod + Meteor-Addon)](https://github.com/Joni231/buildbot/releases/latest)**

Direkt die normale Mod:
**[buildbot-3.0.0.jar herunterladen](https://github.com/Joni231/buildbot/raw/main/download/buildbot-3.0.0.jar)**

(Die Datei liegt im Ordner [`download/`](download/).)

## Meteor-Addon

Du nutzt **[Meteor Client](https://meteorclient.com)**? Dann nimm statt der normalen Mod die **Meteor-Addon-Version** (`buildbot-meteor-….jar`, gleicher Download-Link oben unter „Releases“). Im Meteor-Menü findest du sie in der Kategorie **„Bau-Bot“** als Modul **`build-bot`**. Einschalten öffnet das Bau-Menü. Ausschalten = Bot stoppt.

Für das Addon brauchst du Meteor Client für 26.3 und die Fabric API im Mods-Ordner. Nicht zusammen mit der normalen Mod benutzen.

## Installieren

1. [Fabric Loader](https://fabricmc.net/use/installer/) für Minecraft 26.3 installieren.
2. [Fabric API](https://modrinth.com/mod/fabric-api) für 26.3 herunterladen.
3. `buildbot-3.0.0.jar` und die Fabric-API-Datei in den Ordner `%appdata%\.minecraft\mods` legen.
4. Im Minecraft-Launcher das Fabric-Profil starten.

Benötigt Java 25.

Ausführliche Anleitung: [ANLEITUNG.txt](ANLEITUNG.txt)

## Selbst bauen

```
gradlew.bat build
```

Die fertige Mod liegt danach in `build/libs/`.

> Hinweis: Viele Server verbieten Bots und Client-Hilfen. Nutzung auf eigene Verantwortung.
