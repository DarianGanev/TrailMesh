import json
from pathlib import Path
import unittest

from simulator.georoute import GeoRoute
from simulator.routing import Contact, Report, replay
from simulator.urgent_experiment import AreaPriority, WINDOW, Warnings, outcomes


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
