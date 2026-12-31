import json
from pathlib import Path
import unittest

from simulator.sensitivity import experiment, profiles


class SensitivityTests(unittest.TestCase):
    def setUp(self):
        self.base = json.loads(Path(__file__).with_name("linear.json").read_text())

    def test_network_profiles_change_one_factor(self):
        settings = dict(profiles(self.base))
        self.assertEqual(settings["buffer-16"], self.base | {"failures": False})
        for name, config in settings.items():
            if not name.startswith("buffer"):
                self.assertEqual(sum(config[k] != v for k, v in self.base.items()), 1, name)

    def test_paired_runs_keep_traffic_and_charge_for_failures(self):
        base = self.base | {"duration_s": 600}
        for workload, policies in (("private", 4), ("reports", 3)):
            rows = experiment((base, "synthetic-hut", workload, 42))
            self.assertEqual(len(rows), policies * len(dict(profiles(base))))
            self.assertEqual(len({(r["contacts"], r["targets"]) for r in rows}), 1)
            for row in rows:
                if row["profile"].endswith("-loss"):
                    self.assertGreater(row["setup_failures"], 0)
                if row["profile"] == "discovery-100":
                    self.assertEqual(row["discovery_misses"], 0)
