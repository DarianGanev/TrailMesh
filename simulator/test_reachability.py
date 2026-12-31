import json
from dataclasses import replace
from pathlib import Path
import unittest

from simulator.reachability import coverage, earliest_arrivals
from simulator.routing import Contact, Message, Report, generate, replay


class ReachabilityTests(unittest.TestCase):
    def setUp(self):
        self.config = json.loads(Path(__file__).with_name("linear.json").read_text())
        self.item = Message(10, 7, 0, 2, 100, 30)
        self.first = Contact(10, 0, 1, 10, 1, True)
        self.second = Contact(20, 1, 2, 10, 1, True)

    def test_order_and_deadlines(self):
        def paths(links, item=self.item):
            return earliest_arrivals(self.config, [item], links)

        self.assertEqual(paths([self.first, self.second]), {(7, 2): 22})
        self.assertFalse(paths([replace(self.second, start=0), self.first]))
        self.assertFalse(paths([self.first, replace(self.second, start=10)]))
        self.assertFalse(paths([self.first, self.second], replace(self.item, expires=22)))
        self.assertFalse(paths([replace(self.first, start=9), self.second]))

    def test_discovery_setup_and_byte_cutoffs(self):
        for link in (replace(self.first, discovered=False), replace(self.first, setup_failed=True),
                     replace(self.first, setup=10), replace(self.first, cutoff_bytes=291)):
            self.assertFalse(earliest_arrivals(self.config, [self.item], [link, self.second]))
        # Payload stored, confirmation lost. An unrestricted carrier can still forward.
        links = [replace(self.first, cutoff_bytes=292), self.second]
        self.assertEqual(earliest_arrivals(self.config, [self.item], links), {(7, 2): 22})

    def test_reports_count_individual_readers_and_no_path_has_no_rate(self):
        item = Report(10, 7, 0, (0, 0), (1, 2, 3), 100, 30)
        links = [self.first, self.second]
        arrivals = earliest_arrivals(self.config, [item], links)
        self.assertEqual(arrivals, {(7, 1): 12, (7, 2): 22})
        metrics, events = replay(self.config | {"workload": "reports"}, [item], links, "direct")
        result = coverage(arrivals, metrics, events)
        self.assertEqual(result["reachable_coverage"], 0.5)
        self.assertEqual(result["unreachable"], 1)
        self.assertIsNone(coverage({}, {"targets": 3, "delivered": 0}, [])["reachable_coverage"])
        with self.assertRaises(ValueError):
            coverage({}, metrics, events)

    def test_no_congestion_flooding_matches_bound_for_a_single_item(self):
        messages, links = generate(self.config, 1042)
        item = replace(messages[0], created=0, expires=5400, destination=links[0].b,
                       source=links[0].a)
        arrivals = earliest_arrivals(self.config, [item], links)
        _, events = replay(self.config, [item], links, "epidemic")
        self.assertTrue(arrivals)
        self.assertEqual(arrivals, {(e["message"], e["receiver"]): e["time"]
                                    for e in events if e["delivered"]})
