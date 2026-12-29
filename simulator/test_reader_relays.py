import json
from pathlib import Path
import unittest

from simulator.reader_experiment import compare
from simulator.routing import Contact, Report, replay


def link(start, a, b, cutoff=None):
    return Contact(start, a, b, 10, 1, True, cutoff_bytes=cutoff)


class ReaderRelayTests(unittest.TestCase):
    def setUp(self):
        self.base = json.loads(Path(__file__).with_name("linear.json").read_text())
        self.base.update(workload="reports", tokens=4)
        self.report = Report(0, 0, 0, (0, 0), (1, 2, 3, 4), 100, 100)

    def test_readers_share_existing_grants_until_one_remains(self):
        chain = [link(i * 10, i, i + 1) for i in range(4)]
        metrics, events = replay(self.base, [self.report], chain, "spray", reader_relays=True)
        self.assertEqual(metrics["delivered"], 3)
        self.assertEqual([(e["grant"], e["retained"]) for e in events], [(2, 2), (1, 1), (0, 1)])

    def test_missing_ack_saves_report_but_blocks_forwarding_until_reconciliation(self):
        links = [link(0, 0, 1, 292), link(10, 1, 2), link(20, 0, 1), link(30, 1, 2)]
        stats, events = replay(self.base, [self.report], links, "spray", reader_relays=True)
        self.assertEqual(stats["recovered_grants"], 1)
        self.assertEqual([(e["receiver"], e["grant"]) for e in events], [(1, 0), (2, 1)])
        self.assertGreater(events[1]["time"], 30)

    def test_reserve_applies_within_one_contact_and_still_admits_local_reports(self):
        items = [Report(0, i, 0, (0, 0), (), 100, 100) for i in (1, 2)]
        items.append(Report(10, 3, 2, (1, 1), (1,), 100, 100))
        config = self.base | {"buffer_bytes": 200}
        stats, events = replay(config, items, [link(0, 0, 1), link(10, 2, 1)], "spray",
                               reader_relays=True, relay_limit=100)
        self.assertEqual([e["message"] for e in events], [1, 3])
        self.assertEqual(stats["delivered"], 1)

    def test_private_messages_cannot_use_reader_forwarding(self):
        with self.assertRaises(ValueError):
            replay(self.base | {"workload": "private"}, [], [], "spray", reader_relays=True)

    def test_controls_share_traces(self):
        rows = compare((self.base | {"duration_s": 600, "messages": 10}, None, 6000))
        self.assertEqual(len(rows), 27)
        self.assertEqual(len({(r["contacts"], r["targets"]) for r in rows}), 1)
