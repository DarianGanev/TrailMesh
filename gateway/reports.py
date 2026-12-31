"""Small TrailMesh public report gateway. Place behind an HTTPS reverse proxy."""
import base64
import sqlite3
import time
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

from tools.protocol.report import MAX_ENVELOPE_BYTES, ValidatedReport, validate_report


REPORT_PATH = "/v1/reports"
AUTHOR_LIMIT = 20
FEED_CAPACITY = 4096
RECENT_LIMIT = 32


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
            author_count = db.execute(
                "SELECT count(*) FROM reports WHERE author=?", (report.author_key,)
            ).fetchone()[0]
            if author_count >= AUTHOR_LIMIT:
                return 429
            if db.execute("SELECT count(*) FROM reports").fetchone()[0] >= FEED_CAPACITY:
                return 503
            db.execute("INSERT INTO reports VALUES (?,?,?,?)",
                       (report.bundle_id, report.expires_at_ms, report.author_key, wire))
        return 201

    def recent(self, now):
        with self.db as db:
            db.execute("DELETE FROM reports WHERE expires <= ?", (now,))
            rows = db.execute("SELECT wire FROM reports ORDER BY rowid DESC LIMIT ?", (RECENT_LIMIT,))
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
        if self.path != REPORT_PATH:
            return self.reply(404)
        self.reply(200, self.server.feed.recent(time.time_ns() // 1_000_000))

    def do_POST(self):
        if self.path != REPORT_PATH:
            return self.reply(404)
        lengths = self.headers.get_all("Content-Length", [])
        if len(lengths) != 1 or self.headers.get("Transfer-Encoding"):
            return self.reply(400)
        length = lengths[0]
        if not length.isdecimal() or len(length) > len(str(MAX_ENVELOPE_BYTES)):
            return self.reply(413)
        size = int(length)
        if not 1 <= size <= MAX_ENVELOPE_BYTES:
            return self.reply(413)
        wire = self.rfile.read(size)
        if len(wire) != size:
            return self.reply(400)
        self.reply(self.server.feed.publish(wire, time.time_ns() // 1_000_000))


if __name__ == "__main__":
    with HTTPServer(("127.0.0.1", 8787), Reports) as server:
        server.feed = Feed(Path.home() / "trailmesh-public.sqlite")
        server.serve_forever()
