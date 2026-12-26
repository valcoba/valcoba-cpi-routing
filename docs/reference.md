# Reference

## Parameters of the routers

| Parameter | Router | Default | Meaning |
| --- | --- | --- | --- |
| `endpoint` | all | `/valcoba/idoc`, `/valcoba/proxy/sync`, `/valcoba/proxy/async` | Address for the SAP system |
| `userRole` | all | `ESBMessaging.send` | Role the sender needs |
| `pattern` | all | `/idoc/{IDOCTYP}` or `/proxy/{SapInterfaceName}` | Address of the target flows |
| `splitByMessageType` | IDoc | empty | IDoc types for which the message type is added to the address, separated by commas. `*` = all |
| `parkAfter` | IDoc | `1440` | Minutes after which an IDoc is parked, `0` = never |
| `parkAfterRetries` | Proxy Async | `10` | Number of retries after which a proxy message is parked, `0` = never |
| `store` | Resend | `VALCOBA_PROXY_PARKED` | Data store with the parked messages |
| `retry.interval` | IDoc, Resend | `1` | Minutes until the first retry, doubled each time |
| `retry.maxInterval` | IDoc, Resend | `60` | Maximum minutes between two retries |

Placeholders for IDocs: every field of the control record, such as `IDOCTYP`, `CIMTYP`, `MESTYP`, `MESCOD`, `SNDPRN` or `RCVPRN`. For proxies: the headers of the XI adapter, such as `SapInterfaceName` or `SapInterfaceNamespace`. If a field is empty, the message is refused. Letters, digits, `_`, `.` and `-` are kept, everything else becomes `_`.

An asynchronous proxy is stored and repeated by the XI adapter itself: after 1 minute, then with twice the interval each time, at most 60 minutes. 10 retries take about 5 hours. That is why the limit is a number of retries and not a time.

The parked messages are stored in global data stores, encrypted, for 30 days. The header `RouteAddress` holds the target.

## Functions of ValcobaRouting.groovy

| Function | Use |
| --- | --- |
| `routeIdoc` | Entry for IDocs: checks the message, sets the address and the ID for the data store |
| `routeStored` | After the data store: sets the address and keeps the original message |
| `routeProxy` | Entry for proxies |
| `routeParked` | For parked messages: reads the target from the header `RouteAddress` |
| `routeFailed` | In the exception subprocess: clear error, or the original message for parking |

Settings: `route.pattern`, `route.splitByMessageType`, `route.parkAfter` and `route.parkAfterRetries`. If the pattern already contains `{MESTYP}`, the message type is not added again.

Results: the properties `routeAddress`, `routeId` and `routeError`, and the headers `SAP_ApplicationID`, `SAP_MessageType`, `SAP_Sender` and `SAP_Receiver`.

If you build your own flow around the script, enter the headers in **Runtime Configuration > Allowed Header(s)**, separated by `|`. Wildcards such as `Sap*` do not work.

- IDoc: `RouteReceivedAt`. Without it, the script does not know how long an IDoc has been waiting.
- Proxy: `SapInterfaceName`, and every other XI header you use in the pattern. If one is missing, the error lists the headers that were received. `SAP_DataStoreRetries` is needed to park a message.

## Limits

- IDocs and proxies up to 40 MB, attachments up to 100 MB. You can change this in the channel.
- The data store has a limited size on your tenant. If you have JMS queues, SAP recommends them as temporary storage in the XI adapter. You can change this in the channel of Valcoba Proxy Router Async.
