import json
import unittest
from hashlib import sha256
from importlib.util import find_spec
from pathlib import Path
from tempfile import TemporaryDirectory

from simulator.georoute import INPUTS
from simulator.m5_evaluation import POLICIES
from simulator.m5_evaluation import PROFILES as M5_PROFILES
from simulator.m5_evaluation import SEEDS as M5_SEEDS
from simulator.m5_evaluation import compare as compare_m5
from simulator.m6_evaluation import PROFILES, SEEDS, evaluate
from simulator.m6_private import BASE, compare, demo, sample
from simulator.routing import POLICIES as PRIVATE_POLICIES
from simulator.routing import Message
from simulator.run import checked_runs, write_runs
from simulator.sensitivity import experiment, profiles


class RunFileTests(unittest.TestCase):
    def test_batches_keep_seed_order_and_detect_edits(self):
        with TemporaryDirectory() as directory:
            folder = Path(directory)
            path = folder / "runs.csv"
            batches = [({"seed": 3, "policy": "direct"}, {"seed": 3, "policy": "spray"}),
                       ({"seed": 1, "policy": "direct"},)]
            write_runs(path, list, batches, workers=2)
            self.assertEqual(path.read_text().splitlines(),
                             ["seed,policy", "3,direct", "3,spray", "1,direct"])

            manifest = {"runs_sha256": sha256(path.read_bytes()).hexdigest()}
            (folder / "manifest.json").write_text(json.dumps(manifest))
            self.assertEqual(checked_runs(folder), (manifest, path))
            path.write_bytes(b"seed,policy")
            with self.assertRaisesRegex(ValueError, "Runs do not match manifest"):
                checked_runs(folder)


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


@unittest.skipUnless(find_spec("numpy"), "Optional analysis dependencies are missing")
class AnalysisTests(unittest.TestCase):
    def test_matched_differences_resample_whole_seeds(self):
        from simulator.analysis import summarize

        manifest = {"seeds": [1, 2, 3], "scenarios": ["a", "b"]}
        groups = {}
        for profile, gain in (("buffer-16", 0), ("buffer-32", 10)):
            groups["private", "spray", profile] = {
                (seed, layout): dict(delivered=delivered + gain, targets=100, radio_bytes=1000,
                                     mean_latency_s=60 if delivered + gain else None,
                                     storage_rejections=0, discovery_misses=0, setup_failures=0,
                                     disconnected_links=0, partial_frames=0, lost_confirmations=0,
                                     recovered_grants=0)
                for seed, delivered in enumerate((0, 40, 80), 1) for layout in ("a", "b")
            }
        stats, comparisons = summarize(manifest, groups)
        baseline = stats["private", "spray", "buffer-16"]
        self.assertEqual(baseline["mean_latency_min"], 1)
        self.assertEqual(baseline["seed_median"], 40)
        self.assertEqual(baseline["missed"], 360)
        self.assertLess(baseline["ci_low"], baseline["ci_high"])
        self.assertEqual(len(comparisons), 1)
        for metric in ("delta_pp", "ci_low_pp", "ci_high_pp"):
            self.assertAlmostEqual(comparisons[0][metric], 10)


class EvaluationTests(unittest.TestCase):
    def test_paired_traffic_and_warning_assignment(self):
        config = json.loads(Path(__file__).with_name("linear.json").read_text())
        config.update(workload="reports", scenario="synthetic-branching", duration_s=600, messages=20)
        rows = compare_m5((config, None, 8000))
        self.assertEqual(len(rows), len(M5_PROFILES) * len(POLICIES) + len(INPUTS))
        self.assertEqual(len({(r["contacts"], r["targets"]) for r in rows}), 1)
        for profile in M5_PROFILES:
            group = [r for r in rows if r["profile"] == profile]
            self.assertEqual(len({(r["reachable"], r["urgent_targets"]) for r in group}), 1)
            self.assertTrue(all(r["delivered"] <= r["reachable"] for r in group))
        counts = {r["profile"]: r["warnings"] for r in rows}
        self.assertEqual([counts[p] for p in ("rare", "reference", "frequent")], [2, 7, 12])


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
            self.assertCountEqual([r["policy"] for r in group], PRIVATE_POLICIES)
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
