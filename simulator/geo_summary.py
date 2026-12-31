"""Paired comparisons against full GeoRoute. Requires NumPy."""

from collections import defaultdict
import csv
from hashlib import sha256
import json
from pathlib import Path

import numpy as np

from .analysis import BOOTSTRAPS, BOOTSTRAP_SEED
from .georoute import INPUTS
from .routing import REPORT_POLICIES


def summarize(folder):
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


if __name__ == "__main__":
    folder = Path("simulator/results/georoute")
    rows = list(summarize(folder))
    with (folder / "summary.csv").open("w", newline="") as output:
        writer = csv.DictWriter(output, fieldnames=rows[0].keys())
        writer.writeheader()
        writer.writerows(rows)
