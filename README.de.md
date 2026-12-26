![Valcoba CPI Routing](docs/images/banner.png)

# Valcoba CPI Routing

[English](README.md) | Deutsch

Ein Eingang für alle IDocs und einer für alle ABAP-Proxys. Euer SAP-System braucht nur eine Verbindung, und die SAP Cloud Integration findet den passenden Integration Flow selbst. Für eine neue Schnittstelle deployt ihr einen neuen Flow. Der Eingang und die Verbindung im SAP bleiben, wie sie sind.

- **SAP muss nicht warten:** IDocs werden zuerst gespeichert und danach zugestellt.
- **Nichts verschwindet still:** `No integration flow is deployed at /idoc/MATMAS05` statt einer grünen Nachricht.
- **Versucht es erneut, aber nicht ewig:** Nach einer Grenze, die ihr festlegt, wird ein IDoc oder ein asynchroner Proxy geparkt, und die Nachricht schlägt endgültig fehl. So merkt es auch euer Alerting.
- **SAP muss nichts noch einmal schicken:** Ursache beheben, Resend-Flow deployen, und alle geparkten Nachrichten gehen an ihr Ziel.
- **Leicht zu finden:** IDoc-Nummer, Nachrichtentyp, Sender und Empfänger lassen sich im Monitoring suchen.

## So funktioniert es

| Eingang | Adresse des Ziel-Flows | Zustellung |
| --- | --- | --- |
| Valcoba IDoc Router | `/idoc/ORDERS05` | gespeichert, mit Wiederholungen |
| Valcoba Proxy Router Async | `/proxy/OrderCreate_Out` | gespeichert, mit Wiederholungen |
| Valcoba Proxy Router Sync | `/proxy/OrderCreate_Out` | sofort, die Antwort geht zurück ans SAP |

Euer eigener Flow beginnt mit einem **ProcessDirect**-Sender und dieser Adresse. Mehr braucht es nicht.

## Einrichten

1. Legt in der Cloud Integration ein Paket an und fügt [die ZIP-Dateien](package) über **Add > Script Collection** oder **Integration Flow** und **Upload** hinzu: zuerst die Script Collection `Valcoba_CPI_Routing`, dann die Router, die ihr braucht. Deployt sie in derselben Reihenfolge. Voraussetzung ist **Scripts 2.x**.
2. Kopiert den Endpunkt aus **Monitor > Manage Integration Content** und tragt ihn im SAP ein: für IDocs in der HTTP-Verbindung des XML-HTTP-Ports, für Proxys in der Verbindung der Integration Engine.
3. Legt einen Ziel-Flow mit der ProcessDirect-Adresse an, zum Beispiel `/idoc/ORDERS05`.
4. Schickt eine Testnachricht.

## IDoc-Typ oder Nachrichtentyp?

Das entscheidet ihr, pro IDoc-Typ. Normalerweise bestimmt der IDoc-Typ die Adresse. Das reicht nicht immer: Bestellungen, Bestelländerungen und Bestellbestätigungen können alle `ORDERS05` verwenden. Tragt solche Typen im Parameter `splitByMessageType` ein, dann kommt der Nachrichtentyp dazu:

| `splitByMessageType` | IDoc | Adresse |
| --- | --- | --- |
| leer (Standard) | ORDERS05 mit ORDRSP | `/idoc/ORDERS05` |
| `ORDERS05` | ORDERS05 mit ORDERS | `/idoc/ORDERS05/ORDERS` |
| `ORDERS05` | ORDERS05 mit ORDRSP | `/idoc/ORDERS05/ORDRSP` |
| `ORDERS05` | MATMAS05 mit MATMAS | `/idoc/MATMAS05` |
| `*` | alle | immer mit Nachrichtentyp |

Mehrere Typen trennt ihr mit Komma. Jedes IDoc hat genau eine Adresse. Der Router probiert keine zweite, denn eine Bestellbestätigung im Flow für Bestellungen wäre schlimmer als ein Fehler.

**Entscheidet euch, bevor ihr den Ziel-Flow baut.** Tragt ihr einen Typ erst später ein, ändern sich seine Adressen, und die Flows für diesen Typ müssen gleichzeitig umziehen.

Ihr braucht etwas anderes in der Adresse, zum Beispiel den Sender? Der Parameter `pattern` nimmt jedes Feld aus dem Kontrollsatz, etwa `/idoc/{SNDPRN}/{IDOCTYP}`. Ein Schrägstrich im Namen wird zum Unterstrich: `/ABC/ORDERS` erreicht ihr unter `/idoc/_ABC_ORDERS`.

## Kein SAP-System zur Hand?

Dann spielt die Integration Suite eben selbst SAP. Die zwei Flows im Ordner [simulator](simulator) schicken ein IDoc, einen synchronen und einen asynchronen Proxy über die echten Adapter an eure Router. Die Ziel-Flows, die antworten, sind dabei.

1. Legt Client-ID und Client-Secret eines Service Keys (Plan **integration-flow**) als **User Credentials** ab, zum Beispiel unter dem Namen `VALCOBA_SIMULATOR`.
2. Ladet beide Flows hoch, setzt die Parameter `host` (eure Runtime, ohne `https://`) und `credential` und deployt zuerst **Valcoba SAP Simulator**, dann **Valcoba SAP Simulator Async**. Jeder schickt pro Deployment einmal.

**Nur für Test-Tenants.** Der Simulator belegt die Adresse `/idoc/ORDERS05`. Euer eigener Flow mit derselben Adresse kann nicht daneben laufen.

## Wenn etwas schiefgeht

| Fall | Was passiert |
| --- | --- |
| Kein IDoc, oder ein Feld fehlt | Am Eingang abgelehnt. SAP bekommt den Fehler. |
| Kein Ziel-Flow | Klarer Fehler, neuer Versuch. Deployt den Flow, und das IDoc wird zugestellt. |
| Der Ziel-Flow scheitert | Klarer Fehler mit der Ursache, neuer Versuch |
| IDoc nach `parkAfter` Minuten (24 Stunden) noch nicht zugestellt | Original-IDoc im Data Store `VALCOBA_IDOC_PARKED`, Status der Nachricht **Failed**, mit dem Grund als Anhang |
| Asynchroner Proxy nach `parkAfterRetries` Wiederholungen (10, etwa 5 Stunden) noch nicht zugestellt | Original-Nachricht im Data Store `VALCOBA_PROXY_PARKED`, Status der Nachricht **Failed**, mit dem Grund als Anhang |
| Synchroner Proxy | SAP bekommt den Fehler sofort, keine Wiederholung |

### Geparkte Nachrichten zustellen

Für SAP gilt eine geparkte Nachricht als zugestellt, von selbst schickt es sie also nicht noch einmal. So kommt sie trotzdem ans Ziel:

1. Behebt die Ursache.
2. Setzt in **Valcoba Parked Messages Resend** den Parameter `store` auf `VALCOBA_IDOC_PARKED` oder `VALCOBA_PROXY_PARKED` und deployt den Flow.
3. Ist der Data Store leer, nehmt den Flow wieder weg (Undeploy). Sonst schickt er neu geparkte Nachrichten sofort weiter, auch wenn sie noch niemand angeschaut hat.

**Geparkte Nachrichten werden nach 30 Tagen gelöscht.** Sorgt dafür, dass jemand den Alarm bekommt.

**Wichtig:** Hat euer Ziel-Flow einen Exception Subprocess mit normalem Ende, hält der Router alles für erledigt. Verwendet dort ein Error End Event.

[Alle Einstellungen (Englisch)](docs/reference.md)

## Gut zu wissen

- **Die Reihenfolge ist nicht garantiert.** Muss ein IDoc warten, überholen es die späteren. Für Schnittstellen, bei denen die Reihenfolge zählt, ist dieser Router die falsche Wahl.
- **Dasselbe IDoc kann zweimal ankommen,** zum Beispiel wenn SAP es nach einem Timeout noch einmal schickt. Solange es wartet, liegt es nur einmal im Speicher. Danach muss es euer Ziel-Flow merken. Die Nummer steht im Header `SAP_ApplicationID`. Bei asynchronen Proxys sortiert der XI-Adapter wiederholte Nachrichten-IDs aus.
- **Ein Paket, ein Ziel:** Schickt SAP mehrere IDocs in einer Nachricht, müssen sie zum selben Ziel gehören.
- Fehlermails ohne SAP Cloud ALM: siehe [Valcoba Integration Kit](https://github.com/valcoba/valcoba-integration-kit).
- Das Script wird automatisch mit unserem [CPI Groovy Tester](https://github.com/valcoba/v-cpi-groovy-tester) getestet. Alle drei Router liefen auf der SAP Cloud Integration. Als Sender diente ein Simulator, der IDocs und Proxys über die echten IDoc- und XI-Adapter schickt, **kein echtes SAP-System**. Habt ihr es mit eurem ausprobiert? Schreibt uns in einem Issue, wie es lief.

## Support

Eröffnet ein Issue oder schreibt an sap.services@valcoba.com. Ihr wechselt von SAP PI/PO auf die Integration Suite und wollt das Routing von Anfang an richtig aufsetzen? Das macht [Valcoba](https://valcoba.com) jeden Tag.

## Lizenz

[Apache License 2.0](LICENSE), Copyright 2026 Valcoba AG. Ohne Gewährleistung. Bitte vor dem produktiven Einsatz testen.
