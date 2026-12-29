"""Private-message baselines. Times are seconds, sizes are bytes."""

from collections import defaultdict
from dataclasses import dataclass
from heapq import merge
from math import ceil
from random import Random

POLICIES = ("direct", "epidemic", "spray", "prophet")


@dataclass(frozen=True)
class Message:
    created: int
    id: int
    source: int
    destination: int
    size: int
    expires: int


@dataclass(frozen=True)
class Contact:
    start: int
    a: int
    b: int
    duration: int
    setup: int
    discovered: bool


def generate(config, seed):
    if config["schema"] != 1 or config["scenario"] != "synthetic-linear":
        raise ValueError("Expected a synthetic-linear v1 scenario")
    for key in ("seed", "nodes", "trail_segments", "duration_s", "step_s", "messages",
                "payload_bytes", "ttl_s", "buffer_bytes", "tokens", "goodput_bytes_s",
                "control_bytes", "inventory_entry_bytes", "history_entry_bytes", "frame_bytes"):
        if type(config[key]) is not int or config[key] < (0 if key == "seed" else 1):
            raise ValueError(f"Invalid {key}")
    if config["nodes"] < 2 or not 0 <= config["discovery_probability"] <= 1:
        raise ValueError("Check node count and discovery probability")
    if not config["setup_s"] or any(type(t) is not int or t < 0 for t in config["setup_s"]):
        raise ValueError("Supply nonnegative setup time samples")

    rng = Random(seed)
    nodes = range(config["nodes"])
    end, step = config["duration_s"], config["step_s"]
    messages = []
    for i in range(config["messages"]):
        source, destination = rng.sample(nodes, 2)
        start = rng.randrange(0, end, step)
        messages.append(Message(start, i, source, destination, config["payload_bytes"],
                                start + config["ttl_s"]))

    last = config["trail_segments"]
    positions = [rng.randint(0, last) for _ in nodes]
    directions = [rng.choice((-1, 1)) for _ in nodes]
    contacts = []
    for now in range(0, end, step):
        groups = defaultdict(list)
        for node, position in enumerate(positions):
            groups[position].append(node)
            if position in (0, last):
                directions[node] = 1 if position == 0 else -1
            if rng.random() < 0.8:
                positions[node] += directions[node]

        # Each radio can serve one peer per step. Pair before applying any policy.
        for group in groups.values():
            rng.shuffle(group)
            for a, b in zip(group[::2], group[1::2]):
                contacts.append(Contact(now, a, b, min(step, end - now),
                                        rng.choice(config["setup_s"]),
                                        rng.random() < config["discovery_probability"]))
    return sorted(messages, key=lambda m: (m.created, m.id)), contacts


class History:
    def __init__(self):
        self.scores = defaultdict(dict)
        self.updated = defaultdict(int)

    def meet(self, a, b, now):
        for node, peer in ((a, b), (b, a)):
            scores = self.scores[node]
            units = (now - self.updated[node]) // 1800
            self.updated[node] += units * 1800
            for other in scores:
                scores[other] *= 0.98 ** units
            previous = scores.get(peer, 0)
            scores[peer] = previous + (1 - previous) * 0.75

        # Both endpoints advertise their pre-transitive estimates.
        left, right = self.scores[a].copy(), self.scores[b].copy()
        for node, peer, advertised in ((a, b, right), (b, a, left)):
            local = self.scores[node]
            for other, score in advertised.items():
                if other != node:
                    local[other] = max(local.get(other, 0), local[peer] * score * 0.25)

    def improves(self, sender, peer, destination):
        return self.scores[peer].get(destination, 0) > self.scores[sender].get(destination, 0) + 0.05


def replay(config, messages, contacts, policy):
    """Replay generated slots. Transfers commit atomically at the end of each frame."""
    if policy not in POLICIES:
        raise ValueError(policy)
    buffers = defaultdict(dict)
    history = History()
    events = []
    delivered = {}
    control = data = relay = successful = rejected = peak = 0
    capacity = config["buffer_bytes"]
    speed = config["goodput_bytes_s"]

    def expire(node, now):
        buffers[node] = {m: n for m, n in buffers[node].items() if m.expires > now}

    def admit(node, message, copies):
        nonlocal peak, rejected
        size = sum(m.size for m in buffers[node]) + message.size
        if size > capacity:
            rejected += 1
            return False
        peak = max(peak, size)
        buffers[node][message] = copies
        return True

    # Stable merge admits new messages before contacts in the same slot.
    timeline = merge(messages, contacts,
                     key=lambda event: event.created if isinstance(event, Message) else event.start)
    for event in timeline:
        if isinstance(event, Message):
            expire(event.source, event.created)
            admit(event.source, event, config["tokens"])
            continue
        contact = event
        now, a, b = contact.start, contact.a, contact.b
        if not contact.discovered or contact.duration <= contact.setup:
            continue
        expire(a, now)
        expire(b, now)
        budget = (contact.duration - contact.setup) * speed
        used = config["control_bytes"] + config["inventory_entry_bytes"] * (
            len(buffers[a]) + len(buffers[b]))
        if policy == "prophet":
            used += config["history_entry_bytes"] * (len(history.scores[a]) + len(history.scores[b]))
        control += min(used, budget)
        if used > budget:
            continue
        if policy == "prophet":
            history.meet(a, b, now)

        offers = []
        for sender, peer in ((a, b), (b, a)):
            for m, tokens in buffers[sender].items():
                if not tokens or m in buffers[peer]:
                    continue
                terminal = peer == m.destination
                if not terminal:
                    if policy == "direct" or (policy != "epidemic" and tokens == 1):
                        continue
                    if policy == "prophet" and not history.improves(sender, peer, m.destination):
                        continue
                offers.append((not terminal, m.created, m.id, sender, peer, m))

        before = len(events)
        for forwarding, _, _, sender, peer, m in sorted(offers):
            finish = used + m.size + config["frame_bytes"]
            at = now + contact.setup + ceil(finish / speed)
            if finish > budget or at >= m.expires:
                continue
            grant = 0
            if forwarding:
                grant = 1 if policy == "epidemic" else buffers[sender][m] // 2
            if not admit(peer, m, grant):
                continue
            if forwarding:
                relay += m.size
                if policy != "epidemic":
                    buffers[sender][m] -= grant
            else:
                delivered[m.id] = at - m.created
            used = finish
            control += config["frame_bytes"]
            data += m.size
            events.append(dict(time=at, message=m.id, sender=sender, receiver=peer,
                               delivered=not forwarding, grant=grant, retained=buffers[sender][m]))
        successful += len(events) > before

    metrics = dict(generated=len(messages), delivered=len(delivered),
                   delivery_ratio=len(delivered) / len(messages) if messages else None,
                   mean_latency_s=sum(delivered.values()) / len(delivered) if delivered else None,
                   contacts=len(contacts), successful_contacts=successful,
                   control_bytes=control, payload_bytes=data, relay_bytes=relay,
                   radio_bytes=control + data, peak_bytes=peak, storage_rejections=rejected)
    return metrics, sorted(events, key=lambda e: e["time"])
