/*
 * Valcoba CPI Routing  -  ValcobaRouting.groovy  -  Version 1.2.0  (Scripts 2.x, Groovy 4)
 * Valcoba AG, Stefan Zimara  -  https://valcoba.com
 * https://github.com/valcoba/valcoba-cpi-routing  -  Apache License 2.0
 *
 * One entry for all IDocs, one entry for all ABAP proxies. The script builds the ProcessDirect
 * address of the target flow, so a new interface needs a new flow, but no change at the entry.
 *
 * Functions:
 *   routeIdoc     entry for IDocs: reads the control record and sets the address
 *   routeStored   the same after the data store, and keeps the original message
 *   routeProxy    reads the headers of the XI adapter and sets the address
 *   routeParked   sends a parked message to its target again
 *   routeFailed   for the exception subprocess: clear error, or park the message
 *
 * Settings (properties):
 *   route.pattern    address of the target flows, default /idoc/{IDOCTYP} or /proxy/{SapInterfaceName}
 *                    IDoc: every field of the control record, e.g. /idoc/{MESTYP}
 *                    Proxy: SapInterfaceName, SapInterfaceNamespace, SapSenderService, ...
 *   route.splitByMessageType  IDoc types for which the message type is added to the address,
 *                    e.g. ORDERS05, INVOIC02 or * for all: /idoc/ORDERS05/ORDRSP
 *   route.parkAfter  IDoc: minutes after which a message is parked, empty or 0 = never
 *   route.parkAfterRetries  Proxy: number of retries after which a message is parked, empty or 0 = never
 *
 * Results (properties): routeAddress, routeId, and after routeFailed routeError
 */
import com.sap.it.script.v2.api.Message
import java.time.Duration
import java.time.Instant
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants

/** Entry: checks the IDoc and prepares the entry in the data store. A wrong IDoc is refused, so the sender sees the error. */
def Message routeIdoc(Message message) {
    resolveIdoc(message)
    message.setHeader("RouteReceivedAt", Instant.now().toString())
    return message
}

/** Delivery from the data store. The target flow may change the message before it fails, so the original is kept. */
def Message routeStored(Message message) {
    message.setProperty("routeMessage", message.getBody(byte[]))
    resolveIdoc(message)
    return message
}

void resolveIdoc(Message message) {
    List<Map> records = controlRecords(message.getBody(java.io.Reader))
    if (records.isEmpty()) { throw new IllegalArgumentException("This is not an IDoc: the control record EDI_DC40 is missing") }

    String pattern = text(message.getProperties().get("route.pattern")) ?: "/idoc/{IDOCTYP}"
    List split = text(message.getProperties().get("route.splitByMessageType")).split(",").collect { it.trim().toUpperCase() }.findAll { it }
    List addresses = records.collect { r ->
        boolean both = !pattern.contains("{MESTYP}") && (split.contains("*") || split.contains(text(r.IDOCTYP).toUpperCase()))
        address(both ? pattern + "/{MESTYP}" : pattern, { r[it] }, "control record")
    }.unique()
    if (addresses.size() > 1) {
        throw new IllegalArgumentException("The message contains IDocs for different targets: " + addresses.take(5).join(", "))
    }

    Map first = records[0]
    String id = [first.SNDPRN, first.MANDT, first.DOCNUM].findAll { it }.join("_")
    if (!first.DOCNUM) { throw new IllegalArgumentException("The IDoc has no number (DOCNUM)") }
    if (records.size() > 1) { id += "_" + records.size() }

    message.setProperty("routeAddress", addresses[0])
    message.setProperty("routeId", id)
    monitor(message, first.DOCNUM, first.MESTYP, first.SNDPRN, first.RCVPRN)
}

def Message routeProxy(Message message) {
    def h = message.getHeaders()
    String pattern = text(message.getProperties().get("route.pattern")) ?: "/proxy/{SapInterfaceName}"
    String received = h.keySet().findAll { it.toLowerCase().startsWith("sap") }.sort().join(", ") ?: "none"
    message.setProperty("routeAddress", address(pattern, { h.get(it) }, "XI header (received: " + received + ")"))
    if (wholeNumber(message.getProperties().get("route.parkAfterRetries"), "route.parkAfterRetries") > 0) {
        message.setProperty("routeMessage", message.getBody(byte[]))
        message.setProperty("routeId", text(h.get("SapMessageIdEx")) ?: UUID.randomUUID().toString())
    }
    monitor(message, null, text(h.get("SapInterfaceName")), text(h.get("SapSenderService")), null)
    return message
}

def Message routeParked(Message message) {
    String target = text(message.getHeaders().get("RouteAddress"))
    if (!target) { throw new IllegalStateException("No target: the header RouteAddress is missing in the parked message") }
    message.setProperty("routeAddress", target)
    return message
}

def Message routeFailed(Message message) {
    def p = message.getProperties()
    def error = p.get("CamelExceptionCaught")
    String target = text(p.get("routeAddress"))
    String cause = rootMessage(error)
    String reason
    if (!target) {
        reason = cause
    } else if (cause.contains("No consumers available") && cause.contains(target)) {
        reason = "No integration flow is deployed at " + target
    } else {
        reason = "The integration flow at " + target + " has failed: " + cause
    }
    message.setProperty("routeError", reason)

    int parkAfter = wholeNumber(p.get("route.parkAfter"), "route.parkAfter")
    int parkAfterRetries = wholeNumber(p.get("route.parkAfterRetries"), "route.parkAfterRetries")
    if ((parkAfter == 0 && parkAfterRetries == 0) || !target || !p.get("routeMessage")) { throw new IllegalStateException(reason) }

    if (parkAfterRetries > 0) {
        int retries = wholeNumber(message.getHeaders().get("SAP_DataStoreRetries"), "SAP_DataStoreRetries")
        if (retries < parkAfterRetries) {
            throw new IllegalStateException(reason + " (retry " + retries + " of " + parkAfterRetries + ", then the message is parked)")
        }
    } else {
        checkWaitingTime(message, reason, parkAfter)
    }
    message.setHeader("RouteAddress", target)
    message.setBody(p.get("routeMessage"))
    def log = messageLogFactory?.getMessageLog(message)
    if (log != null) {
        log.addCustomHeaderProperty("Route_Parked", text(p.get("routeId")) ?: "yes")
        log.addAttachmentAsString("Why this message is parked", reason, "text/plain")
    }
    return message
}

void checkWaitingTime(Message message, String reason, int parkAfter) {
    String receivedAt = text(message.getHeaders().get("RouteReceivedAt"))
    if (!receivedAt) { throw new IllegalStateException(reason + " (route.parkAfter has no effect: add RouteReceivedAt to the allowed headers of the integration flow)") }
    long waiting = Duration.between(Instant.parse(receivedAt), Instant.now()).toMinutes()
    if (waiting < parkAfter) {
        throw new IllegalStateException(reason + " (waiting for " + waiting + " of " + parkAfter + " minutes, then the message is parked)")
    }
}

/** Reads only the control records, without loading the whole IDoc into memory. */
List<Map> controlRecords(java.io.Reader body) {
    def factory = XMLInputFactory.newInstance()
    factory.setProperty(XMLInputFactory.SUPPORT_DTD, false)
    factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
    factory.setProperty(XMLInputFactory.IS_COALESCING, true)
    List<Map> records = []
    if (body == null) { return records }
    def xml = factory.createXMLStreamReader(body)
    Map current = null
    String field = null
    try {
        while (xml.hasNext()) {
            int event = xml.next()
            if (event == XMLStreamConstants.START_ELEMENT) {
                if (current != null) { field = xml.getLocalName(); current[field] = "" }
                else if (xml.getLocalName().startsWith("EDI_DC40")) { current = [:] }
            } else if (event == XMLStreamConstants.CHARACTERS && current != null && field) {
                current[field] = (current[field] + xml.getText())
            } else if (event == XMLStreamConstants.END_ELEMENT && current != null) {
                if (field) { current[field] = current[field].trim(); field = null }
                else { records << current; current = null }
            }
        }
    } finally {
        xml.close()
    }
    return records
}

/** Replaces the placeholders. A slash in a value becomes an underscore: /ABC/ORDERS becomes _ABC_ORDERS. */
String address(String pattern, Closure value, String source) {
    def out = new StringBuilder()
    int pos = 0
    def m = java.util.regex.Pattern.compile("\\{([A-Za-z0-9_]+)}").matcher(pattern)
    while (m.find()) {
        String v = text(value(m.group(1)))
        if (!v) { throw new IllegalArgumentException("No target: " + m.group(1) + " is missing in the " + source) }
        out.append(pattern, pos, m.start()).append(v.replaceAll("[^A-Za-z0-9_.-]", "_"))
        pos = m.end()
    }
    if (pos == 0) { throw new IllegalArgumentException("route.pattern needs at least one placeholder such as {IDOCTYP}, but is: " + pattern) }
    out.append(pattern.substring(pos))
    return out.charAt(0) == ('/' as char) ? out.toString() : "/" + out
}

/** Standard headers of Cloud Integration, visible and searchable in the monitoring. */
void monitor(Message message, String id, String type, String sender, String receiver) {
    [SAP_ApplicationID: id, SAP_MessageType: type, SAP_Sender: sender, SAP_Receiver: receiver].each { k, v ->
        if (v) { message.setHeader(k, v) }
    }
}

String rootMessage(Object error) {
    Throwable t = error instanceof Throwable ? (Throwable) error : null
    if (t == null) { return "unknown error" }
    String result = t.getMessage()
    for (int i = 0; i < 20 && t.getCause() != null && !t.getCause().is(t); i++) {
        t = t.getCause()
        if (t.getMessage()) { result = t.getMessage() }
    }
    result = result ?: t.getClass().getSimpleName()
    return result.length() > 1000 ? result.substring(0, 1000) + " ..." : result
}

String text(Object value) { return value == null ? "" : value.toString().trim() }

int wholeNumber(Object value, String name) {
    String s = text(value)
    if (!s) { return 0 }
    if (!s.isInteger() || s.toInteger() < 0) { throw new IllegalArgumentException(name + " is not a valid number: " + s) }
    return s.toInteger()
}
