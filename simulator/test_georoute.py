import json
import unittest
from pathlib import Path

from simulator.corridor_experiment import compare as compare_corridors
from simulator.corridors import MAX_CELLS, CorridorRanker, Trail, bucket, disclose
from simulator.geo_experiment import compare
from simulator.georoute import CELL_BYTES, INPUTS, Attributes, GeoRoute, subscriptions
from simulator.routing import Contact, Report, replay


class GeoRouteTests(unittest.TestCase):
    def setUp(self):
        self.config = json.loads(Path(__file__).with_name("linear.json").read_text())
        self.config.update(workload="reports", goodput_bytes_s=400)
        self.attributes = {0: Attributes(0.25), 1: Attributes(1.0)}
        self.items = [Report(i, i, 0, (0, 9), (1,), 100, 100) for i in (0, 1)]
        self.contact = Contact(10, 0, 1, 2, 1, True)

    def test_priority_fixture_and_ablations(self):
        def score(omit=None):
            ranker = GeoRoute({}, self.attributes, 3, False, omit)
            return ranker.priority(0, 1, 1, (0, 9), 256, 50, 100, 1)

        # No area shared: neutral relevance, zero carrier gain, one half-life.
        self.assertAlmostEqual(score(), 0.575 / 32)
        self.assertAlmostEqual(score("freshness"), 2 * score())
        self.assertEqual(score("carrier"), score())
        for key in ("severity", "relevance", "diversity", "evidence"):
            self.assertLess(score(key), score())
        with self.assertRaises(ValueError):
            Attributes(float("nan"))

    def test_area_sharing_is_optional_coarse_and_charged(self):
        centers = {0: (0, 2), 1: (0, 9)}
        self.assertEqual(subscriptions(centers, 42), {})
        areas = subscriptions(centers, 42, 1)
        self.assertEqual(areas, {0: (0, 0), 1: (0, 2)})
        ranker = GeoRoute(areas, self.attributes, 3, False)
        base = GeoRoute({}, self.attributes, 3, False)
        args = (0, 1, 1, (0, 9), 256, 50, 100, 1)
        self.assertGreater(ranker.priority(*args), base.priority(*args))
        for omit in (None, *INPUTS):
            metrics, _ = replay(self.config, [], [self.contact], "spray",
                                ranker=GeoRoute(areas, self.attributes, 3, False, omit))
            self.assertEqual(metrics["control_bytes"], self.config["control_bytes"] + 16)

    def test_ranking_only_changes_order_inside_a_class(self):
        ranker = GeoRoute({}, self.attributes, 3, False)
        _, base = replay(self.config, self.items, [self.contact], "spray")
        _, ranked = replay(self.config, self.items, [self.contact], "spray", ranker=ranker)
        self.assertEqual([e["message"] for e in base], [0])
        self.assertEqual([e["message"] for e in ranked], [1])
        self.assertEqual(ranked[0]["retained"], self.config["tokens"])
        relay = Report(1, 1, 0, (0, 9), (2,), 100, 100)
        _, mixed = replay(self.config, [self.items[0], relay], [self.contact], "spray", ranker=ranker)
        self.assertEqual([e["message"] for e in mixed], [0])

    def test_variants_replay_the_same_trace(self):
        job = (self.config | {"duration_s": 600}, "baseline", 4100)
        rows = compare(job)
        self.assertEqual(rows, compare(job))
        self.assertEqual(len(rows), 5 + len(INPUTS))
        self.assertEqual(len({(r["contacts"], r["targets"], r["reachable"]) for r in rows}), 1)
        self.assertEqual(len({r["shared_areas"] for r in rows if r["policy"] == "georoute"
                              or r["policy"].startswith("without_")}), 1)

    def test_private_traffic_cannot_use_geo_inputs(self):
        with self.assertRaisesRegex(ValueError, "public reports"):
            replay(self.config | {"workload": "private"}, [], [], "spray",
                   ranker=GeoRoute({}, {}, 3, False))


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
        rows = compare_corridors((self.base, [t.points for t in self.trails], 5200))
        self.assertEqual(len(rows), 144)
        self.assertEqual(len({(r["targets"], r["contacts"]) for r in rows}), 1)
        self.assertTrue(all(r["delivered"] <= r["reachable"] for r in rows))
