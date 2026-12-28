"""Stands in for a ZTE 5G hotspot, so blocking can be tried from start to end on the emulator."""
import hashlib
import json
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PASSWORD = "test-pass"
SALT = "SALT"
SESSION = "a" * 32
DEVICES = [
    {"mac_address": "02:00:00:00:00:15", "ip_address": "10.0.2.15", "hostname": "guest-phone"},
    {"mac_address": "02:00:00:00:00:16", "ip_address": "10.0.2.16", "hostname": "test-phone"},
]
sections = {n: {"ssid": "Home", "macfilter": "disable", "denymaclist": []} for n in ("main_2g", "main_5g")}


def sha(text):
    return hashlib.sha256(text.encode()).hexdigest().upper()


def denied():
    return {m.upper() for s in sections.values() if s["macfilter"] == "deny" for m in s["denymaclist"]}


def answer(session, name, args):
    if name == "zwrt_web.web_login_info":
        return {"zte_web_sault": SALT}
    if name == "zwrt_web.web_login":
        good = args.get("password") == sha(sha(PASSWORD) + SALT)
        return {"result": 0, "ubus_rpc_session": SESSION} if good else {"result": 3}
    if session != SESSION:
        return None
    if name == "zwrt_router.api.router_wireless_access_list":
        return {"wireless_access_list_info": [d for d in DEVICES if d["mac_address"] not in denied()]}
    if name == "zwrt_router.api.router_lan_access_list":
        return {"lan_access_list_info": []}
    if name == "uci.get" and args.get("section") in sections:
        return {"values": sections[args["section"]]}
    if name == "zwrt_wlan.set":
        for section, values in args.items():
            sections[section].update(values)
        return {}
    if name in ("zwrt_wlan.kick_macs", "zwrt_wlan.reload"):
        return {}
    return None


class Router(BaseHTTPRequestHandler):
    def do_GET(self):
        self.reply(200, "<html>Router</html>", "text/html")

    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if not self.path.startswith("/ubus/"):
            return self.reply(404, "", "text/plain")
        session, service, method, args = json.loads(body)[0]["params"]
        name = f"{service}.{method}"
        data = answer(session, name, args)
        print("call", name, "ok" if data is not None else "refused", "denied:", sorted(denied()), flush=True)
        result = {"error": {"code": -32002}} if data is None else {"result": [0, data]}
        self.reply(200, json.dumps([{"jsonrpc": "2.0", "id": 1, **result}]), "application/json")

    def reply(self, code, text, kind):
        data = text.encode()
        self.send_response(code)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *args):
        pass


ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1])), Router).serve_forever()
