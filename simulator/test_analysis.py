from importlib.util import find_spec
import unittest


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
