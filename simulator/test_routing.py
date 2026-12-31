import json
from pathlib import Path
import unittest

from simulator.routing import Contact, History, Message, POLICIES, generate, replay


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
