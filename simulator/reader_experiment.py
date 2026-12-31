"""Evaluate public reader forwarding independently of offer ranking."""

import argparse
from concurrent.futures import ProcessPoolExecutor
import csv
from dataclasses import replace
from hashlib import sha256
import json
from pathlib import Path
import subprocess

from .corridors import CorridorRanker, RADIUS_M, Trail, disclose, trace
from .geo_experiment import PROFILES
from .georoute import GeoRoute, subscriptions, synthetic_attributes
from .mobility import SCENARIOS
from .reachability import coverage, earliest_arrivals
from .routing import generate, inject_failures, replay
from .run import write_json
from .trails import ORIGIN, SOURCE

OUTPUT = Path("simulator/results/readers")
LAYOUTS = (*SCENARIOS, "rila-corridors")
LINKS = PROFILES | {"interrupted": PROFILES["constrained"] | {"failures": True}}
SEEDS = range(6100, 6130)


class Padding:
    """Charge the same bytes as disclosure while ignoring the shared cells."""

    def __init__(self, shared, off):
        self.exchange_bytes = shared.exchange_bytes
        self.diversity_cell = off.diversity_cell
        self.priority = off.priority


def variants(shared, capacity):
    off = replace(shared, areas={})
    split = dict(reader_relays=True)
    protected = dict(reader_relays=True, relay_limit=capacity // 2)
    return {
        "direct": {}, "epidemic": {}, "spray": {},
        "v1": dict(ranker=shared),
        "split": split,
        "protected": protected,
        "ranked": dict(**protected, ranker=off),
        "padded": dict(**protected, ranker=Padding(shared, off)),
        "shared": dict(**protected, ranker=shared),
    }


def walk_inputs(job):
    config, routes, seed = job
    layout = config["scenario"]
    if layout == "rila-corridors":
        trails = [Trail(route) for route in routes]
        items, links, choices = trace(config, trails, seed)
        areas = disclose(trails, choices, seed, 50)
        shared = CorridorRanker(areas, synthetic_attributes(items, seed), RADIUS_M, False)
    else:
        centers = {}
        items, links = generate(config, seed, on_centers=centers.update)
        shared = GeoRoute(subscriptions(centers, seed, .5), synthetic_attributes(items, seed),
                          config["interest_radius_segments"], layout == "synthetic-isolated")

    return items, links, shared


def compare(job):
    config, _, seed = job
    layout = config["scenario"]
    items, links, shared = walk_inputs(job)
    rows = []
    for profile, overrides in LINKS.items():
        settings = config | overrides
        contacts = list(inject_failures(links, settings, seed)) if settings.get("failures") else links
        arrivals = earliest_arrivals(settings, items, contacts)
        for name, options in variants(shared, settings["buffer_bytes"]).items():
            policy = name if name in ("direct", "epidemic") else "spray"
            metrics, events = replay(settings, items, contacts, policy, **options)
            metrics.update(coverage(arrivals, metrics, events))
            rows.append(dict(scenario=layout, seed=seed, profile=profile, policy=name, **metrics))
    return rows


def run_matrix(compare_job, output, seeds, workers, *, layouts=LAYOUTS, profiles=LINKS, overrides=None):
    raw = (OUTPUT.parent / "trails.json").read_bytes()
    data = json.loads(raw)
    if data["source_sha256"] != SOURCE or tuple(data["origin"]) != ORIGIN or len(data["routes"]) != 10:
        raise ValueError("Rebuild trails.json with simulator.trails")
    base = json.loads(Path(__file__).with_name("linear.json").read_text()) | {"workload": "reports"}
    overrides = overrides or {}
    manifest = dict(layout_overrides=overrides, base=base, profiles=profiles, scenarios=layouts, seeds=list(seeds),
                    attribution=data["attribution"], trails_sha256=sha256(raw).hexdigest(),
                    commit=subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip(),
                    modified=bool(subprocess.check_output(["git", "status", "--porcelain", "--", "simulator"])))
    jobs = [(base | overrides.get(layout, {}) | {"scenario": layout, "seed": seed}, data["routes"] if layout == "rila-corridors" else None, seed)
            for seed in seeds for layout in layouts]
    output.mkdir(parents=True, exist_ok=True)
    path = output / "runs.csv"
    with ProcessPoolExecutor(workers) as pool, path.open("w", newline="", encoding="utf-8") as file:
        writer = None
        for rows in pool.map(compare_job, jobs):
            if writer is None:
                writer = csv.DictWriter(file, fieldnames=rows[0])
                writer.writeheader()
            writer.writerows(rows)
    write_json(output / "manifest.json", manifest | {"runs_sha256": sha256(path.read_bytes()).hexdigest()})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--workers", type=int, default=4)
    args = parser.parse_args()
    run_matrix(compare, OUTPUT, SEEDS, args.workers)


if __name__ == "__main__":
    main()
