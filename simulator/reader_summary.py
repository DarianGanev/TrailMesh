"""Compare reader forwarding policies within matched layouts and link profiles."""

from collections import defaultdict
import csv
from hashlib import sha256
import json

import numpy as np

from .analysis import BOOTSTRAPS, BOOTSTRAP_SEED
from .reader_experiment import OUTPUT

POLICIES = ("direct", "epidemic", "spray", "v1", "split", "protected", "ranked", "padded", "shared")


def summarize(folder):
    manifest = json.loads((folder / "manifest.json").read_text())
    path = folder / "runs.csv"
    if sha256(path.read_bytes()).hexdigest() != manifest["runs_sha256"]:
        raise ValueError("Runs do not match manifest")
    groups = defaultdict(dict)
    targets = {}
    seeds = manifest["seeds"]
    with path.open(newline="") as file:
        for row in csv.DictReader(file):
            case = row["scenario"], row["profile"]
            seed = int(row["seed"])
            key = *case, row["policy"]
            counts = int(row["targets"]), int(row["reachable"]), int(row["contacts"])
            if seed in groups[key] or targets.setdefault((case, seed), counts) != counts:
                raise ValueError(f"Unpaired walk for {case} seed {seed}")
            groups[key][seed] = row
    cases = [(layout, profile) for layout in manifest["scenarios"] for profile in manifest["profiles"]]
    if set(groups) != {(*case, p) for case in cases for p in POLICIES} or any(
            set(rows) != set(seeds) for rows in groups.values()):
        raise ValueError("Incomplete reader forwarding experiment")

    rng = np.random.default_rng(BOOTSTRAP_SEED)
    draws = rng.multinomial(len(seeds), np.full(len(seeds), 1 / len(seeds)), size=BOOTSTRAPS)
    for layout, profile in cases:
        def values(policy, field):
            rows = groups[layout, profile, policy]
            return np.array([int(rows[s][field]) for s in seeds])

        eligible = values("spray", "targets")
        reachable = values("spray", "reachable").sum()
        denominators = draws @ eligible
        deliveries = {policy: values(policy, "delivered") for policy in POLICIES}
        for policy, delivered in deliveries.items():
            traffic = values(policy, "radio_bytes")
            row = dict(scenario=layout, profile=profile, policy=policy,
                       coverage_pct=100 * delivered.sum() / eligible.sum(),
                       reachable_pct=100 * delivered.sum() / reachable if reachable else None,
                       mb_per_run=traffic.mean() / 1e6,
                       deliveries_per_mb=delivered.sum() * 1e6 / traffic.sum())
            for reference in ("spray", "v1", "split", "protected", "ranked", "padded"):
                delta = delivered - deliveries[reference]
                samples = 100 * (draws @ delta) / denominators
                row[f"vs_{reference}_pp"] = 100 * delta.sum() / eligible.sum()
                row[f"{reference}_low"], row[f"{reference}_high"] = np.percentile(samples, [2.5, 97.5])
            yield row


if __name__ == "__main__":
    rows = list(summarize(OUTPUT))
    with (OUTPUT / "summary.csv").open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=rows[0])
        writer.writeheader()
        writer.writerows(rows)
