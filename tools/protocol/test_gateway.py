import base64
import http.client
import json
import threading
import unittest
from pathlib import Path
from unittest.mock import patch

from gateway.reports import Feed, HTTPServer, Reports


class FeedTests(unittest.TestCase):
    def test_round_trip(self):
        case = json.loads(Path("protocol/report-v1-vectors.json").read_text(encoding="utf-8"))["cases"][0]
        wire = base64.b64decode(case["wire_base64"])
        server = HTTPServer(("127.0.0.1", 0), Reports)
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)

        def serve():
            server.feed = Feed(":memory:")
            try:
                server.serve_forever()
            finally:
                server.feed.db.close()

        threading.Thread(target=serve, daemon=True).start()

        def request(method, body=None, headers=None):
            client = http.client.HTTPConnection(*server.server_address, timeout=3)
            try:
                client.request(method, "/v1/reports", body, headers or {})
                reply = client.getresponse()
                self.assertEqual(reply.getheader("TrailMesh-Feed"), "1")
                return reply.status, reply.read()
            finally:
                client.close()

        with patch("gateway.reports.time.time_ns", return_value=case["now_ms"] * 1_000_000) as clock:
            self.assertEqual(request("POST", b"private message")[0], 422)
            self.assertEqual(request("POST", headers={"Content-Length": "8193"})[0], 413)
            self.assertEqual(request("POST", wire)[0], 201)
            self.assertEqual(request("POST", wire)[0], 200)
            self.assertEqual(request("GET"), (200, base64.b64encode(wire) + b"\n"))
            clock.return_value += 365 * 86400 * 10**9
            self.assertEqual(request("GET"), (200, b""))
            self.assertEqual(request("POST", wire)[0], 422)
