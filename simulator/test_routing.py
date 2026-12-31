import json
import sqlite3
import unittest
from collections import Counter
from dataclasses import replace
from pathlib import Path
from random import Random
from tempfile import TemporaryDirectory

from simulator.mobility import HUT_LINKS, HUT_STEPS, JUNCTION, SCENARIOS, pairs, walk
from simulator.reachability import coverage, earliest_arrivals
from simulator.recovery import (
    POINTS,
    RECEIPT_STAGES,
    crash_case,
    exchange,
    initialize,
    interrupt,
    receipt_case,
    snapshot,
)
from simulator.routing import POLICIES, Contact, History, Message, Report, generate, replay


def contact(t, a, b):
    return Contact(t, a, b, 10, 1, True)


class RoutingTests(unittest.TestCase):
    def setUp(self):
        self.config = json.loads(Path(__file__).with_name("linear.json").read_text())
        self.message = Message(0, 0, 0, 3, 100, 100)

    def simulate(self, policy, contacts, **settings):
        return replay(self.config | settings, [self.message], contacts, policy)

    def test_seed_replays_identical_contacts_and_results(self):
        config = self.config | {"duration_s": 600}
        trace = generate(config, 42)
        self.assertNotEqual(trace, generate(config, 43))
        for policy in POLICIES:
            self.assertEqual(replay(config, *trace, policy),
                             replay(config, *generate(config, 42), policy))

    def test_only_a_relay_can_reach_destination(self):
        path = [contact(0, 0, 1), contact(10, 1, 3), contact(20, 1, 3)]
        for policy, count in (("direct", 0), ("epidemic", 1), ("spray", 1), ("prophet", 0)):
            metrics, transfers = self.simulate(policy, path)
            self.assertEqual(metrics["delivered"], count, policy)
            self.assertEqual(len(transfers), count * 2)
            self.assertEqual(metrics["mean_latency_s"], 12 if count else None)

    def test_prophet_uses_previous_contacts_only(self):
        path = [contact(0, 1, 3), contact(10, 0, 1), contact(20, 1, 3)]
        metrics, _ = self.simulate("prophet", path)
        self.assertEqual(metrics["delivered"], 1)
        history = History()
        history.meet(1, 3, 0)
        history.meet(0, 1, 1800)
        self.assertAlmostEqual(history.scores[0][3], 0.75 * 0.75 * 0.98 * 0.25)

    def test_odd_token_split_and_single_copy_wait(self):
        path = [contact(0, 0, 1), contact(10, 0, 2), contact(20, 1, 4), contact(30, 1, 3)]
        _, events = self.simulate("spray", path, tokens=3)
        self.assertEqual([(e["receiver"], e["grant"], e["retained"]) for e in events],
                         [(1, 1, 2), (2, 1, 1), (3, 0, 1)])
        self.assertEqual(self.simulate("spray", path, tokens=1)[1], [])

    def test_setup_failure_discovery_loss_and_expiry_at_completion(self):
        path = [Contact(0, 0, 3, 10, 1, False), Contact(10, 0, 3, 10, 10, True),
                contact(98, 0, 3)]
        for policy in POLICIES:
            metrics, events = self.simulate(policy, path)
            self.assertEqual(events, [])
            self.assertEqual(metrics["radio_bytes"], 144)

    def test_exact_capacity_includes_inventory_and_framing(self):
        path = [Contact(0, 0, 3, 2, 1, True)]
        for policy in POLICIES:
            metrics, _ = self.simulate(policy, path, goodput_bytes_s=308)
            self.assertEqual(metrics["radio_bytes"], 308)
            self.assertEqual(metrics["delivered"], 1)
            self.assertEqual(self.simulate(policy, path, goodput_bytes_s=307)[1], [])

    def test_expired_copy_frees_storage_and_rejections_count_as_generated(self):
        messages = [Message(t, i, 0, 3, 100, t + 10) for i, t in enumerate([0, 1, 10])]
        metrics, events = replay(self.config | {"buffer_bytes": 100}, messages,
                                 [contact(10, 0, 3)], "direct")
        self.assertEqual([e["message"] for e in events], [2])
        self.assertEqual(metrics["delivery_ratio"], 1 / 3)
        self.assertEqual(metrics["storage_rejections"], 1)

    def test_single_budget_across_both_directions(self):
        messages = [self.message, Message(0, 1, 3, 0, 100, 100)]
        metrics, events = replay(self.config | {"goodput_bytes_s": 36}, messages,
                                 [contact(0, 0, 3)], "epidemic")
        self.assertEqual([e["message"] for e in events], [0])
        self.assertEqual(metrics["radio_bytes"], 324)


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


class ReachabilityTests(unittest.TestCase):
    def setUp(self):
        self.config = json.loads(Path(__file__).with_name("linear.json").read_text())
        self.item = Message(10, 7, 0, 2, 100, 30)
        self.first = Contact(10, 0, 1, 10, 1, True)
        self.second = Contact(20, 1, 2, 10, 1, True)

    def test_order_and_deadlines(self):
        def paths(links, item=self.item):
            return earliest_arrivals(self.config, [item], links)

        self.assertEqual(paths([self.first, self.second]), {(7, 2): 22})
        self.assertFalse(paths([replace(self.second, start=0), self.first]))
        self.assertFalse(paths([self.first, replace(self.second, start=10)]))
        self.assertFalse(paths([self.first, self.second], replace(self.item, expires=22)))
        self.assertFalse(paths([replace(self.first, start=9), self.second]))

    def test_discovery_setup_and_byte_cutoffs(self):
        for link in (replace(self.first, discovered=False), replace(self.first, setup_failed=True),
                     replace(self.first, setup=10), replace(self.first, cutoff_bytes=291)):
            self.assertFalse(earliest_arrivals(self.config, [self.item], [link, self.second]))
        # Payload stored, confirmation lost. An unrestricted carrier can still forward.
        links = [replace(self.first, cutoff_bytes=292), self.second]
        self.assertEqual(earliest_arrivals(self.config, [self.item], links), {(7, 2): 22})

    def test_reports_count_individual_readers_and_no_path_has_no_rate(self):
        item = Report(10, 7, 0, (0, 0), (1, 2, 3), 100, 30)
        links = [self.first, self.second]
        arrivals = earliest_arrivals(self.config, [item], links)
        self.assertEqual(arrivals, {(7, 1): 12, (7, 2): 22})
        metrics, events = replay(self.config | {"workload": "reports"}, [item], links, "direct")
        result = coverage(arrivals, metrics, events)
        self.assertEqual(result["reachable_coverage"], 0.5)
        self.assertEqual(result["unreachable"], 1)
        self.assertIsNone(coverage({}, {"targets": 3, "delivered": 0}, [])["reachable_coverage"])
        with self.assertRaises(ValueError):
            coverage({}, metrics, events)

    def test_no_congestion_flooding_matches_bound_for_a_single_item(self):
        messages, links = generate(self.config, 1042)
        item = replace(messages[0], created=0, expires=5400, destination=links[0].b,
                       source=links[0].a)
        arrivals = earliest_arrivals(self.config, [item], links)
        _, events = replay(self.config, [item], links, "epidemic")
        self.assertTrue(arrivals)
        self.assertEqual(arrivals, {(e["message"], e["receiver"]): e["time"]
                                    for e in events if e["delivered"]})


class RecoveryTests(unittest.TestCase):
    def test_relay_crashes_preserve_budget_and_commit_order(self):
        for tokens in (2, 3, 4, 8, 16):
            for point in POINTS:
                with self.subTest(tokens=tokens, point=point):
                    result = crash_case(tokens, point)
                    saved = point not in ("before-reserve", "after-reserve", "before-save")
                    committed = point in ("after-commit", "before-token_commit", "after-token_commit",
                                          "before-activate", "after-activate")
                    self.assertEqual(result["receiver_copies"], int(saved))
                    self.assertEqual(result["sender_committed"], committed)
                    self.assertEqual(result["active"], tokens // 2 if point == "after-activate" else 0)
                    self.assertEqual(result["retained"], tokens if point == "before-reserve" else (tokens + 1) // 2)
                    self.assertEqual(result["recovered_retained"] + result["recovered_active"], tokens)

    def test_receipt_requires_saved_delivery_and_durable_confirmation(self):
        for stage in RECEIPT_STAGES:
            for side in ("before", "after"):
                point = f"{side}-{stage}"
                with self.subTest(point=point):
                    result = receipt_case(point)
                    self.assertEqual(result["receiver_copies"], int(point != "before-delivery"))
                    self.assertEqual(result["confirmed"], int(point == "after-confirmation"))

    def test_expired_replay_cannot_activate_pending_grant(self):
        with TemporaryDirectory() as temp:
            folder = Path(temp)
            initialize(folder, 8)
            interrupt(folder, "after-commit")
            exchange(folder, now=60, expires=60)
            state = snapshot(folder, 8)
            self.assertEqual((state["active"], state["reserved"], state["retained"]), (0, 4, 4))

    def test_replay_does_not_restore_tokens_already_forwarded(self):
        with TemporaryDirectory() as temp:
            folder = Path(temp)
            initialize(folder, 8)
            exchange(folder)
            db = sqlite3.connect(folder / "receiver.db")
            try:
                with db:
                    db.execute("UPDATE copies SET tokens=2 WHERE item=1")
                exchange(folder)
                self.assertEqual(db.execute("SELECT tokens FROM copies").fetchall(), [(2,)])
            finally:
                db.close()
