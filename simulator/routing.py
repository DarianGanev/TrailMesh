"""Private-message and public-report baselines. Times are seconds, sizes are bytes."""

from collections import Counter, defaultdict
from dataclasses import dataclass, replace
from heapq import merge
from math import ceil
from random import Random

from .mobility import SCENARIOS, pairs, walk

REPORT_POLICIES = ("direct", "epidemic", "spray")
POLICIES = (*REPORT_POLICIES, "prophet")


@dataclass(frozen=True)
class Message:
    created: int
    id: int
    source: int
    destination: int
    size: int
    expires: int


@dataclass(frozen=True)
class Report:
    created: int
    id: int
    source: int
    site: tuple[float, float]
    recipients: tuple[int, ...]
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
    setup_failed: bool = False
    cutoff_bytes: int | None = None


def relevant(site, center, scenario, radius):
    arm, distance = site
    other, offset = center
    if arm == other:
        return abs(distance - offset) <= radius
    return scenario != "synthetic-isolated" and distance + offset <= radius


def inject_failures(contacts, config, seed):
    # Draw independently of the walk and of the amount each policy sends.
    rng = Random(f"links-{seed}")
    setup = config["setup_failure_probability"]
    drop = config["disconnect_probability"]
    if not (0 <= setup <= 1 and 0 <= drop <= 1):
        raise ValueError("Invalid failure probability")
    for contact in contacts:
        budget = (contact.duration - contact.setup) * config["goodput_bytes_s"]
        if not contact.discovered or budget <= 0:
            yield contact
        elif rng.random() < setup:
            yield replace(contact, setup_failed=True)
        elif rng.random() < drop:
            yield replace(contact, cutoff_bytes=rng.randrange(budget))
        else:
            yield contact


def generate(config, seed, *, on_centers=None):
    if config["schema"] != 1 or config["scenario"] not in SCENARIOS:
        raise ValueError("Expected a supported v1 scenario")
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

    if config.get("workload", "private") not in ("private", "reports"):
        raise ValueError("Invalid workload")
    public = config.get("workload") == "reports"
    scheduled = defaultdict(list)
    if public:
        radius = config["interest_radius_segments"]
        if type(radius) is not int or radius < 0:
            raise ValueError("Invalid interest radius")
        for m in messages:
            scheduled[m.created].append(m)
        messages = []

    contacts = []
    for now, groups in walk(config, rng):
        if public and (now == 0 or now in scheduled):
            sites = {node: site for site, group in groups.items() for node in group}
            if now == 0:
                centers = sites
                if on_centers is not None:
                    on_centers(centers)
            for m in scheduled[now]:
                site = sites[m.source]
                recipients = tuple(node for node in nodes if node != m.source and
                                   relevant(site, centers[node], config["scenario"], radius))
                messages.append(Report(now, m.id, m.source, site, recipients, m.size, m.expires))

        for a, b in pairs(groups, config["scenario"], rng):
            contacts.append(Contact(now, a, b, min(step, end - now),
                                    rng.choice(config["setup_s"]),
                                    rng.random() < config["discovery_probability"]))
    if config.get("failures"):
        contacts = list(inject_failures(contacts, config, seed))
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


def replay(config, messages, contacts, policy, *, ranker=None, reader_relays=False, relay_limit=None,
           urgency=None):
    """Replay one workload without sharing delivery state between carriers."""
    if policy not in POLICIES:
        raise ValueError(policy)
    public = config.get("workload") == "reports"
    if ranker is not None and (not public or policy != "spray"):
        raise ValueError("GeoRoute ranks only limited-copy public reports")
    if (reader_relays or relay_limit is not None or urgency is not None) and (not public or policy != "spray"):
        raise ValueError("Reader forwarding requires limited-copy public reports")
    if relay_limit is not None and not 0 <= relay_limit <= config["buffer_bytes"]:
        raise ValueError("Invalid relay storage limit")
    if public and policy == "prophet":
        raise ValueError("PRoPHET needs a single destination")
    ack = config.get("ack_bytes", 0)
    if not 0 <= ack < config["frame_bytes"]:
        raise ValueError("Confirmation must fit inside the frame overhead")
    header = config["frame_bytes"] - ack
    pending = defaultdict(dict)
    buffers = defaultdict(dict)
    history = History()
    events = []
    delivered = {}
    control = data = relay = successful = rejected = peak = 0
    partial = lost = recovered = failed = missed = cut = 0
    capacity = config["buffer_bytes"]
    speed = config["goodput_bytes_s"]

    def expire(node, now):
        buffers[node] = {m: n for m, n in buffers[node].items() if m.expires > now}

    def fits(node, message, forwarding=False):
        nonlocal rejected
        size = sum(m.size for m in buffers[node]) + message.size
        if forwarding and relay_limit is not None and size > relay_limit:
            return False
        if urgency and node != message.source and not urgency.admit(message.id, size, capacity):
            return False
        if size > capacity:
            rejected += 1
            return False
        return True

    def store(node, message, copies):
        nonlocal peak
        buffers[node][message] = copies
        peak = max(peak, sum(m.size for m in buffers[node]))

    # Stable merge admits new messages before contacts in the same slot.
    timeline = merge(messages, contacts,
                     key=lambda event: event.created if isinstance(event, (Message, Report)) else event.start)
    for event in timeline:
        if isinstance(event, (Message, Report)):
            expire(event.source, event.created)
            if fits(event.source, event):
                store(event.source, event, config["tokens"])
            continue
        contact = event
        now, a, b = contact.start, contact.a, contact.b
        if not contact.discovered:
            missed += 1
            continue
        if contact.setup_failed or contact.duration <= contact.setup:
            failed += 1
            continue
        expire(a, now)
        expire(b, now)
        budget = (contact.duration - contact.setup) * speed
        limit = budget if contact.cutoff_bytes is None else contact.cutoff_bytes
        cut += limit < budget
        used = config["control_bytes"] + config["inventory_entry_bytes"] * (
            len(buffers[a]) + len(buffers[b]))
        if policy == "prophet":
            used += config["history_entry_bytes"] * (len(history.scores[a]) + len(history.scores[b]))
        if ranker is not None:
            used += ranker.exchange_bytes(a, b)
        control += min(used, limit)
        if used > limit:
            continue
        if policy == "prophet":
            history.meet(a, b, now)

        # A completed inventory reconciles previously stored, unconfirmed grants.
        for sender, peer in ((a, b), (b, a)):
            for m, grant in pending.pop((sender, peer), {}).items():
                if m in buffers[peer] and now + contact.setup + ceil(used / speed) < m.expires:
                    buffers[peer][m] = grant
                    recovered += 1

        offers = []
        for sender, peer in ((a, b), (b, a)):
            if ranker is not None:
                counts = Counter(ranker.diversity_cell(m.site) for m in buffers[sender])
            for m, tokens in buffers[sender].items():
                if not tokens or m in buffers[peer]:
                    continue
                terminal = peer in m.recipients if public else peer == m.destination
                if not terminal:
                    if policy == "direct" or (policy != "epidemic" and tokens == 1):
                        continue
                    if policy == "prophet" and not history.improves(sender, peer, m.destination):
                        continue
                priority = 0.0
                if ranker is not None:
                    priority = ranker.priority(sender, peer, m.id, m.site, m.size, now - m.created,
                                               m.expires - m.created, counts[ranker.diversity_cell(m.site)])
                offers.append((not terminal, -priority, m.created, m.id, sender, peer, m))

        accepted = False
        offers.sort()
        if urgency:
            urgency.prioritize(offers, now)
        for forwarding, _, _, _, sender, peer, m in offers:
            finish = used + m.size + config["frame_bytes"]
            at = now + contact.setup + ceil((finish - ack) / speed)
            if finish > budget or at >= m.expires:
                continue
            if not fits(peer, m, forwarding):
                continue
            sent = min(finish, limit) - used
            payload = min(m.size, max(0, sent - header))
            data += payload
            control += sent - payload
            if payload < m.size:
                if sent:
                    partial += 1
                    events.append(dict(time=now + contact.setup + ceil(limit / speed),
                                       message=m.id, sender=sender, receiver=peer,
                                       delivered=False, interrupted=True, payload_bytes=payload))
                break

            confirmed = finish <= limit
            grant = 0
            if policy == "epidemic" and (forwarding or public):
                grant = 1
            elif forwarding or (reader_relays and buffers[sender][m] > 1):
                grant = buffers[sender][m] // 2
                buffers[sender][m] -= grant
                if not confirmed:
                    pending[sender, peer][m] = grant
                    grant = 0
            store(peer, m, grant)
            accepted = True
            used = finish
            lost += not confirmed
            if forwarding:
                relay += m.size
            else:
                delivered[m.id, peer] = at - m.created
            events.append(dict(time=at, message=m.id, sender=sender, receiver=peer,
                               delivered=not forwarding, confirmed=confirmed,
                               grant=grant, retained=buffers[sender][m]))
            if not confirmed:
                break
        successful += accepted

    targets = sum(len(m.recipients) for m in messages) if public else len(messages)
    metrics = dict(generated=len(messages), delivered=len(delivered),
                   targets=targets, delivery_ratio=len(delivered) / targets if targets else None,
                   discovery_misses=missed, setup_failures=failed, disconnected_links=cut,
                   partial_frames=partial, lost_confirmations=lost, recovered_grants=recovered,
                   mean_latency_s=sum(delivered.values()) / len(delivered) if delivered else None,
                   contacts=len(contacts), successful_contacts=successful,
                   control_bytes=control, payload_bytes=data, relay_bytes=relay,
                   radio_bytes=control + data, peak_bytes=peak, storage_rejections=rejected)
    if public:
        metrics["report_coverage"] = metrics["delivery_ratio"]
        metrics["mean_fan_out"] = len(delivered) / len(messages) if messages else None
        metrics["useful_pairs_per_mb"] = len(delivered) * 1_000_000 / (control + data) if control + data else None
    return metrics, sorted(events, key=lambda e: e["time"])
