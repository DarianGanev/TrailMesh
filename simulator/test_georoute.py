import json
from pathlib import Path
import unittest

from simulator.geo_experiment import compare
from simulator.georoute import Attributes, GeoRoute, INPUTS, subscriptions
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
