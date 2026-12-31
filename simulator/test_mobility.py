from collections import Counter
import json
from pathlib import Path
from random import Random
import unittest

from simulator.mobility import HUT_LINKS, HUT_STEPS, JUNCTION, SCENARIOS, pairs, walk
from simulator.routing import POLICIES, generate, replay


class MobilityTests(unittest.TestCase):
    def setUp(self):
        self.config = json.loads(Path(__file__).with_name("linear.json").read_text())
        self.config["duration_s"] = 3600

    def test_same_traffic_and_one_peer_per_step(self):
        messages, _ = generate(self.config, 42)
        for scenario in SCENARIOS:
            config = self.config | {"scenario": scenario}
            traffic, contacts = generate(config, 42)
            self.assertEqual(traffic, messages)
            self.assertEqual(generate(config, 42)[1], contacts)
            slots = [(c.start, node) for c in contacts for node in (c.a, c.b)]
            self.assertEqual(len(slots), len(set(slots)))

    def test_branches_only_connect_through_junction(self):
        config = self.config | {"scenario": "synthetic-branching"}
        previous = {}
        visited = set()
        for _, groups in walk(config, Random(42)):
            for site, nodes in groups.items():
                visited.add(site)
                for node in nodes:
                    old = previous.get(node, site)
                    if old[0] != site[0]:
                        self.assertIn(JUNCTION, (old, site))
                    self.assertLessEqual(abs(old[1] - site[1]), 1)
                    previous[node] = site
        self.assertEqual(visited, {JUNCTION} | {(arm, i) for arm in range(3) for i in range(1, 11)})

    def test_isolated_groups_never_exchange(self):
        config = self.config | {"scenario": "synthetic-isolated"}
        messages, contacts = generate(config, 42)
        self.assertTrue(contacts)
        self.assertTrue(all(c.a % 2 == c.b % 2 for c in contacts))
        blocked = {m.id for m in messages if m.source % 2 != m.destination % 2}
        self.assertTrue(blocked)
        for policy in POLICIES:
            metrics, events = replay(config, messages, contacts, policy)
            self.assertFalse(any(e["delivered"] and e["message"] in blocked for e in events))
            self.assertEqual(metrics["generated"], len(messages))

    def test_hikers_stay_at_hut_and_compete_for_links(self):
        config = self.config | {"scenario": "synthetic-hut"}
        rng = Random(42)
        stays = Counter()
        previous = set()
        crowded = False
        for _, groups in walk(config, rng):
            at_hut = set(groups[JUNCTION])
            for node in previous - at_hut:
                self.assertGreaterEqual(stays[node], HUT_STEPS)
                del stays[node]
            stays.update(at_hut)
            if len(at_hut) > 2 * HUT_LINKS:
                crowded = True
                links = list(pairs({JUNCTION: list(at_hut)}, config["scenario"], rng))
                self.assertEqual(len(links), HUT_LINKS)
            previous = at_hut
        self.assertTrue(crowded)

    def test_indivisible_trail_budget_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "multiple of 3"):
            generate(self.config | {"scenario": "synthetic-hut", "trail_segments": 31}, 1)
