![Valcoba CPI Routing](docs/images/banner.png)

# Valcoba CPI Routing

English | [Deutsch](README.de.md)

One entry for all IDocs and one for all ABAP proxies. Your SAP system needs a single connection, and SAP Cloud Integration finds the right integration flow by itself. For a new interface you deploy a new flow. The entry and the connection in SAP stay as they are.

- **SAP does not have to wait:** IDocs are stored first and delivered afterwards.
- **Nothing gets lost silently:** `No integration flow is deployed at /idoc/MATMAS05` instead of a green message.
- **Tries again, but not forever:** After a period you choose, an IDoc is parked and the message fails for good, so your alerting notices it.
- **Easy to find:** IDoc number, message type, sender and receiver are searchable in the monitoring.

## How it works

| Entry | Target flow is called at | Delivery |
| --- | --- | --- |
| Valcoba IDoc Router | `/idoc/ORDERS05` | stored, with retries |
| Valcoba Proxy Router Async | `/proxy/OrderCreate_Out` | stored, with retries |
| Valcoba Proxy Router Sync | `/proxy/OrderCreate_Out` | immediately, the answer goes back to SAP |

Your own flow starts with a **ProcessDirect** sender and this address. That is all.

## Set up

1. Create a package in SAP Cloud Integration and add [the ZIP files](package) with **Add > Script Collection** or **Integration Flow** and **Upload**: first the script collection `Valcoba_CPI_Routing`, then the routers you need. Deploy them in the same order. You need **Scripts 2.x**.
2. Copy the endpoint from **Monitor > Manage Integration Content** and enter it in SAP: for IDocs in the HTTP connection of the XML HTTP port, for proxies in the connection of the integration engine.
3. Create a target flow with the ProcessDirect address, for example `/idoc/ORDERS05`.
4. Send a test message.

## IDoc type or message type?

You decide, for each IDoc type. By default, the IDoc type sets the address. That is not always enough: orders, order changes and order confirmations can all use `ORDERS05`. Enter such types in the parameter `splitByMessageType`, and the message type is added:

| `splitByMessageType` | IDoc | Address |
| --- | --- | --- |
| empty (default) | ORDERS05 with ORDRSP | `/idoc/ORDERS05` |
| `ORDERS05` | ORDERS05 with ORDERS | `/idoc/ORDERS05/ORDERS` |
| `ORDERS05` | ORDERS05 with ORDRSP | `/idoc/ORDERS05/ORDRSP` |
| `ORDERS05` | MATMAS05 with MATMAS | `/idoc/MATMAS05` |
| `*` | all | always with the message type |

Separate several types with commas. Every IDoc has exactly one address. The router does not try a second one, because an order confirmation in the flow for orders would be worse than an error.

**Decide before you build the target flow.** If you add a type later, its addresses change, and the flows for this type have to move at the same time.

You need something else in the address, such as the sender? The parameter `pattern` accepts every field of the control record, for example `/idoc/{SNDPRN}/{IDOCTYP}`. A slash in a name becomes an underscore: `/ABC/ORDERS` is called at `/idoc/_ABC_ORDERS`.

## If something goes wrong

| Case | What happens |
| --- | --- |
| Not an IDoc, or a field is missing | Refused at the entry. SAP gets the error. |
| No target flow | Clear error, tried again. Deploy the flow and the IDoc is delivered. |
| The target flow fails | Clear error with the cause, tried again |
| Still not delivered after `parkAfter` minutes | Original IDoc in the data store `VALCOBA_IDOC_PARKED`, message status **Failed**, with the reason as an attachment |
| Synchronous proxy | SAP gets the error immediately, no retry |

A parked IDoc is not delivered automatically any more. Fix the cause and send it again from SAP. Parked IDocs are deleted after 30 days.

**Important:** If your target flow has an exception subprocess with a normal end, the router thinks that everything is fine. Use an error end event there.

[All settings](docs/reference.md)

## Good to know

- **The order is not guaranteed.** If an IDoc has to wait, later ones overtake it. For interfaces where the order matters, this router is the wrong choice.
- **The same IDoc can arrive twice,** for example if SAP sends it again after a timeout. While it is still waiting, it is stored only once. After that, your target flow has to notice it. The number is in the header `SAP_ApplicationID`.
- **One package, one target:** If SAP sends several IDocs in one message, they must belong to the same target.
- Error mails without SAP Cloud ALM: see the [Valcoba Integration Kit](https://github.com/valcoba/valcoba-integration-kit).
- The script is tested automatically with our [CPI Groovy Tester](https://github.com/valcoba/v-cpi-groovy-tester). All three routers have run on SAP Cloud Integration. The sender was a simulator that sends IDocs and proxies through the real IDoc and XI adapters, **not a real SAP system**. Have you tried it with yours? Tell us in an issue how it went.

## Support

Open an issue or write to sap.services@valcoba.com. You are moving from SAP PI/PO to the Integration Suite and want to get the routing right from the start? [Valcoba](https://valcoba.com) does that every day.

## License

[Apache License 2.0](LICENSE), Copyright 2026 Valcoba AG. Provided as is, without warranty. Please test before productive use.
