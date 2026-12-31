"""Small TrailMesh public report gateway. Place behind an HTTPS reverse proxy."""
import base64
import sqlite3
import time
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

from tools.protocol.report import ValidatedReport, validate_report


class Feed:
    def __init__(self, path):
        self.db = sqlite3.connect(path)
        self.db.execute("""CREATE TABLE IF NOT EXISTS reports (
            id TEXT PRIMARY KEY, expires INTEGER NOT NULL,
            author BLOB NOT NULL, wire BLOB NOT NULL)""")

    def publish(self, wire, now):
        report = validate_report(wire, now_ms=now)
        if not isinstance(report, ValidatedReport):
            return 422
        with self.db as db:
            db.execute("DELETE FROM reports WHERE expires <= ?", (now,))
            if db.execute("SELECT 1 FROM reports WHERE id=?", (report.bundle_id,)).fetchone():
                return 200
            if db.execute("SELECT count(*) FROM reports WHERE author=?", (report.author_key,)).fetchone()[0] >= 20:
                return 429
            if db.execute("SELECT count(*) FROM reports").fetchone()[0] >= 4096:
                return 503
            db.execute("INSERT INTO reports VALUES (?,?,?,?)",
                       (report.bundle_id, report.expires_at_ms, report.author_key, wire))
        return 201

    def recent(self, now):
        with self.db as db:
            db.execute("DELETE FROM reports WHERE expires <= ?", (now,))
            rows = db.execute("SELECT wire FROM reports ORDER BY rowid DESC LIMIT 32")
            return b"".join(base64.b64encode(wire) + b"\n" for wire, in rows)


class Reports(BaseHTTPRequestHandler):
    def setup(self):
        super().setup()
        self.connection.settimeout(10)

    def log_message(self, *args):
        pass

    def reply(self, status, body=b""):
        self.send_response(status)
        self.send_header("Content-Type", "text/plain; charset=us-ascii")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("TrailMesh-Feed", "1")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path != "/v1/reports":
            return self.reply(404)
        self.reply(200, self.server.feed.recent(time.time_ns() // 1_000_000))

    def do_POST(self):
        if self.path != "/v1/reports":
            return self.reply(404)
        lengths = self.headers.get_all("Content-Length", [])
        if len(lengths) != 1 or self.headers.get("Transfer-Encoding"):
            return self.reply(400)
        size = lengths[0]
        if not size.isdecimal() or len(size) > 4 or not 1 <= int(size) <= 8192:
            return self.reply(413)
        wire = self.rfile.read(int(size))
        if len(wire) != int(size):
            return self.reply(400)
        self.reply(self.server.feed.publish(wire, time.time_ns() // 1_000_000))


if __name__ == "__main__":
    with HTTPServer(("127.0.0.1", 8787), Reports) as server:
        server.feed = Feed(Path.home() / "trailmesh-public.sqlite")
        server.serve_forever()
