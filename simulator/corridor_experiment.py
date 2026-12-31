"""Replay the same walks with varying disclosure and replication budgets."""

import argparse
import csv
import json
import subprocess
from collections import defaultdict
from concurrent.futures import ProcessPoolExecutor
from hashlib import sha256
from pathlib import Path

from .corridors import CONTACT_M, MAX_CELLS, RADIUS_M, CorridorRanker, Trail, disclose, trace
from .geo_experiment import PROFILES
from .georoute import CELL_BYTES, WEIGHTS, synthetic_attributes
from .reachability import coverage, earliest_arrivals
from .routing import replay
from .run import write_json, write_summary
from .trails import ORIGIN, SOURCE

BUDGETS = (2, 4, 8, 16)
RATES = (20, 50, 80, 100)
ERRORS = ("accurate", "half_wrong", "wrong", "stale")
OUTPUT = Path("simulator/results/corridors")


def compare(job):
    config, routes, seed = job
    trails = [Trail(points) for points in routes]
    reports, contacts, choices = trace(config, trails, seed)
    attributes = synthetic_attributes(reports, seed)
    variants = [("spray", 0, "none", None, 0),
                ("georoute", 0, "none", CorridorRanker({}, attributes, RADIUS_M, False), 0)]
    truth = disclose(trails, choices, seed, 100)
    for percent in RATES:
        for error in ERRORS:
            areas = disclose(trails, choices, seed, percent, error)
            changed = sum(cells != truth[node] for node, cells in areas.items())
            ranker = CorridorRanker(areas, attributes, RADIUS_M, False)
            variants.append(("georoute", percent, error, ranker, changed))

    rows = []
    for profile, overrides in PROFILES.items():
        link = config | overrides
        arrivals = earliest_arrivals(link, reports, contacts)
        for tokens in BUDGETS:
            settings = link | {"tokens": tokens}
            for policy, percent, error, ranker, changed in variants:
                metrics, events = replay(settings, reports, contacts, "spray", ranker=ranker)
                metrics.update(coverage(arrivals, metrics, events))
                rows.append(dict(seed=seed, profile=profile, tokens=tokens, policy=policy,
                                 sharing_pct=percent, error=error, changed_hikers=changed,
                                 shared_hikers=len(ranker.areas) if ranker else 0, **metrics))
    return rows


def summarize(folder):
    import numpy as np

    from .analysis import BOOTSTRAP_SEED, BOOTSTRAPS

    manifest = json.loads((folder / "manifest.json").read_text())
    path = folder / "runs.csv"
    if sha256(path.read_bytes()).hexdigest() != manifest["runs_sha256"]:
        raise ValueError("Runs do not match manifest")
    settings = manifest["settings"]
    seeds = settings["seeds"]
    variants = [("spray", 0, "none"), ("georoute", 0, "none")]
    variants.extend(("georoute", rate, error) for rate in settings["rates"] for error in settings["errors"])
    expected = {(profile, budget, *variant) for profile in settings["profiles"]
                for budget in settings["tokens"] for variant in variants}
    groups = defaultdict(dict)
    targets = {}
    with path.open(newline="") as file:
        for row in csv.DictReader(file):
            seed = int(row["seed"])
            key = row["profile"], int(row["tokens"]), row["policy"], int(row["sharing_pct"]), row["error"]
            if seed in groups[key] or targets.setdefault(seed, int(row["targets"])) != int(row["targets"]):
                raise ValueError(f"Unpaired walk for {seed}")
            groups[key][seed] = row
    if groups.keys() != expected or any(set(group) != set(seeds) for group in groups.values()):
        raise ValueError("Incomplete corridor matrix")

    rng = np.random.default_rng(BOOTSTRAP_SEED)
    draws = rng.multinomial(len(seeds), np.full(len(seeds), 1 / len(seeds)), size=BOOTSTRAPS)
    counts = np.array([targets[s] for s in seeds])
    denominators = draws @ counts

    def values(key, field="delivered"):
        return np.array([int(groups[key][s][field]) for s in seeds])

    for key in sorted(groups):
        profile, budget, policy, rate, error = key
        delivered = values(key)
        result = dict(profile=profile, tokens=budget, policy=policy, sharing_pct=rate, error=error,
                      coverage_pct=100 * delivered.sum() / counts.sum(),
                      reachable_pct=100 * delivered.sum() / values(key, "reachable").sum(),
                      mb_per_run=values(key, "radio_bytes").mean() / 1e6,
                      changed_hikers_per_run=values(key, "changed_hikers").mean())
        references = dict(spray=(profile, budget, "spray", 0, "none"),
                          off=(profile, budget, "georoute", 0, "none"),
                          accurate=(profile, budget, policy, rate, "accurate" if rate else "none"),
                          two_tokens=(profile, 2, policy, rate, error))
        for name, reference in references.items():
            delta = delivered - values(reference)
            samples = 100 * (draws @ delta) / denominators
            result[f"vs_{name}_pp"] = 100 * delta.sum() / counts.sum()
            result[f"{name}_low"], result[f"{name}_high"] = np.percentile(samples, [2.5, 97.5])
        yield result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--workers", type=int, default=4)
    parser.add_argument("--trails", type=Path, default=OUTPUT.parent / "trails.json")
    parser.add_argument("--out", type=Path, default=OUTPUT)
    parser.add_argument("--summary", action="store_true", help="Summarize existing runs without rerunning the simulation")
    args = parser.parse_args()
    if args.summary:
        write_summary(args.out, summarize(args.out))
        return
    raw = args.trails.read_bytes()
    data = json.loads(raw)
    if data["source_sha256"] != SOURCE or tuple(data["origin"]) != ORIGIN or len(data["routes"]) != 10:
        raise ValueError("Rebuild trails.json with simulator.trails")
    base = json.loads(Path(__file__).with_name("linear.json").read_text())
    for key in ("seed", "tokens", "trail_segments", "interest_radius_segments",
                "setup_failure_probability", "disconnect_probability"):
        del base[key]
    base.update(scenario="rila-corridors", workload="reports")
    seeds = list(range(5200, 5230))
    settings = dict(base=base, profiles=PROFILES, seeds=seeds, tokens=BUDGETS,
                    rates=RATES, errors=ERRORS, weights=WEIGHTS, cell_bytes=CELL_BYTES,
                    max_cells=MAX_CELLS, contact_m=CONTACT_M, radius_m=RADIUS_M,
                    trails_sha256=sha256(raw).hexdigest(), source_sha256=SOURCE)
    manifest = dict(provenance="OSM trails, simulated walks and reports", attribution=data["attribution"],
                    settings=settings, commit=subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip(),
                    modified=bool(subprocess.check_output(["git", "status", "--porcelain", "--", "simulator"])))
    args.out.mkdir(parents=True, exist_ok=True)
    path = args.out / "runs.csv"
    jobs = [(base, data["routes"], seed) for seed in seeds]
    with ProcessPoolExecutor(args.workers) as pool, path.open("w", newline="", encoding="utf-8") as file:
        writer = None
        for rows in pool.map(compare, jobs):
            if writer is None:
                writer = csv.DictWriter(file, fieldnames=rows[0])
                writer.writeheader()
            writer.writerows(rows)
    write_json(args.out / "manifest.json", manifest | {"runs_sha256": sha256(path.read_bytes()).hexdigest()})


if __name__ == "__main__":
    main()
