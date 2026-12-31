"""Compare warning deadlines and ordinary deliveries on paired walks."""

import argparse
import csv
import json
from collections import defaultdict
from dataclasses import dataclass, replace
from hashlib import sha256
from pathlib import Path

from .reachability import coverage, earliest_arrivals
from .reader_experiment import LINKS, run_matrix, walk_inputs
from .routing import inject_failures, replay
from .run import write_summary

OUTPUT = Path("simulator/results/urgent")
SEEDS = range(7200, 7230)
WINDOW = 900


@dataclass(frozen=True)
class Warnings:
    urgent: frozenset[int]
    reserve: int = 0
    max_lead: int = WINDOW

    def admit(self, item, size, capacity):
        return item in self.urgent or size <= capacity - self.reserve

    def prioritize(self, offers, now):
        # Promote one warning per service class. Keep all other offers in order.
        first = {}
        for i, (relay, _, created, item, *_) in enumerate(offers):
            if relay not in first:
                first[relay] = i
            start = first[relay]
            if start is None or item not in self.urgent or now - created >= WINDOW:
                continue
            if created - offers[start][2] <= self.max_lead:
                offers.insert(start, offers.pop(i))
            first[relay] = None


class AreaPriority:
    def __init__(self, shared, mode):
        self.shared = shared
        self.mode = mode
        self.diversity_cell = shared.diversity_cell

    def exchange_bytes(self, a, b):
        return self.shared.exchange_bytes(a, b) if self.mode != "local" else 0

    def priority(self, sender, peer, item_id, site, size, age, lifetime, cell_count):
        # Limit the geographic advantage to two minutes of queue age.
        novelty = 1 / cell_count
        gain = 0
        if self.mode == "cells" and peer in self.shared.areas:
            remote = self.shared.relevance(site, peer)
            local = self.shared.relevance(site, sender) if sender in self.shared.areas else remote
            gain = remote - .5 + max(0, remote - local)
        return age + 60 * (novelty + gain)


def variants(shared, warnings, size):
    fast = Warnings(warnings.urgent, size, 3 * WINDOW)
    return {
        "protected": {},
        "v1_score": dict(ranker=shared),
        "urgent": dict(urgency=warnings),
        "reserve": dict(urgency=Warnings(warnings.urgent, size)),
        "fast": dict(urgency=fast),
        "fast_off": dict(urgency=fast, ranker=replace(shared, areas={})),
        "fast_v1": dict(urgency=fast, ranker=shared),
        **{mode: dict(urgency=fast, ranker=AreaPriority(shared, mode))
           for mode in ("local", "padded", "cells")},
    }


def outcomes(items, events, urgent, end):
    created = {m.id: m.created for m in items}
    targets = sum(len(m.recipients) for m in items if m.id in urgent)
    window = {m.id for m in items if m.id in urgent and m.created + WINDOW <= min(m.expires, end)}
    eligible = sum(len(m.recipients) for m in items if m.id in window)
    waits = []
    on_time = saved_seconds = 0
    for event in events:
        item = event["message"]
        if event["delivered"] and item in urgent:
            delay = event["time"] - created[item]
            waits.append(delay)
            if item in window and delay <= WINDOW:
                on_time += 1
                saved_seconds += WINDOW - delay
    return dict(urgent_targets=targets, urgent_delivered=len(waits), urgent_seconds=sum(waits),
                window_targets=eligible, on_time=on_time, capped_seconds=WINDOW * eligible - saved_seconds)


def compare(job):
    config, _, seed = job
    items, links, shared = walk_inputs(job)
    urgent = frozenset(i for i, attr in shared.attributes.items() if attr.severity == 1)
    rows = []
    for profile, overrides in LINKS.items():
        settings = config | overrides
        contacts = list(inject_failures(links, settings, seed)) if settings.get("failures") else links
        arrivals = earliest_arrivals(settings, items, contacts)
        for name, options in variants(shared, Warnings(urgent), settings["payload_bytes"]).items():
            metrics, events = replay(settings, items, contacts, "spray", reader_relays=True,
                                     relay_limit=settings["buffer_bytes"] // 2, **options)
            metrics.update(coverage(arrivals, metrics, events))
            metrics.update(outcomes(items, events, urgent, settings["duration_s"]))
            rows.append(dict(scenario=config["scenario"], profile=profile, policy=name, seed=seed, **metrics))
    return rows



def summarize(folder):
    import numpy as np

    from .analysis import BOOTSTRAP_SEED, BOOTSTRAPS

    manifest = json.loads((folder / "manifest.json").read_text())
    path = folder / "runs.csv"
    if sha256(path.read_bytes()).hexdigest() != manifest["runs_sha256"]:
        raise ValueError("Runs do not match manifest")
    groups = defaultdict(dict)
    targets = {}
    seeds = manifest["seeds"]
    policies = ("protected", "v1_score", "urgent", "reserve", "fast", "fast_off", "fast_v1",
                "local", "padded", "cells")
    with path.open(newline="") as file:
        for row in csv.DictReader(file):
            case = row["scenario"], row["profile"]
            seed = int(row["seed"])
            key = *case, row["policy"]
            counts = tuple(row[k] for k in ("targets", "urgent_targets", "window_targets", "reachable", "contacts"))
            if seed in groups[key] or targets.setdefault((case, seed), counts) != counts:
                raise ValueError(f"Unpaired walk for {case} seed {seed}")
            groups[key][seed] = row
    cases = [(layout, profile) for layout in manifest["scenarios"] for profile in manifest["profiles"]]
    if set(groups) != {(*case, p) for case in cases for p in policies} or any(
            set(rows) != set(seeds) for rows in groups.values()):
        raise ValueError("Incomplete warning comparison")

    rng = np.random.default_rng(BOOTSTRAP_SEED)
    draws = rng.multinomial(len(seeds), np.full(len(seeds), 1 / len(seeds)), size=BOOTSTRAPS)
    for layout, profile in cases:
        def values(policy, field):
            rows = groups[layout, profile, policy]
            return np.array([int(rows[s][field]) for s in seeds])

        eligible = values("protected", "targets").sum()
        warnings = values("protected", "urgent_targets").sum()
        window = values("protected", "window_targets")
        denominators = draws @ window
        timely = {p: values(p, "on_time") for p in policies}
        for policy, hits in timely.items():
            delivered = values(policy, "delivered").sum()
            urgent = values(policy, "urgent_delivered").sum()
            row = dict(scenario=layout, profile=profile, policy=policy,
                       on_time_pct=100 * hits.sum() / window.sum(),
                       capped_wait_s=values(policy, "capped_seconds").sum() / window.sum(),
                       mean_delivered_warning_s=values(policy, "urgent_seconds").sum() / urgent if urgent else None,
                       urgent_pct=100 * urgent / warnings,
                       ordinary_pct=100 * (delivered - urgent) / (eligible - warnings),
                       all_pct=100 * delivered / eligible,
                       mb_per_run=values(policy, "radio_bytes").mean() / 1e6)
            for reference in ("protected", "fast", "padded", "fast_v1"):
                delta = hits - timely[reference]
                samples = 100 * (draws @ delta) / denominators
                row[f"vs_{reference}_pp"] = 100 * delta.sum() / window.sum()
                row[f"{reference}_low"], row[f"{reference}_high"] = np.percentile(samples, [2.5, 97.5])
            yield row


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--workers", type=int, default=4)
    parser.add_argument("--summary", action="store_true", help="Summarize existing runs without rerunning the simulation")
    args = parser.parse_args()
    if args.summary:
        write_summary(OUTPUT, summarize(OUTPUT))
        return
    run_matrix(compare, OUTPUT, SEEDS, args.workers)


if __name__ == "__main__":
    main()
