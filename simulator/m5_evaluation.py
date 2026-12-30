"""Final paired public report evaluation. Run after simulator.trails."""

import argparse
from dataclasses import replace
from pathlib import Path
from random import Random

from .georoute import INPUTS
from .reachability import coverage, earliest_arrivals
from .reader_experiment import run_matrix, walk_inputs
from .routing import inject_failures, replay
from .urgent_experiment import Warnings, outcomes, variants

OUTPUT = Path("simulator/results/m5")
SEEDS = range(8300, 8330)
LAYOUTS = ("synthetic-branching", "rila-corridors")
SAMPLES = {
    "reference": {},
    "rare": {"warning_pct": 10},
    "frequent": {"warning_pct": 60},
    "small": {"payload_bytes": 512},
    "large": {"payload_bytes": 2048},
    "quick": {"setup_s": [1, 2, 5, 10]},
    "slow": {"setup_s": [5, 10, 20, 40]},
    "interrupted": {"failures": True},
}
PROFILES = {name: dict(goodput_bytes_s=64, buffer_bytes=8192, warning_pct=33) | changes
            for name, changes in SAMPLES.items()}
POLICIES = ("direct", "epidemic", "spray", "protected", "fast", "fast_off", "fast_v1")


def label_warnings(shared, seed, percent):
    order = sorted(shared.attributes)
    Random(f"warnings-{seed}").shuffle(order)
    urgent = frozenset(order[:round(len(order) * percent / 100)])
    attrs = {i: replace(a, severity=1 if i in urgent else min(.5, a.severity))
             for i, a in shared.attributes.items()}
    return replace(shared, attributes=attrs), urgent


def compare(job, *, profiles=PROFILES):
    config, routes, seed = job
    rows = []
    for profile, overrides in profiles.items():
        settings = config | overrides
        items, links, shared = walk_inputs((settings, routes, seed))
        shared, urgent = label_warnings(shared, seed, settings["warning_pct"])
        if settings.get("failures"):
            links = list(inject_failures(links, settings, seed))
        arrivals = earliest_arrivals(settings, items, links)
        strategies = variants(shared, Warnings(urgent), settings["payload_bytes"])
        options = {name: strategies[name] for name in POLICIES if name in strategies}
        if profile == "reference":
            for key in INPUTS:
                options["without_" + key] = strategies["fast_v1"] | {"ranker": replace(shared, omit=key)}
        for name in ("direct", "epidemic", "spray", *options):
            if name in options:
                policy = "spray"
                args = dict(reader_relays=True, relay_limit=settings["buffer_bytes"] // 2, **options[name])
            else:
                policy, args = name, {}
            metrics, events = replay(settings, items, links, policy, **args)
            metrics.update(coverage(arrivals, metrics, events))
            metrics.update(outcomes(items, events, urgent, settings["duration_s"]))
            rows.append(dict(scenario=config["scenario"], profile=profile, seed=seed, policy=name,
                             nodes=settings["nodes"], warnings=len(urgent), **metrics))
    return rows


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--workers", type=int, default=4)
    args = parser.parse_args()
    run_matrix(compare, OUTPUT, SEEDS, args.workers, layouts=LAYOUTS, profiles=PROFILES,
               overrides={"rila-corridors": {"nodes": 80, "messages": 120}})
