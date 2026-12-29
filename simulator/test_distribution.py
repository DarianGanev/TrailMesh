import json
from dataclasses import replace
from pathlib import Path
import unittest

from simulator.routing import Contact, Message, Report, generate, relevant, replay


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
