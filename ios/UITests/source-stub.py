"""Arayüz testleri için sahte Dexcom Share ve LibreLinkUp. Şifre "dogru" ise sentetik ölçüm verir."""

import json
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

ID = "11111111-1111-1111-1111-111111111111"
PEOPLE = {ID: ("Ada", 104), "22222222-2222-2222-2222-222222222222": ("Deniz", 187)}


def libre_item(seconds, value):
    clock = time.strftime("%m/%d/%Y %I:%M:%S %p", time.gmtime(seconds))
    return {"FactoryTimestamp": clock, "Timestamp": clock, "ValueInMgPerDl": value, "isHigh": False, "isLow": False}


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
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
            now = int(time.time() * 1000)
            self.reply([{"WT": f"Date({now - i * 300_000})", "Value": 123 + i % 40, "Trend": "FortyFiveUp"} for i in range(288)])
        elif right:
            self.reply(ID)
        else:
            self.reply({"Code": "AccountPasswordInvalid", "Message": "x"}, 500)

    def reply(self, body, status=200):
        data = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


HTTPServer(("127.0.0.1", 8090), Handler).serve_forever()
