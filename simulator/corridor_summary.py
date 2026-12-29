"""Paired delivery differences on the same simulated walks."""

from collections import defaultdict
import csv
from hashlib import sha256
import json

import numpy as np

from .analysis import BOOTSTRAPS, BOOTSTRAP_SEED
from .corridor_experiment import OUTPUT


def summarize(folder):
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


if __name__ == "__main__":
    rows = list(summarize(OUTPUT))
    with (OUTPUT / "summary.csv").open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=rows[0])
        writer.writeheader()
        writer.writerows(rows)
