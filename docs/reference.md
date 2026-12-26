# Reference

## Parameters of the routers

| Parameter | Router | Default | Meaning |
| --- | --- | --- | --- |
| `endpoint` | all | `/valcoba/idoc`, `/valcoba/proxy/sync`, `/valcoba/proxy/async` | Address for the SAP system |
| `userRole` | all | `ESBMessaging.send` | Role the sender needs |
| `pattern` | all | `/idoc/{IDOCTYP}` or `/proxy/{SapInterfaceName}` | Address of the target flows |
| `splitByMessageType` | IDoc | empty | IDoc types for which the message type is added to the address, separated by commas. `*` = all |
| `parkAfter` | IDoc | `1440` | Minutes after which an IDoc is parked, `0` = never |
| `retry.interval` | IDoc | `1` | Minutes until the first retry, doubled each time |
| `retry.maxInterval` | IDoc | `60` | Maximum minutes between two retries |

Placeholders for IDocs: every field of the control record, such as `IDOCTYP`, `CIMTYP`, `MESTYP`, `MESCOD`, `SNDPRN` or `RCVPRN`. For proxies: the headers of the XI adapter, such as `SapInterfaceName` or `SapInterfaceNamespace`. If a field is empty, the message is refused. Letters, digits, `_`, `.` and `-` are kept, everything else becomes `_`.

An asynchronous proxy is stored and repeated by the XI adapter itself. It is not parked, but expires after 30 days.

## Functions of ValcobaRouting.groovy

| Function | Use |
| --- | --- |
| `routeIdoc` | Entry for IDocs: checks the message, sets the address and the ID for the data store |
| `routeStored` | After the data store: sets the address and keeps the original message |
| `routeProxy` | Entry for proxies |
| `routeFailed` | In the exception subprocess: clear error, or the original message for parking |

Settings: `route.pattern`, `route.splitByMessageType` and `route.parkAfter`. If the pattern already contains `{MESTYP}`, the message type is not added again.

Results: the properties `routeAddress`, `routeId` and `routeError`, and the headers `SAP_ApplicationID`, `SAP_MessageType`, `SAP_Sender` and `SAP_Receiver`.

If you build your own flow around the script, enter the headers in **Runtime Configuration > Allowed Header(s)**, separated by `|`. Wildcards such as `Sap*` do not work.

- IDoc: `RouteReceivedAt`. Without it, the script does not know how long an IDoc has been waiting.
- Proxy: `SapInterfaceName`, and every other XI header you use in the pattern. If one is missing, the error lists the headers that were received.

## Limits

- IDocs and proxies up to 40 MB, attachments up to 100 MB. You can change this in the channel.
- The data store has a limited size on your tenant.
