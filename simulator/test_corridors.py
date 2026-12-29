import json
from pathlib import Path
import unittest

from simulator.corridors import CorridorRanker, MAX_CELLS, Trail, bucket, disclose
from simulator.corridor_experiment import compare
from simulator.georoute import CELL_BYTES, Attributes
from simulator.routing import Contact, Report, replay


class CorridorTests(unittest.TestCase):
    def setUp(self):
        self.trails = [Trail([(0, 0), (10000, 0)]), Trail([(0, 0), (0, 12000)])]
        self.base = json.loads(Path(__file__).with_name("linear.json").read_text())
        self.base.update(workload="reports")

    def test_only_the_traversed_section_counts(self):
        trail = self.trails[0]
        self.assertTrue(trail.visits((5000, 100), 2000, 6000, 100))
        self.assertFalse(trail.visits((5000, 101), 2000, 6000, 100))
        self.assertFalse(trail.visits((5000, 0), 0, 4000, 100))
        self.assertTrue(trail.visits((10000, 0), 9000, 11000, 1))
        self.assertTrue(trail.visits((0, 0), 19000, 21000, 1))
        bend = Trail([(0, 0), (1000, 0), (1000, 1000)])
        self.assertFalse(bend.visits((500, 500), 0, 2000, 100))

    def test_disclosure_is_nested_and_charged_per_cell(self):
        choices = [0, 1] * 5
        share = lambda percent, error="accurate": disclose(self.trails, choices, 12, percent, error)
        self.assertEqual(share(0), {})
        self.assertLess(share(20).keys(), share(50).keys())
        full = share(100)
        self.assertEqual(len(full), 10)
        for error, count in (("half_wrong", 5), ("wrong", 10), ("stale", 10)):
            altered = share(100, error)
            self.assertEqual(sum(altered[n] != full[n] for n in full), count)
        ranker = CorridorRanker(full, {}, 1000, False)
        self.assertEqual(ranker.exchange_bytes(0, 1), CELL_BYTES * (len(full[0]) + len(full[1])))
        self.assertEqual(ranker.relevance((9999, 0), 0), 1)
        self.assertLess(ranker.relevance((9999, 0), 1), 1)
        self.assertIn(bucket((0, 0)), full[0])
        self.assertEqual(len(Trail([(0, 0), (100000, 0)]).cells()), MAX_CELLS)

    def test_budget_limits_carriers_even_with_disclosure(self):
        item = Report(0, 0, 0, (0, 0), (9,), 1024, 5400)
        links = [Contact(60 * n, 0, n, 60, 2, True) for n in range(1, 10)]
        ranker = CorridorRanker(disclose(self.trails, [0] * 10, 12, 100), {0: Attributes(1)}, 1000, False)
        for tokens, relays in ((2, 1), (4, 2), (8, 3), (16, 4)):
            metrics, events = replay(self.base | {"tokens": tokens}, [item], links, "spray", ranker=ranker)
            self.assertEqual(metrics["delivered"], 1)
            self.assertEqual(len(events), relays + 1)

    def test_all_variants_replay_the_same_walks(self):
        self.base.update(nodes=10, messages=5, duration_s=600)
        rows = compare((self.base, [t.points for t in self.trails], 5200))
        self.assertEqual(len(rows), 144)
        self.assertEqual(len({(r["targets"], r["contacts"]) for r in rows}), 1)
        self.assertTrue(all(r["delivered"] <= r["reachable"] for r in rows))
