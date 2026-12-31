import json
import unittest
from dataclasses import replace
from pathlib import Path

from simulator.georoute import GeoRoute
from simulator.reader_experiment import compare
from simulator.routing import Contact, Message, Report, generate, relevant, replay
from simulator.urgent_experiment import WINDOW, AreaPriority, Warnings, outcomes


def link(start, a, b, cutoff=None):
    return Contact(start, a, b, 10, 1, True, cutoff_bytes=cutoff)


class DistributionTests(unittest.TestCase):
    def setUp(self):
        self.config = json.loads(Path(__file__).with_name("linear.json").read_text())
        self.reports = self.config | {"workload": "reports"}
        self.report = Report(0, 0, 0, (0, 4), (1, 2), 100, 100)
        self.message = Message(0, 0, 0, 3, 100, 100)

    def test_interest_respects_trail_distance_and_disconnected_paths(self):
        self.assertTrue(relevant((0, 1), (2, 2), "synthetic-branching", 3))
        self.assertFalse(relevant((0, 2), (2, 2), "synthetic-branching", 3))
        self.assertFalse(relevant((0, 0), (1, 0), "synthetic-isolated", 3))
        reports, _ = generate(self.reports | {"scenario": "synthetic-isolated"}, 42)
        for report in reports:
            self.assertNotIn(report.source, report.recipients)
            self.assertTrue(all(node % 2 == report.source % 2 for node in report.recipients))

    def test_terminal_copies_do_not_forward_or_consume_tokens(self):
        path = [link(0, 0, 1), link(10, 1, 2), link(20, 0, 1), link(30, 0, 2)]
        metrics, events = replay(self.reports | {"tokens": 1}, [self.report], path, "spray")
        self.assertEqual([(e["sender"], e["receiver"]) for e in events], [(0, 1), (0, 2)])
        self.assertEqual(metrics["report_coverage"], 1)
        self.assertEqual(metrics["mean_fan_out"], 2)
        _, flood = replay(self.reports, [self.report], path, "epidemic")
        self.assertEqual(flood[1]["sender"], 1)

    def test_relay_is_not_a_relevant_delivery(self):
        path = [link(0, 0, 3), link(10, 3, 1)]
        metrics, _ = replay(self.reports, [self.report], path, "spray")
        self.assertEqual(metrics["report_coverage"], 0.5)
        self.assertEqual(metrics["relay_bytes"], 100)
        metrics, _ = replay(self.reports, [replace(self.report, recipients=())], path, "direct")
        self.assertIsNone(metrics["report_coverage"])

    def test_failure_injection_preserves_the_original_trace(self):
        config = self.reports | {"duration_s": 600}
        original, links = generate(config, 17)
        noisy = config | {"failures": True}
        reports, impaired = generate(noisy, 17)
        self.assertEqual(original, reports)
        self.assertEqual(links, [replace(c, setup_failed=False, cutoff_bytes=None) for c in impaired])
        self.assertEqual(impaired, generate(noisy, 17)[1])
        self.assertTrue(any(c.setup_failed for c in impaired))
        self.assertTrue(any(c.cutoff_bytes is not None for c in impaired))

    def test_discovery_setup_and_inventory_fail_before_payload(self):
        path = [replace(link(0, 0, 3), discovered=False), replace(link(10, 0, 3), setup_failed=True),
                link(20, 0, 3, 50)]
        stats, events = replay(self.config, [self.message], path, "direct")
        self.assertEqual(events, [])
        self.assertEqual(stats["radio_bytes"], 50)
        self.assertEqual((stats["discovery_misses"], stats["setup_failures"]), (1, 1))

    def test_partial_frame_charges_bytes_without_creating_a_copy(self):
        # 144 inventory + 48 header + 50 of the 100 payload bytes.
        path = [link(0, 0, 1, 242), link(10, 1, 3), link(20, 0, 1), link(30, 1, 3)]
        stats, events = replay(self.config, [self.message], path, "spray")
        self.assertEqual(stats["partial_frames"], 1)
        self.assertEqual(stats["payload_bytes"], 250)
        self.assertEqual(stats["successful_contacts"], 2)
        self.assertEqual(events[1]["grant"], 4)
        self.assertEqual(stats["delivered"], 1)

    def test_lost_confirmation_blocks_relay_until_same_peer_reconciles(self):
        path = [link(0, 0, 1, 292), link(10, 1, 3), link(20, 0, 1),
                link(30, 0, 1), link(40, 1, 2), link(50, 2, 3)]
        stats, events = replay(self.config, [self.message], path, "spray")
        self.assertEqual((stats["lost_confirmations"], stats["recovered_grants"]), (1, 1))
        self.assertEqual([(e["receiver"], e["grant"], e["retained"]) for e in events],
                         [(1, 0, 4), (2, 2, 2), (3, 0, 2)])

    def test_lost_terminal_confirmation_does_not_duplicate_delivery(self):
        path = [link(0, 0, 1, 300), link(10, 0, 1)]
        stats, events = replay(self.reports, [self.report], path, "spray")
        self.assertEqual(stats["lost_confirmations"], 1)
        self.assertEqual(stats["report_coverage"], 0.5)
        self.assertEqual(len(events), 1)
        self.assertFalse(events[0]["confirmed"])
        self.assertEqual(stats["radio_bytes"], 300 + 160)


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


class WarningTests(unittest.TestCase):
    def setUp(self):
        self.config = json.loads(Path(__file__).with_name("linear.json").read_text())
        self.config.update(workload="reports", buffer_bytes=4096)
        self.items = [Report(i * 60, i, 0, (0, i), (1,), 1024, 5400) for i in range(3)]
        self.alerts = Warnings(frozenset({1, 2}))

    def test_only_one_warning_jumps_the_queue(self):
        _, events = replay(self.config, self.items, [Contact(180, 0, 1, 60, 2, True)],
                           "spray", urgency=self.alerts)
        self.assertEqual([e["message"] for e in events], [1, 0, 2])
        _, late = replay(self.config, self.items, [Contact(1200, 0, 1, 60, 2, True)],
                         "spray", urgency=self.alerts)
        self.assertEqual([e["message"] for e in late], [0, 1, 2])

    def test_reserve_keeps_a_slot_for_an_incoming_warning(self):
        self.config["buffer_bytes"] = 2048
        items = self.items[:2] + [Report(140, 3, 2, (0, 0), (1,), 1024, 5400)]
        links = [Contact(120, 0, 1, 60, 2, True), Contact(180, 2, 1, 60, 2, True)]
        _, events = replay(self.config, items, links, "spray", urgency=Warnings({3}, 1024))
        self.assertEqual([e["message"] for e in events], [0, 3])

    def test_deadline_counts_misses_and_excludes_short_follow_up(self):
        events = [dict(message=0, time=WINDOW, delivered=True),
                  dict(message=1, time=80, delivered=False)]
        result = outcomes(self.items, events, {0, 1, 2}, WINDOW + 60)
        self.assertEqual(result["window_targets"], 2)
        self.assertEqual(result["on_time"], 1)
        self.assertEqual(result["capped_seconds"], WINDOW * 2)
        self.assertEqual(result["urgent_delivered"], 1)

    def test_disclosure_cost_control_and_neutral_unknown_peer(self):
        shared = GeoRoute({1: (0, 0)}, {}, 3, False)
        cells = AreaPriority(shared, "cells")
        padded = AreaPriority(shared, "padded")
        self.assertEqual(cells.exchange_bytes(0, 1), padded.exchange_bytes(0, 1))
        args = (0, (0, 1), 1024, 20, 5400, 1)
        self.assertGreater(cells.priority(0, 1, *args), padded.priority(0, 1, *args))
        self.assertEqual(cells.priority(1, 0, *args), padded.priority(1, 0, *args))
