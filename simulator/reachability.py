"""Offline single-item upper bound. Never exposed to the routing policies."""

from collections import defaultdict
from math import ceil

from .routing import Report


def earliest_arrivals(config, messages, contacts):
    """Return the earliest possible acceptance time for each reachable target."""
    arrival = {}
    ready = defaultdict(dict)
    items = iter(sorted(messages, key=lambda m: m.created))
    upcoming = next(items, None)
    speed = config["goodput_bytes_s"]
    overhead = config["control_bytes"] + config["inventory_entry_bytes"] + config["frame_bytes"]
    ack = config.get("ack_bytes", 0)

    for link in contacts:
        start = link.start
        while upcoming and upcoming.created <= start:
            ready[upcoming.source][upcoming] = upcoming.created
            upcoming = next(items, None)
        if not link.discovered or link.setup_failed or link.setup >= link.duration:
            continue
        budget = (link.duration - link.setup) * speed
        for sender, peer in ((link.a, link.b), (link.b, link.a)):
            known = ready[sender]
            other = ready[peer]
            for item, available in list(known.items()):
                if item.expires <= start:
                    del known[item]
                    continue
                if available > start or item in other:
                    continue
                frame = overhead + item.size
                if frame > budget or (link.cutoff_bytes is not None and frame - ack > link.cutoff_bytes):
                    continue
                at = start + link.setup + ceil((frame - ack) / speed)
                if at >= item.expires or at > config["duration_s"]:
                    continue
                other[item] = at
                if isinstance(item, Report):
                    target = peer in item.recipients
                else:
                    target = peer == item.destination
                if target:
                    arrival[item.id, peer] = at
    return arrival


def coverage(arrivals, metrics, transfers):
    seen = set()
    for event in transfers:
        if not event["delivered"]:
            continue
        pair = event["message"], event["receiver"]
        if pair not in arrivals or event["time"] < arrivals[pair]:
            raise ValueError(f"Delivery precedes feasible path for {pair}")
        if pair in seen:
            raise ValueError(f"Duplicate delivery for {pair}")
        seen.add(pair)
    if len(seen) != metrics["delivered"] or len(arrivals) > metrics["targets"]:
        raise ValueError("Inconsistent target counts")
    return dict(reachable=len(arrivals), unreachable=metrics["targets"] - len(arrivals),
                reachable_missed=len(arrivals) - len(seen),
                reachable_coverage=len(seen) / len(arrivals) if arrivals else None)
