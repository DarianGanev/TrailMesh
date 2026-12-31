"""Paired synthetic sensitivity experiments for the M4 routing baselines."""

import argparse
from concurrent.futures import ProcessPoolExecutor
import csv
from hashlib import sha256
import json
from pathlib import Path
import platform
import subprocess

from .mobility import SCENARIOS
from .routing import POLICIES, REPORT_POLICIES, generate, replay
from .run import write_json


def profiles(base):
    for kib in (4, 8, 16, 32, 64):
        for loss in (False, True):
            name = f"buffer-{kib}" + ("-loss" if loss else "")
            yield name, base | {"buffer_bytes": kib * 1024, "failures": loss}
    for chance in (0.4, 0.6, 1.0):
        yield f"discovery-{int(chance * 100)}", base | {"discovery_probability": chance}
    for speed in (64, 128, 1024):
        yield f"speed-{speed}", base | {"goodput_bytes_s": speed}
    for scale in (2, 4):
        yield f"setup-{scale}", base | {"setup_s": [t * scale for t in base["setup_s"]]}


def experiment(job):
    base, scenario, workload, seed = job
    policies = REPORT_POLICIES if workload == "reports" else POLICIES
    reference = None
    rows = []
    for name, config in profiles(base | {"scenario": scenario, "workload": workload}):
        messages, contacts = generate(config, seed)
        schedule = (messages, [(c.start, c.a, c.b, c.duration) for c in contacts])
        if reference is None:
            reference = schedule
        elif reference != schedule:
            raise ValueError(f"Unpaired trace for {scenario}, {seed}, {name}")
        for policy in policies:
            metrics, _ = replay(config, messages, contacts, policy)
            rows.append(dict(workload=workload, scenario=scenario, seed=seed, profile=name,
                             policy=policy, **metrics))
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=Path("simulator/results/sensitivity"))
    parser.add_argument("--runs", type=int, default=30)
    parser.add_argument("--workers", type=int, default=4)
    args = parser.parse_args()
    if min(args.runs, args.workers) < 1:
        parser.error("Use positive run and worker counts")
    base = json.loads(Path(__file__).with_name("linear.json").read_text())
    seeds = range(base["seed"], base["seed"] + args.runs)
    workloads = ("private", "reports")
    jobs = [(base, scenario, workload, seed) for seed in seeds
            for scenario in SCENARIOS for workload in workloads]
    args.out.mkdir(parents=True, exist_ok=True)
    configs = dict(profiles(base))
    manifest = dict(provenance="synthetic-v1", policy_version=2, seeds=list(seeds),
                    scenarios=SCENARIOS, workloads=workloads, profiles=configs,
                    config_sha256=sha256(json.dumps(configs, sort_keys=True).encode()).hexdigest(),
                    python=platform.python_version(),
                    commit=subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip(),
                    modified=bool(subprocess.check_output(["git", "status", "--porcelain", "--", "simulator"])))
    path = args.out / "runs.csv"
    with ProcessPoolExecutor(args.workers) as pool, path.open("w", newline="", encoding="utf-8") as file:
        writer = None
        for i, batch in enumerate(pool.map(experiment, jobs), 1):
            if writer is None:
                fields = [*batch[0], "report_coverage", "mean_fan_out", "useful_pairs_per_mb"]
                writer = csv.DictWriter(file, fieldnames=fields)
                writer.writeheader()
            writer.writerows(batch)
            if i % 8 == 0:
                print(f"{i // 8}/{args.runs} seeds complete", flush=True)
    manifest["runs_sha256"] = sha256(path.read_bytes()).hexdigest()
    write_json(args.out / "manifest.json", manifest)


if __name__ == "__main__":
    main()
