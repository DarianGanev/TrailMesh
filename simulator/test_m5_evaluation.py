import json
from pathlib import Path
import unittest

from simulator.georoute import INPUTS
from simulator.m5_evaluation import POLICIES, PROFILES, compare


class EvaluationTests(unittest.TestCase):
    def test_paired_traffic_and_warning_assignment(self):
        config = json.loads(Path(__file__).with_name("linear.json").read_text())
        config.update(workload="reports", scenario="synthetic-branching", duration_s=600, messages=20)
        rows = compare((config, None, 8000))
        self.assertEqual(len(rows), len(PROFILES) * len(POLICIES) + len(INPUTS))
        self.assertEqual(len({(r["contacts"], r["targets"]) for r in rows}), 1)
        for profile in PROFILES:
            group = [r for r in rows if r["profile"] == profile]
            self.assertEqual(len({(r["reachable"], r["urgent_targets"]) for r in group}), 1)
            self.assertTrue(all(r["delivered"] <= r["reachable"] for r in group))
        counts = {r["profile"]: r["warnings"] for r in rows}
        self.assertEqual([counts[p] for p in ("rare", "reference", "frequent")], [2, 7, 12])
