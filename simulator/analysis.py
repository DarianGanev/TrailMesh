"""Summarize paired sensitivity runs. Requires NumPy and Matplotlib."""

import argparse
from collections import defaultdict
import csv
from hashlib import sha256
import json
from pathlib import Path

import numpy as np

from .routing import POLICIES, REPORT_POLICIES

BOOTSTRAPS = 10_000
BOOTSTRAP_SEED = 1042


def bootstrap_weights(seed_count):
    """Resample whole seeds so all layouts and policies stay paired."""
    rng = np.random.default_rng(BOOTSTRAP_SEED)
    probabilities = np.full(seed_count, 1 / seed_count)
    return rng.multinomial(seed_count, probabilities, size=BOOTSTRAPS)


def load_runs(folder):
    manifest = json.loads((folder / "manifest.json").read_text())
    path = folder / "runs.csv"
    if sha256(path.read_bytes()).hexdigest() != manifest["runs_sha256"]:
        raise ValueError("Runs do not match the manifest")
    groups = defaultdict(dict)
    targets = {}
    with path.open(newline="") as file:
        for row in csv.DictReader(file):
            key = row["workload"], row["policy"], row["profile"]
            case = int(row["seed"]), row["scenario"]
            if case in groups[key]:
                raise ValueError(f"Duplicate observation: {key}, {case}")
            if targets.setdefault((key[0], case), row["targets"]) != row["targets"]:
                raise ValueError("Different denominators for paired policies")
            groups[key][case] = row

    expected = {(work, policy, profile) for work in manifest["workloads"]
                for policy in (REPORT_POLICIES if work == "reports" else POLICIES)
                for profile in manifest["profiles"]}
    seeds, layouts = manifest["seeds"], manifest["scenarios"]
    cases = {(seed, layout) for seed in seeds for layout in layouts}
    if set(groups) != expected or any(set(rows) != cases for rows in groups.values()):
        raise ValueError("Incomplete paired experiment")
    if len(seeds) < 2:
        raise ValueError("At least two seeds are required for intervals")
    return manifest, groups


def summarize(manifest, groups):
    seeds, layouts = manifest["seeds"], manifest["scenarios"]
    draws = bootstrap_weights(len(seeds))
    stats, samples = {}, {}
    for key, rows in groups.items():
        def totals(field):
            return np.array([sum(int(rows[seed, layout][field]) for layout in layouts)
                             for seed in seeds])

        delivered, targets = totals("delivered"), totals("targets")
        if np.any(targets == 0):
            raise ValueError("No eligible targets in a seed block")
        samples[key] = 100 * (draws @ delivered) / (draws @ targets)
        lo, hi = np.percentile(samples[key], [2.5, 97.5])
        p10, median, p90 = np.percentile(100 * delivered / targets, [10, 50, 90])
        latency = sum(float(r["mean_latency_s"]) * int(r["delivered"])
                      for r in rows.values() if int(r["delivered"]))
        received = int(delivered.sum())
        stats[key] = dict(workload=key[0], policy=key[1], profile=key[2],
                          delivered=received, targets=int(targets.sum()),
                          missed=int(targets.sum()) - received,
                          percent=100 * received / targets.sum(), ci_low=lo, ci_high=hi,
                          seed_p10=p10, seed_median=median, seed_p90=p90,
                          mean_latency_min=latency / received / 60 if received else None,
                          mb_per_run=totals("radio_bytes").sum() / 1e6 / len(rows))
        for field in ("storage_rejections", "discovery_misses", "setup_failures",
                      "disconnected_links", "partial_frames", "lost_confirmations", "recovered_grants"):
            stats[key][field] = int(totals(field).sum())

    comparisons = []
    for key, row in stats.items():
        work, policy, profile = key
        reference = profile.removesuffix("-loss") if profile.endswith("-loss") else "buffer-16"
        for other in ((work, policy, reference), (work, "spray", profile)):
            if key == other:
                continue
            lo, hi = np.percentile(samples[key] - samples[other], [2.5, 97.5])
            comparisons.append(dict(workload=work, policy=policy, profile=profile,
                                    reference_policy=other[1], reference_profile=other[2],
                                    delta_pp=row["percent"] - stats[other]["percent"],
                                    ci_low_pp=lo, ci_high_pp=hi))
    return stats, comparisons


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path, nargs="?", default=Path("simulator/results/sensitivity"))
    folder = parser.parse_args().folder
    manifest, groups = load_runs(folder)
    stats, comparisons = summarize(manifest, groups)
    for name, rows in (("summary", list(stats.values())), ("paired", comparisons)):
        with (folder / f"{name}.csv").open("w", newline="", encoding="utf-8") as file:
            writer = csv.DictWriter(file, fieldnames=rows[0].keys())
            writer.writeheader()
            writer.writerows(rows)

    from .charts import render
    render(folder, manifest, stats, comparisons)


if __name__ == "__main__":
    main()
