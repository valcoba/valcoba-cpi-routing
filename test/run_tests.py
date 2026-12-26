#!/usr/bin/env python3
"""Runs the script with the CPI Groovy Tester: python3 test/run_tests.py <folder of the unpacked tester>"""
import datetime, json, pathlib, shutil, subprocess, sys, tempfile

HERE = pathlib.Path(__file__).resolve().parent
TESTER = pathlib.Path(sys.argv[1]).resolve()
LIBRARY = (HERE.parent / "script" / "ValcobaRouting.groovy").read_text(encoding="utf8")
IDOC = (HERE / "orders.xml").read_text(encoding="utf8")
work = pathlib.Path(tempfile.mkdtemp())
failed = 0

# Exceptions cannot be set in the configuration, so the test adds a small function.
(work / "script.groovy").write_text(LIBRARY + '''
def Message failWith(Message message) {
    routeStored(message)
    message.setBody("changed by the target flow")
    message.setProperty("CamelExceptionCaught", new RuntimeException("outer", new IllegalStateException(message.getProperties().get("testError") as String)))
    return routeFailed(message)
}

def Message failProxy(Message message) {
    routeProxy(message)
    message.setBody("changed by the target flow")
    message.setProperty("CamelExceptionCaught", new IllegalStateException(message.getProperties().get("testError") as String))
    return routeFailed(message)
}
''', encoding="utf8")


def run(function, properties=None, body=IDOC, headers=None):
    out = work / "out"
    shutil.rmtree(out, ignore_errors=True)
    (work / "body.xml").write_text(body, encoding="utf8")
    config = {"script": str(work / "script.groovy"), "body": str(work / "body.xml"), "entryMethod": function, "messageLogEnabled": True,
              "headers": headers or {}, "properties": properties or {}, "credentials": {}}
    (work / "config.json").write_text(json.dumps(config))
    result = subprocess.run(["java", "@jvm.options", "-jar", "target/cpi-groovy-tester.jar", "run", "--config", str(work / "config.json"), "--outdir", str(out)],
                            cwd=TESTER, capture_output=True, text=True, encoding="utf8")
    load = lambda n: json.loads((out / n).read_text(encoding="utf8")) if (out / n).exists() else {}
    body = next((f.read_text(encoding="utf8") for f in out.glob("output.*")), "")
    return {"ok": result.returncode == 0, "console": result.stdout + result.stderr, "body": body, "props": load("properties.json"), "headers": load("headers.json")}


def check(name, condition, detail):
    global failed
    print(("ok      " if condition else "FAILED  ") + name)
    if not condition:
        failed += 1
        print(detail["console"][:700], detail["props"], detail["headers"])


def error(name, r, text):
    check(name, not r["ok"] and text in r["console"], r)


r = run("routeIdoc")
check("address from the IDoc type", r["ok"] and r["props"]["routeAddress"] == "/idoc/ORDERS05" and r["props"]["routeId"] == "DEVCLNT100_100_0000000000004711", r)
check("headers for the monitoring", r["headers"].get("SAP_ApplicationID") == "0000000000004711" and r["headers"].get("SAP_MessageType") == "ORDERS" and r["headers"].get("SAP_Receiver") == "SHOP & CO", r)
check("the IDoc stays unchanged", r["body"].strip() == IDOC.strip(), r)
r = run("routeIdoc", {"route.pattern": "/in/{MESTYP}/{SNDPRN}"})
check("own pattern", r["props"].get("routeAddress") == "/in/ORDERS/DEVCLNT100", r)
r = run("routeIdoc", body=IDOC.replace("<IDOCTYP>ORDERS05", "<IDOCTYP>/ABC/ORDERS05"))
check("namespace in the IDoc type", r["props"].get("routeAddress") == "/idoc/_ABC_ORDERS05", r)
both = {"route.splitByMessageType": "INVOIC02, orders05"}
r = run("routeIdoc", both, IDOC.replace("<MESTYP>ORDERS", "<MESTYP>ORDRSP"))
check("IDoc type and message type", r["props"].get("routeAddress") == "/idoc/ORDERS05/ORDRSP", r)
r = run("routeIdoc", both, IDOC.replace("ORDERS05", "MATMAS05"))
check("other IDoc types are not split", r["props"].get("routeAddress") == "/idoc/MATMAS05", r)
r = run("routeIdoc", {"route.splitByMessageType": "*"})
check("message type for all", r["props"].get("routeAddress") == "/idoc/ORDERS05/ORDERS", r)
r = run("routeIdoc", {"route.splitByMessageType": "*", "route.pattern": "/in/{MESTYP}"})
check("message type is not added twice", r["props"].get("routeAddress") == "/in/ORDERS", r)
error("message type is missing", run("routeIdoc", both, IDOC.replace("<MESTYP>ORDERS</MESTYP>", "")), "MESTYP is missing in the control record")
one = IDOC[IDOC.index("  <IDOC "):IDOC.index("</ORDERS05>")]
r = run("routeIdoc", body="<ORDERS05>" + one + one.replace("4711", "4712") + "</ORDERS05>")
check("several IDocs of one type", r["ok"] and r["props"]["routeId"].endswith("4711_2"), r)
error("several IDocs for different targets", run("routeIdoc", body="<X>" + one + one.replace("ORDERS05", "INVOIC02") + "</X>"), "different targets: /idoc/ORDERS05, /idoc/INVOIC02")
error("not an IDoc", run("routeIdoc", body="<Order/>"), "This is not an IDoc")
error("IDoc type is missing", run("routeIdoc", body=IDOC.replace("<IDOCTYP>ORDERS05</IDOCTYP>", "")), "IDOCTYP is missing in the control record")
error("pattern without placeholder", run("routeIdoc", {"route.pattern": "/idoc"}), "needs at least one placeholder")
r = run("routeIdoc", body='<!DOCTYPE a [<!ENTITY x SYSTEM "file:///etc/passwd">]>' + IDOC[IDOC.index("<ORDERS05>"):].replace("<IDOCTYP>ORDERS05", "<IDOCTYP>&x;"))
check("external entities are not read", "root" not in str(r["props"]) + r["console"], r)

xi = {"SapInterfaceName": "OrderCreate_Out", "SapInterfaceNamespace": "urn:example.com:sales", "SapSenderService": "DEVCLNT100"}
r = run("routeProxy", headers=xi, body="<a/>")
check("address from the proxy interface", r["props"].get("routeAddress") == "/proxy/OrderCreate_Out" and r["headers"].get("SAP_Sender") == "DEVCLNT100", r)
r = run("routeProxy", {"route.pattern": "/proxy/{SapInterfaceNamespace}/{SapInterfaceName}"}, headers=xi, body="<a/>")
check("address with namespace", r["props"].get("routeAddress") == "/proxy/urn_example.com_sales/OrderCreate_Out", r)
error("proxy without interface name", run("routeProxy", body="<a/>"), "SapInterfaceName is missing in the XI header (received: none)")

ago = lambda m: {"RouteReceivedAt": (datetime.datetime.now(datetime.timezone.utc) - datetime.timedelta(minutes=m)).strftime("%Y-%m-%dT%H:%M:%SZ")}
missing = {"testError": "No consumers available on endpoint: direct:/idoc/ORDERS05"}
error("unknown type gives a clear error", run("failWith", missing), "No integration flow is deployed at /idoc/ORDERS05")
error("error of the target flow", run("failWith", dict(missing, testError="Mapping failed")), "The integration flow at /idoc/ORDERS05 has failed: Mapping failed")
error("the target flow calls a missing flow itself", run("failWith", dict(missing, testError="No consumers available on endpoint: direct:/erp/post")), "The integration flow at /idoc/ORDERS05 has failed: No consumers")
error("before the limit: try again", run("failWith", dict(missing, **{"route.parkAfter": "60"}), headers=ago(5)), "waiting for 5 of 60 minutes")
r = run("failWith", dict(missing, **{"route.parkAfter": "60"}), headers=ago(61))
check("after the limit: original message is parked", r["ok"] and r["body"].strip() == IDOC.strip() and r["props"]["routeError"].startswith("No integration flow"), r)
error("header is not allowed in the flow", run("failWith", dict(missing, **{"route.parkAfter": "60"})), "allowed headers")

def after_retries(n):
    return run("failProxy", {"route.parkAfterRetries": "10", "testError": "No consumers available on endpoint: direct:/proxy/OrderCreate_Out"}, "<order/>", dict(xi, SapMessageIdEx="abc-1", **({"SAP_DataStoreRetries": str(n)} if n is not None else {})))


error("proxy: first attempt", after_retries(None), "No integration flow is deployed at /proxy/OrderCreate_Out (retry 0 of 10")
error("proxy: before the limit", after_retries(9), "retry 9 of 10")
r = after_retries(10)
check("proxy: original message is parked with its target", r["ok"] and r["body"].strip() == "<order/>" and r["headers"].get("RouteAddress") == "/proxy/OrderCreate_Out" and r["props"].get("routeId") == "abc-1", r)
r = run("routeParked", headers={"RouteAddress": "/proxy/OrderCreate_Out"}, body="<order/>")
check("parked message goes back to its target", r["props"].get("routeAddress") == "/proxy/OrderCreate_Out", r)
error("parked message without target", run("routeParked", body="<order/>"), "RouteAddress is missing")

shutil.rmtree(work, ignore_errors=True)
print(f"\n{failed} failed" if failed else "\nAll tests passed")
sys.exit(1 if failed else 0)
