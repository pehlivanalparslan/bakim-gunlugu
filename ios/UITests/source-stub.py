"""Arayüz testleri için sahte Dexcom Share, LibreLinkUp ve Nightscout. Şifre veya anahtar "dogru" ise sentetik ölçüm verir."""

import json
import time
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import parse_qs, urlparse

ID = "11111111-1111-1111-1111-111111111111"
OLD = "33333333-3333-3333-3333-333333333333"
LIVE = "44444444-4444-4444-4444-444444444444"
FALLING = "55555555-5555-5555-5555-555555555555"
LOW = "66666666-6666-6666-6666-666666666666"
# Yeni ölçümü bekleyen hesaplar ve gelecek değer.
WAITING = {LIVE: (156, "SingleUp"), FALLING: (62, "SingleDown")}
ACCOUNTS = {"eski": OLD, "bekleyen": LIVE, "dusen": FALLING, "dusuk": LOW}
PEOPLE = {ID: ("Ada", 104), "22222222-2222-2222-2222-222222222222": ("Deniz", 187)}


def libre_item(seconds, value):
    clock = time.strftime("%m/%d/%Y %I:%M:%S %p", time.gmtime(seconds))
    return {"FactoryTimestamp": clock, "Timestamp": clock, "ValueInMgPerDl": value, "isHigh": False, "isLow": False}


def treatment(minutes_ago, kind, **fields):
    clock = time.strftime("%Y-%m-%dT%H:%M:%S.000Z", time.gmtime(time.time() - minutes_ago * 60))
    return {"_id": f"{kind}-{minutes_ago}", "eventType": kind, "created_at": clock, "enteredBy": "Loop (sahte)"} | fields


def loop_status(minutes_ago):
    clock = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(time.time() - minutes_ago * 60))
    return {"_id": f"loop-{minutes_ago}", "device": "loop://sahte", "created_at": clock,
            "loop": {"name": "Loop", "timestamp": clock, "iob": {"timestamp": clock, "iob": 2.35}, "cob": {"timestamp": clock, "cob": 18}}}


def nightscout(path, query):
    if path.endswith("/devicestatus.json"):
        return [loop_status(3 + i * 5) for i in range(12)] if "find[loop][$exists]" in query else []
    if "find[eventType]" in query:
        return [treatment(76 * 60 + 5, "Sensor Change"), treatment(30 * 60 + 5, "Site Change")]
    if path.endswith("/entries/sgv.json"):
        now = int(time.time() * 1000)
        return [{"sgv": 141 + i % 30, "date": now - i * 300_000, "direction": "Flat"} for i in range(288)]
    return [
        treatment(4, "Temp Basal", absolute=1.25, duration=30),
        treatment(6, "Correction Bolus", insulin=0.15, automatic=True),
        treatment(40, "Temp Basal", absolute=0, duration=30),
        treatment(65, "Correction Bolus", insulin=1.8, programmed=5),
        treatment(180, "Meal Bolus", insulin=None, programmed=3, carbs=30),
    ]


class Handler(BaseHTTPRequestHandler):
    live_since = None

    def do_GET(self):
        url = urlparse(self.path)
        if url.path.startswith("/api/v1/"):
            query = parse_qs(url.query)
            right = query.get("token") == ["dogru"]
            return self.reply(nightscout(url.path, query), 200) if right else self.reply({"status": 401}, 401)
        if self.headers.get("Authorization") != "Bearer sahte" or not self.headers.get("Account-Id"):
            return self.reply({"message": "x"}, 401)
        if self.path == "/llu/connections":
            data = [{"patientId": i, "firstName": name, "lastName": "Örnek"} for i, (name, _) in PEOPLE.items()]
        else:
            value = PEOPLE[self.path.split("/")[3]][1]
            now = int(time.time())
            data = {
                "connection": {"glucoseMeasurement": libre_item(now, value) | {"TrendArrow": 2}},
                "graphData": [libre_item(now - i * 300, value + i % 40) for i in range(1, 144)],
            }
        self.reply({"status": 0, "data": data})

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or "{}")
        right = body.get("password") == "dogru"
        if self.path == "/llu/auth/login":
            if right:
                self.reply({"status": 0, "data": {"user": {"id": ID}, "authTicket": {"token": "sahte"}}})
            else:
                self.reply({"status": 2, "error": {"message": "notAuthenticated"}})
        elif "ReadPublisherLatestGlucoseValues" in self.path:
            now = int(time.time() * 1000) - (22 * 60_000 if OLD in self.path else 0)
            for account, (value, trend) in WAITING.items():
                if account in self.path:
                    return self.reply(self.live(now, value, trend))
            first, trend = (58, "FortyFiveDown") if LOW in self.path else (123, "FortyFiveUp")
            self.reply([{"WT": f"Date({now - i * 300_000})", "Value": first + i % 40, "Trend": trend} for i in range(288)])
        elif right:
            if WAITING.keys() & {ACCOUNTS.get(body.get("accountName")), body.get("accountId")}:
                # Uygulama her açılışta yeniden giriş yapar; bekleme o andan başlar.
                Handler.live_since = None
            self.reply(ACCOUNTS.get(body.get("accountName"), body.get("accountId") or ID))
        else:
            self.reply({"Code": "AccountPasswordInvalid", "Message": "x"}, 500)

    @staticmethod
    def live(now, value, trend):
        """Yeni ölçümü bekleyen sensör: son ölçüm 5 dakika önce 123, girişten sonraki ilk sorudan 20 saniye sonra yeni değer."""
        live_since = Handler.live_since = Handler.live_since or now
        old = [{"WT": f"Date({live_since - i * 300_000})", "Value": 122 + i, "Trend": "FortyFiveUp"} for i in range(1, 60)]
        new = [{"WT": f"Date({live_since + 20_000})", "Value": value, "Trend": trend}]
        return new + old if now >= live_since + 20_000 else old

    def reply(self, body, status=200):
        data = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


HTTPServer(("127.0.0.1", 8090), Handler).serve_forever()
