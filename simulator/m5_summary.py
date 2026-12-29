"""Paired M5 results, with one row per layout, profile and policy."""

from collections import defaultdict
import csv
from hashlib import sha256
import json

import numpy as np

from .analysis import BOOTSTRAPS, BOOTSTRAP_SEED
from .m5_evaluation import INPUTS, OUTPUT, POLICIES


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


if __name__ == "__main__":
    rows = list(summarize(OUTPUT))
    with (OUTPUT / "summary.csv").open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=rows[0])
        writer.writeheader()
        writer.writerows(rows)
