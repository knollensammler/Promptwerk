# Promptwerk für Android

Eine lokale Werkstatt für Prompts, Textbausteine, Notizen, Projektideen und Entwürfe.
Die Android-Version 3.5 wird als Open-Source-App zur freien Weiterentwicklung unter MIT bereitgestellt.

## Download

**Promptwerk 3.5 (versionCode 21):** [Originalsignierte APK herunterladen](https://gsgev.org/apps/Promptwerk-3.5.apk).

Version 3.3 darf wegen eines Fehlers bei gleichzeitiger Synchronisation nicht mehr für Drive-Sync verwendet werden. Der Server weist das alte Syncprotokoll zum Schutz der Daten zurück. Bitte auf allen verbundenen Android-Geräten aktualisieren und die Webversion neu laden.

Die App über die vorhandene Installation aktualisieren.
Android ab 8.0 (API 26). Vor einem Update eine externe Sicherung anlegen und die bestehende App nicht deinstallieren.

SHA-256 der originalsignierten APK:
`a2d466c5011020907c2aa84bb251ea064b57f5801796d0fcd473b7fc52258d22`

Originalzertifikat SHA-256:
`8070096d1f615edc751a794e661929d2fc302e588dc067bcb2db61fba052038d`

## Entwickeln

Benötigt: JDK 21, Android SDK 35 mit Build Tools 35.0.0 und Gradle 8.13.
`local.properties` mit dem eigenen `sdk.dir` anlegen oder `ANDROID_HOME` setzen.

```sh
gradle testProductionDebugUnitTest
gradle assembleProductionDebug
gradle lintProductionRelease
```

Der Debugbuild benötigt den privaten Originalsignierer nicht. Er kann wegen der anderen Signatur nicht über die Original-App installiert werden. Für getrennte Entwicklungsinstallationen `applicationId` in der eigenen Kopie ändern; eigene Daten zuvor sichern.

Die Releasekonfiguration verweist absichtlich auf einen nicht mitgelieferten `signing.p12` und die Umgebungsvariable `PROMPTWERK_STORE_PASSWORD`. Eigene Releases benötigen einen eigenen Signierer. Niemals private Schlüssel oder Kennwörter in Git veröffentlichen. Es wird kein Ersatz für den Originalsignierer erzeugt.

Die Produktvariante `production` verwendet die ursprünglichen GsG-Endpunkte. Der optionale persönliche Google-Drive-Sync benötigt diese Gegenstelle, eigenes Nutzer-OAuth und die bewusste Verbindung des persönlichen Google-Kontos. Die Google-OAuth-App ist seit dem 15.11.2026 für externe Nutzer im Produktionsstatus veröffentlicht; eine Aufnahme als Testnutzer ist nicht mehr erforderlich. Das öffentliche Repository enthält die Android-App, keinen öffentlich betriebenen Backenddienst und keine Garantie für dessen dauerhaften Zugang. Für unabhängige Forks eigene Backend-/OAuth-Infrastruktur einrichten und `DRIVE_BASE` ändern. Lokale Nutzung und Android-Sicherungen bleiben möglich.

## Prüfstand des Originals

104 Android-/Robolectric-Tests, Releasebuild und Lint wurden vor Veröffentlichung geprüft. Ein Build-/Unit-Testnachweis ersetzt keinen physischen Android-Gerätetest. Installation, Energiespar- und Hintergrundverhalten können je Gerät abweichen.

## Mitwirken

Fehlerberichte bitte mit Android-Version, erwarteter und tatsächlicher Wirkung sowie reproduzierbaren Schritten beschreiben. Keine privaten Prompts, Sicherungen, Schlüssel oder Tokens in Issues hochladen. Weiterentwicklungen sind willkommen; eigene Distributionen bitte klar als solche kennzeichnen.

Siehe [LICENSE](LICENSE) und [NOTICE.md](NOTICE.md).

## Neu in 3.5

- Eigene Liste und Editor für Notizen mit Kopieren, Bearbeiten, Anpinnen, Anhängen und Archiv.
- Standardanbieter und Prompt-Ausnahmen für ChatGPT, Claude, Gemini, Grok und andere Anbieter.
- Leeren der Suche per Klick, altersbasierte Bereinigung und Auswahl nach Projekt, Alter und Suchbegriff.
- Optionale Zeichen-, Token- und Kostenschätzung. Modellpreise stammen aus Models.dev, der USD/EUR-Referenzkurs von der EZB.
- Optionaler Abruf bestätigter API-Kosten bei OpenAI, Claude und Grok. Bei Grok sind je nach Berechtigung auch Prepaid-Guthaben und Nachbuchungen verfügbar. Abrechnungsschlüssel bleiben für Folgeabrufe in der laufenden Sitzung im Arbeitsspeicher. Persönliche Chat-Abos und Gemini-Abrechnungsdaten werden derzeit nicht abgerufen.
- Skill-Creator mit SKILL.md und optionalen Referenzdateien im ZIP.

Die [Webversion](https://gsgev.org/promptwerk/app.php) bietet diese Funktionen ebenfalls. Der persönliche Drive-Abgleich verwendet weiterhin Protokoll 2. Ältere Clients können ohne das Notizen-Update mit ihren vorhandenen Prompts und Bausteinen arbeiten.

## Sync-Reparatur 3.4

- Fehlende Einträge in einem lokalen Zwischenstand lösen keine Drive-Löschungen mehr aus. Nur eine ausdrückliche Löschbestätigung stellt einen Löschauftrag in die Warteschlange.
- Hintergrundabrufe und Änderungen im geöffneten Editor behalten die tatsächlich angezeigte Ausgangsrevision. Gleichzeitige Änderungen bleiben als Konfliktkopien erhalten.
- Die Migration alter Warteschlangen nimmt unbeabsichtigte Löschvormerkungen zurück. Bestehende lokale Inhalte und Anhänge bleiben erhalten.
- Die geöffnete App gleicht alle 30 Sekunden ab; Android kann Aufgaben im Hintergrund weiterhin verzögern.
- „Prompt übergeben“ sendet Text gezielt über Android an die ChatGPT-App und hält ihn zusätzlich in der Zwischenablage bereit. Der ursprüngliche Entwurf bleibt wiederherstellbar. Ob die installierte ChatGPT-Version den Text direkt in ihrem Eingabefeld übernimmt, muss auf einem echten Gerät geprüft werden; ein erzwungenes Einfügen oder automatisches Absenden wird nicht versprochen.

Die Webversion 1.3 nutzt dasselbe geschützte Protokoll. Lokale Originale bleiben bei der Übernahme in Drive erhalten. Vor dem ersten Schreiben mit dem neuen Protokoll legt der Server eine separate Sicherung des vorhandenen Manifests im persönlichen Drive an. Neue Löschmarken bewahren den gelöschten Text für eine mögliche Wiederherstellung. Vorhandene Daten werden durch das Update nicht automatisch aus älteren Drive-Versionen zurückgeschrieben.
