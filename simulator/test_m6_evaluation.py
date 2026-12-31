import json
from pathlib import Path
import unittest

from simulator.m5_evaluation import POLICIES, SEEDS as M5_SEEDS
from simulator.m6_evaluation import PROFILES, SEEDS, evaluate


class HeldOutTests(unittest.TestCase):
    def test_policies_share_contacts_and_targets_within_each_case(self):
        self.assertTrue(set(SEEDS).isdisjoint(M5_SEEDS))
        config = json.loads(Path(__file__).with_name("linear.json").read_text())
        config.update(workload="reports", scenario="synthetic-hut", duration_s=1800)
        rows = evaluate((config, None, SEEDS.start))
        for profile, settings in PROFILES.items():
            group = [r for r in rows if r["profile"] == profile]
            self.assertCountEqual([r["policy"] for r in group], POLICIES)
            for key in ("contacts", "targets", "window_targets", "reachable"):
                self.assertEqual(len({r[key] for r in group}), 1)
            for row in group:
                self.assertEqual(row["nodes"], settings["nodes"])
                self.assertLessEqual(row["on_time"], row["window_targets"])
                self.assertLessEqual(row["delivered"], row["reachable"])
