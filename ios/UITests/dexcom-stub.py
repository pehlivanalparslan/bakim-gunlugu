"""Arayüz testleri için sahte Dexcom Share. Şifre "dogru" ise sentetik ölçüm verir."""

import json
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

ID = "11111111-1111-1111-1111-111111111111"


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or "{}")
        if "ReadPublisherLatestGlucoseValues" in self.path:
            now = int(time.time() * 1000)
            reply = [{"WT": f"Date({now - i * 300_000})", "Value": 123 + i % 40, "Trend": "FortyFiveUp"} for i in range(288)]
            status = 200
        elif body.get("password") == "dogru":
            reply, status = ID, 200
        else:
            reply, status = {"Code": "AccountPasswordInvalid", "Message": "x"}, 500
        data = json.dumps(reply).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


HTTPServer(("127.0.0.1", 8090), Handler).serve_forever()
