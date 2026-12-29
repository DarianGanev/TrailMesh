from pathlib import Path
import sqlite3
from tempfile import TemporaryDirectory
import unittest

from simulator.recovery import (POINTS, RECEIPT_STAGES, crash_case, exchange, initialize,
                                interrupt, receipt_case, snapshot)


class RecoveryTests(unittest.TestCase):
    def test_relay_crashes_preserve_budget_and_commit_order(self):
        for tokens in (2, 3, 4, 8, 16):
            for point in POINTS:
                with self.subTest(tokens=tokens, point=point):
                    result = crash_case(tokens, point)
                    saved = point not in ("before-reserve", "after-reserve", "before-save")
                    committed = point in ("after-commit", "before-token_commit", "after-token_commit",
                                          "before-activate", "after-activate")
                    self.assertEqual(result["receiver_copies"], int(saved))
                    self.assertEqual(result["sender_committed"], committed)
                    self.assertEqual(result["active"], tokens // 2 if point == "after-activate" else 0)
                    self.assertEqual(result["retained"], tokens if point == "before-reserve" else (tokens + 1) // 2)
                    self.assertEqual(result["recovered_retained"] + result["recovered_active"], tokens)

    def test_receipt_requires_saved_delivery_and_durable_confirmation(self):
        for stage in RECEIPT_STAGES:
            for side in ("before", "after"):
                point = f"{side}-{stage}"
                with self.subTest(point=point):
                    result = receipt_case(point)
                    self.assertEqual(result["receiver_copies"], int(point != "before-delivery"))
                    self.assertEqual(result["confirmed"], int(point == "after-confirmation"))

    def test_expired_replay_cannot_activate_pending_grant(self):
        with TemporaryDirectory() as temp:
            folder = Path(temp)
            initialize(folder, 8)
            interrupt(folder, "after-commit")
            exchange(folder, now=60, expires=60)
            state = snapshot(folder, 8)
            self.assertEqual((state["active"], state["reserved"], state["retained"]), (0, 4, 4))

    def test_replay_does_not_restore_tokens_already_forwarded(self):
        with TemporaryDirectory() as temp:
            folder = Path(temp)
            initialize(folder, 8)
            exchange(folder)
            db = sqlite3.connect(folder / "receiver.db")
            try:
                with db:
                    db.execute("UPDATE copies SET tokens=2 WHERE item=1")
                exchange(folder)
                self.assertEqual(db.execute("SELECT tokens FROM copies").fetchall(), [(2,)])
            finally:
                db.close()
