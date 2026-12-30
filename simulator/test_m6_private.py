import unittest

from simulator.m6_private import BASE, compare, demo, sample
from simulator.routing import Message, POLICIES


class PrivateEvaluationTests(unittest.TestCase):
    def test_isolated_recipient_has_no_delay_observation(self):
        message = Message(0, 0, 0, 1, 512, 120)
        row = sample(BASE, [message], [], {}, "spray")
        self.assertEqual(row["recipients_missed"], 1)
        self.assertEqual(row["recipient_rates"], [0])
        self.assertEqual(row["delays_s"], [])
        self.assertIsNone(row["reachable_coverage"])

    def test_shared_targets_and_failures(self):
        rows = compare(("synthetic-isolated", 17199))
        self.assertEqual(len({r["targets"] for r in rows}), 1)
        for profile in ("stable", "interrupted"):
            group = [r for r in rows if r["profile"] == profile]
            self.assertCountEqual([r["policy"] for r in group], POLICIES)
            for key in ("contacts", "reachable", "setup_failures", "discovery_misses"):
                self.assertEqual(len({r[key] for r in group}), 1)
            for row in group:
                self.assertEqual(len(row["delays_s"]), row["delivered"])
                self.assertLessEqual(row["delivered"], row["reachable"])

    def test_only_the_relay_reaches_c(self):
        trace = demo()
        for workload in ("private", "reports"):
            runs = trace[workload]["runs"]
            direct = runs["direct"]["transfers"]
            self.assertFalse(any(t["receiver"] == 2 for t in direct))
            first, second = runs["spray"]["transfers"]
            self.assertEqual(first["receiver"], 1)
            self.assertEqual(first["delivered"], workload == "reports")
            self.assertEqual((second["sender"], second["receiver"]), (1, 2))
            self.assertTrue(second["delivered"])
            self.assertEqual(first["message"], second["message"])
