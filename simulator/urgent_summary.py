"""Pool warning outcomes and bootstrap matched walks, including deadline misses."""

from collections import defaultdict
import csv
from hashlib import sha256
import json

import numpy as np

from .analysis import BOOTSTRAPS, BOOTSTRAP_SEED
from .urgent_experiment import OUTPUT


def summarize(folder):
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


if __name__ == "__main__":
    rows = list(summarize(OUTPUT))
    with (OUTPUT / "summary.csv").open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=rows[0])
        writer.writeheader()
        writer.writerows(rows)
