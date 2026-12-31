"""Run the fixed GeoRoute v1 public-report comparison."""

import argparse
from concurrent.futures import ProcessPoolExecutor
import csv
from dataclasses import replace
from hashlib import sha256
import json
from pathlib import Path
import subprocess

from .georoute import (CELL_BYTES, CELL_WIDTH, INPUTS, SEGMENT_METERS, WEIGHTS,
                       GeoRoute, subscriptions, synthetic_attributes)
from .mobility import SCENARIOS
from .reachability import earliest_arrivals, coverage
from .routing import REPORT_POLICIES, generate, replay
from .run import write_json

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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=Path("simulator/results/georoute"))
    parser.add_argument("--workers", type=int, default=4)
    args = parser.parse_args()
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
