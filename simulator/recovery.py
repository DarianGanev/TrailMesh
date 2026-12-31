"""Crash a disposable SQLite model of one synthetic handoff and replay its frames."""

import argparse
from contextlib import closing
import csv
import os
from pathlib import Path
import sqlite3
import subprocess
import sys
from tempfile import TemporaryDirectory

CRASH_EXIT = 77
RECEIPT_STAGES = ("delivery", "receipt", "confirmation")
STAGES = ("reserve", "save", "ack", "commit", "token_commit", "activate")
POINTS = tuple(f"{side}-{stage}" for stage in STAGES for side in ("before", "after"))


def initialize(folder, tokens):
    for name in ("sender", "receiver"):
        with closing(sqlite3.connect(folder / f"{name}.db")) as db, db:
            db.execute("CREATE TABLE copies (item INTEGER PRIMARY KEY, tokens INTEGER NOT NULL CHECK(tokens >= 0))")
            db.execute("""CREATE TABLE grants (
                transfer INTEGER PRIMARY KEY, item INTEGER UNIQUE, amount INTEGER, committed INTEGER
            )""")
            db.execute("CREATE TABLE receipts (item INTEGER PRIMARY KEY)")
            if name == "sender":
                db.execute("INSERT INTO copies VALUES (1, ?)", (tokens,))


def exchange(folder, *, checkpoint=None, now=0, expires=60):
    """Retry the same item and transfer ID. Only a child process may force a crash."""
    if now >= expires:
        return

    def mark(point):
        if checkpoint:
            checkpoint(point)

    with closing(sqlite3.connect(folder / "sender.db")) as sender, \
            closing(sqlite3.connect(folder / "receiver.db")) as receiver:
        with sender:
            grant = sender.execute("SELECT amount FROM grants WHERE transfer=1").fetchone()
            if grant is None:
                available, = sender.execute("SELECT tokens FROM copies WHERE item=1").fetchone()
                amount = available // 2
                if amount == 0:
                    raise ValueError("A single token cannot be relayed")
                sender.execute("UPDATE copies SET tokens=tokens-? WHERE item=1", (amount,))
                sender.execute("INSERT INTO grants VALUES (1, 1, ?, 0)", (amount,))
            else:
                amount, = grant
            mark("before-reserve")
        mark("after-reserve")

        with receiver:
            receiver.execute("INSERT OR IGNORE INTO copies VALUES (1, 0)")
            receiver.execute("INSERT OR IGNORE INTO grants VALUES (1, 1, ?, 0)", (amount,))
            mark("before-save")
        mark("after-save")

        mark("before-ack")
        accepted = receiver.execute("SELECT amount FROM grants WHERE transfer=1").fetchone()
        mark("after-ack")
        if accepted != (amount,):
            raise ValueError("Unexpected acknowledgment")
        with sender:
            sender.execute("UPDATE grants SET committed=1 WHERE transfer=1")
            mark("before-commit")
        mark("after-commit")

        mark("before-token_commit")
        frame = sender.execute("SELECT transfer, amount FROM grants WHERE committed=1").fetchone()
        mark("after-token_commit")
        with receiver:
            changed = receiver.execute(
                "UPDATE grants SET committed=1 WHERE transfer=? AND amount=? AND committed=0", frame)
            if changed.rowcount:
                receiver.execute("UPDATE copies SET tokens=tokens+? WHERE item=1", (amount,))
            mark("before-activate")
        mark("after-activate")


def snapshot(folder, tokens):
    def read(name):
        with closing(sqlite3.connect(folder / f"{name}.db")) as db:
            if db.execute("PRAGMA integrity_check").fetchone() != ("ok",):
                raise ValueError(f"Corrupt {name} database")
            count, active = db.execute("SELECT count(*), coalesce(sum(tokens),0) FROM copies").fetchone()
            grant = db.execute("SELECT amount, committed FROM grants").fetchone()
            return count, active, grant

    sources, retained, sent = read("sender")
    copies, active, received = read("receiver")
    if sources != 1 or copies != int(received is not None):
        raise ValueError("Copy and grant records disagree")
    if received and (not sent or sent[0] != received[0] or received[1] > sent[1]):
        raise ValueError("Receiver grant has no matching sender state")
    if active != (received[0] if received and received[1] else 0):
        raise ValueError("Forwarding rights do not match durable activation")
    reserved = sent[0] if sent and not active else 0
    if retained + reserved + active != tokens:
        raise ValueError("Forwarding budget changed")
    return dict(retained=retained, reserved=reserved, receiver_copies=copies,
                active=active, sender_committed=bool(sent and sent[1]))


def interrupt(folder, point):
    result = subprocess.run([sys.executable, "-m", "simulator.recovery", "--child", str(folder), point],
                            timeout=30)
    if result.returncode != CRASH_EXIT:
        raise RuntimeError(f"Expected crash at {point}, got {result.returncode}")


def crash_case(tokens, point):
    with TemporaryDirectory() as temp:
        folder = Path(temp)
        initialize(folder, tokens)
        interrupt(folder, point)
        interrupted = snapshot(folder, tokens)

        exchange(folder)
        recovered = snapshot(folder, tokens)
        if recovered["active"] != tokens // 2 or recovered["receiver_copies"] != 1:
            raise ValueError("Transfer did not recover")
        exchange(folder)
        if snapshot(folder, tokens) != recovered:
            raise ValueError("Duplicate replay changed the recovered state")
        return dict(tokens=tokens, crash=point, **interrupted,
                    recovered_active=recovered["active"], recovered_retained=recovered["retained"])


def deliver(folder, checkpoint):
    with closing(sqlite3.connect(folder / "receiver.db")) as receiver, \
            closing(sqlite3.connect(folder / "sender.db")) as sender:
        with receiver:
            receiver.execute("INSERT OR IGNORE INTO copies VALUES (1, 0)")
            receiver.execute("INSERT OR IGNORE INTO receipts VALUES (1)")
            checkpoint("before-delivery")
        checkpoint("after-delivery")
        checkpoint("before-receipt")
        item, = receiver.execute("SELECT item FROM receipts").fetchone()
        checkpoint("after-receipt")
        with sender:
            sender.execute("INSERT OR IGNORE INTO receipts VALUES (?)", (item,))
            checkpoint("before-confirmation")
        checkpoint("after-confirmation")


def delivery_state(folder):
    with closing(sqlite3.connect(folder / "receiver.db")) as receiver, \
            closing(sqlite3.connect(folder / "sender.db")) as sender:
        copies, = receiver.execute("SELECT count(*) FROM copies").fetchone()
        receipts, = receiver.execute("SELECT count(*) FROM receipts").fetchone()
        confirmed, = sender.execute("SELECT count(*) FROM receipts").fetchone()
        if copies != receipts or confirmed > receipts:
            raise ValueError("Receipt and delivery disagree")
        return copies, confirmed


def receipt_case(point):
    with TemporaryDirectory() as temp:
        folder = Path(temp)
        initialize(folder, 1)
        interrupt(folder, point)
        copies, confirmed = delivery_state(folder)
        for _ in range(2):
            deliver(folder, lambda _: None)
            if delivery_state(folder) != (1, 1):
                raise ValueError("Missing or duplicate delivery after restart")
        return dict(crash=point, receiver_copies=copies, confirmed=confirmed,
                    recovered_copies=1, recovered_confirmed=1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=Path("simulator/results/recovery.csv"))
    parser.add_argument("--child", nargs=2, help=argparse.SUPPRESS)
    args = parser.parse_args()
    if args.child:
        temp, point = args.child

        def terminate(stage):
            if stage == point:
                os._exit(CRASH_EXIT)

        if point in POINTS:
            exchange(Path(temp), checkpoint=terminate)
        else:
            deliver(Path(temp), terminate)
        return
    rows = [crash_case(tokens, point) for tokens in (2, 3, 4, 8, 16) for point in POINTS]
    rows.extend(receipt_case(f"{side}-{stage}") for stage in RECEIPT_STAGES for side in ("before", "after"))
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=list(dict.fromkeys(k for row in rows for k in row)))
        writer.writeheader()
        writer.writerows(rows)
    print(f"{len(rows)} synthetic crash and retry cases passed. Results in {args.out}")


if __name__ == "__main__":
    main()
