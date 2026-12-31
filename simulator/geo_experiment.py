"""Run the fixed GeoRoute v1 public-report comparison."""

import argparse
import csv
import json
import subprocess
from collections import defaultdict
from concurrent.futures import ProcessPoolExecutor
from dataclasses import replace
from hashlib import sha256
from pathlib import Path

from .georoute import (
    CELL_BYTES,
    CELL_WIDTH,
    INPUTS,
    SEGMENT_METERS,
    WEIGHTS,
    GeoRoute,
    subscriptions,
    synthetic_attributes,
)
from .mobility import SCENARIOS
from .reachability import coverage, earliest_arrivals
from .routing import REPORT_POLICIES, generate, replay
from .run import write_json, write_summary

SHARE = 0.5
PROFILES = {"baseline": {}, "constrained": {"goodput_bytes_s": 64, "buffer_bytes": 8192}}


def compare(job):
    config, profile, seed = job
    areas = {}

    def on_centers(centers):
        areas.update(subscriptions(centers, seed, SHARE))

    items, contacts = generate(config, seed, on_centers=on_centers)
    arrivals = earliest_arrivals(config, items, contacts)
    ranker = GeoRoute(areas, synthetic_attributes(items, seed), config["interest_radius_segments"],
                      config["scenario"] == "synthetic-isolated")
    variants = {policy: None for policy in REPORT_POLICIES}
    variants.update({"no_sharing": replace(ranker, areas={}), "georoute": ranker})
    for key in INPUTS:
        variants[f"without_{key}"] = replace(ranker, omit=key)
    rows = []
    for name, variant in variants.items():
        metrics, events = replay(config, items, contacts, "spray" if variant else name, ranker=variant)
        metrics.update(coverage(arrivals, metrics, events))
        rows.append(dict(profile=profile, scenario=config["scenario"], seed=seed, policy=name,
                         shared_areas=len(variant.areas) if variant else 0, **metrics))
    return rows


def summarize(folder):
    import numpy as np

    from .analysis import BOOTSTRAP_SEED, BOOTSTRAPS

    manifest = json.loads((folder / "manifest.json").read_text())
    settings = manifest["settings"]
    path = folder / "runs.csv"
    if sha256(path.read_bytes()).hexdigest() != manifest["runs_sha256"]:
        raise ValueError("Runs do not match manifest")
    groups = defaultdict(dict)
    targets = {}
    with path.open(newline="") as file:
        for row in csv.DictReader(file):
            case = int(row["seed"]), row["scenario"]
            group = groups[row["profile"], row["policy"]]
            if case in group or targets.setdefault(case, row["targets"]) != row["targets"]:
                raise ValueError(f"Unpaired case: {case}")
            group[case] = row

    seeds, layouts = settings["seeds"], settings["scenarios"]
    cases = {(seed, layout) for seed in seeds for layout in layouts}
    policies = [*REPORT_POLICIES, "no_sharing", "georoute", *("without_" + key for key in INPUTS)]
    expected = {(profile, policy) for profile in settings["profiles"] for policy in policies}
    if set(groups) != expected or any(set(group) != cases for group in groups.values()):
        raise ValueError("Incomplete GeoRoute comparison")
    rng = np.random.default_rng(BOOTSTRAP_SEED)
    draws = rng.multinomial(len(seeds), np.full(len(seeds), 1 / len(seeds)), size=BOOTSTRAPS)

    def totals(rows, field):
        return np.array([sum(int(rows[seed, layout][field]) for layout in layouts) for seed in seeds])

    for profile in settings["profiles"]:
        full = groups[profile, "georoute"]
        eligible = totals(full, "targets")
        reference = totals(full, "delivered")
        for policy in policies:
            group = groups[profile, policy]
            delivered = totals(group, "delivered")
            mb = totals(group, "radio_bytes").sum() / 1e6
            delta = reference - delivered
            ci = np.percentile(100 * (draws @ delta) / (draws @ eligible), [2.5, 97.5])
            yield dict(profile=profile, policy=policy, coverage_pct=100 * delivered.sum() / eligible.sum(),
                       georoute_minus_policy_pp=100 * delta.sum() / eligible.sum(),
                       ci_low_pp=ci[0], ci_high_pp=ci[1], mb_per_run=mb / len(group),
                       pairs_per_mb=delivered.sum() / mb)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=Path("simulator/results/georoute"))
    parser.add_argument("--workers", type=int, default=4)
    parser.add_argument("--summary", action="store_true", help="Summarize existing runs without rerunning the simulation")
    args = parser.parse_args()
    if args.summary:
        write_summary(args.out, summarize(args.out))
        return
    base = json.loads(Path(__file__).with_name("linear.json").read_text())
    seeds = range(4100, 4130)
    jobs = [(base | settings | {"scenario": scenario, "workload": "reports"}, profile, seed)
            for seed in seeds for scenario in SCENARIOS for profile, settings in PROFILES.items()]
    args.out.mkdir(parents=True, exist_ok=True)
    path = args.out / "runs.csv"
    with ProcessPoolExecutor(args.workers) as pool, path.open("w", newline="", encoding="utf-8") as file:
        writer = None
        for batch in pool.map(compare, jobs):
            if writer is None:
                writer = csv.DictWriter(file, fieldnames=batch[0].keys())
                writer.writeheader()
            writer.writerows(batch)
    settings = dict(base=base, profiles=PROFILES, scenarios=SCENARIOS, seeds=list(seeds),
                    workload="reports", weights=WEIGHTS, share_probability=SHARE,
                    cell_segments=CELL_WIDTH, cell_bytes=CELL_BYTES, segment_m=SEGMENT_METERS)
    write_json(args.out / "manifest.json", dict(
        provenance="synthetic-georoute-v1", settings=settings,
        config_sha256=sha256(json.dumps(settings, sort_keys=True).encode()).hexdigest(),
        runs_sha256=sha256(path.read_bytes()).hexdigest(),
        commit=subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip(),
        modified=bool(subprocess.check_output(["git", "status", "--porcelain", "--", "simulator"]))))


if __name__ == "__main__":
    main()
