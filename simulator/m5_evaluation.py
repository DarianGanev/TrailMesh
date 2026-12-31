"""Final paired public report evaluation. Run after simulator.trails."""

import argparse
import csv
import json
from collections import defaultdict
from dataclasses import replace
from hashlib import sha256
from pathlib import Path
from random import Random

from .georoute import INPUTS
from .reachability import coverage, earliest_arrivals
from .reader_experiment import run_matrix, walk_inputs
from .routing import inject_failures, replay
from .run import write_summary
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



def load_runs(folder):
    manifest = json.loads((folder / "manifest.json").read_text())
    path = folder / "runs.csv"
    if sha256(path.read_bytes()).hexdigest() != manifest["runs_sha256"]:
        raise ValueError("Runs do not match manifest")
    groups = defaultdict(lambda: defaultdict(dict))
    targets = {}
    seeds = manifest["seeds"]
    with path.open(newline="") as file:
        for row in csv.DictReader(file):
            case = row["scenario"], row["profile"]
            seed = int(row["seed"])
            group = groups[case][row["policy"]]
            counts = tuple(row[k] for k in ("targets", "urgent_targets", "window_targets", "reachable", "contacts"))
            if seed in group or targets.setdefault((case, seed), counts) != counts:
                raise ValueError(f"Unpaired walk for {case} seed {seed}")
            group[seed] = row
    if groups.keys() != {(s, p) for s in manifest["scenarios"] for p in manifest["profiles"]}:
        raise ValueError("Missing or unexpected layout or profile")
    for (_, profile), policies in groups.items():
        expected = set(POLICIES)
        if profile == "reference":
            expected.update("without_" + key for key in INPUTS)
        if policies.keys() != expected or any(set(group) != set(seeds) for group in policies.values()):
            raise ValueError("Incomplete policy comparison")
    return seeds, groups


def summarize(folder):
    import numpy as np

    from .analysis import BOOTSTRAP_SEED, BOOTSTRAPS

    seeds, groups = load_runs(folder)
    rng = np.random.default_rng(BOOTSTRAP_SEED)
    draws = rng.multinomial(len(seeds), np.full(len(seeds), 1 / len(seeds)), size=BOOTSTRAPS)
    for (layout, profile), policies in groups.items():
        def values(policy, field):
            return np.array([int(policies[policy][s][field]) for s in seeds])

        targets = values("protected", "targets")
        window = values("protected", "window_targets")
        warnings = values("protected", "urgent_targets").sum()
        for policy in policies:
            delivered = values(policy, "delivered")
            traffic = values(policy, "radio_bytes")
            hits = values(policy, "on_time")
            urgent = values(policy, "urgent_delivered").sum()
            delays = [float(r["mean_latency_s"]) for r in policies[policy].values() if r["mean_latency_s"]]
            row = dict(scenario=layout, profile=profile, policy=policy,
                       coverage_pct=100 * delivered.sum() / targets.sum(),
                       warnings_pct=100 * urgent / warnings,
                       ordinary_pct=100 * (delivered.sum() - urgent) / (targets.sum() - warnings),
                       timely_pct=100 * hits.sum() / window.sum(),
                       mb_per_run=traffic.mean() / 1e6,
                       pairs_per_mb=1e6 * delivered.sum() / traffic.sum())
            for q in (10, 50, 90):
                row[f"coverage_p{q}"] = np.percentile(100 * delivered / targets, q)
                row[f"mean_delay_s_p{q}"] = np.percentile(delays, q) if delays else None
            for field in ("setup_failures", "discovery_misses", "partial_frames",
                          "lost_confirmations", "storage_rejections"):
                row[field] = values(policy, field).sum()
            for ref in ("protected", "epidemic", "fast_v1"):
                for field, counts, total in (("delivered", delivered, targets), ("on_time", hits, window)):
                    delta = counts - values(ref, field)
                    samples = 100 * (draws @ delta) / (draws @ total)
                    label = f"{field}_vs_{ref}"
                    row[label + "_pp"] = 100 * delta.sum() / total.sum()
                    row[label + "_low"], row[label + "_high"] = np.percentile(samples, [2.5, 97.5])
            yield row


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--workers", type=int, default=4)
    parser.add_argument("--summary", action="store_true", help="Summarize existing runs without rerunning the simulation")
    args = parser.parse_args()
    if args.summary:
        write_summary(OUTPUT, summarize(OUTPUT))
        return
    run_matrix(compare, OUTPUT, SEEDS, args.workers, layouts=LAYOUTS, profiles=PROFILES,
               overrides={"rila-corridors": {"nodes": 80, "messages": 120}})


if __name__ == "__main__":
    main()
