"""Run from the repository root with python -m simulator.run."""

import argparse
import csv
import json
import subprocess
from concurrent.futures import ProcessPoolExecutor
from dataclasses import asdict
from hashlib import sha256
from pathlib import Path

from .mobility import SCENARIOS
from .reachability import coverage, earliest_arrivals
from .routing import POLICIES, REPORT_POLICIES, generate, replay


def write_json(path, value):
    path.write_text(json.dumps(value, sort_keys=True, indent=2) + "\n", encoding="utf-8", newline="\n")


def write_runs(path, compare, jobs, workers):
    with ProcessPoolExecutor(workers) as pool, path.open("w", newline="", encoding="utf-8") as file:
        writer = None
        for rows in pool.map(compare, jobs):
            if writer is None:
                writer = csv.DictWriter(file, fieldnames=rows[0].keys())
                writer.writeheader()
            writer.writerows(rows)


def checked_runs(folder):
    manifest = json.loads((folder / "manifest.json").read_text())
    path = folder / "runs.csv"
    if sha256(path.read_bytes()).hexdigest() != manifest["runs_sha256"]:
        raise ValueError("Runs do not match manifest")
    return manifest, path


def write_summary(folder, rows):
    rows = list(rows)
    with (folder / "summary.csv").open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=rows[0])
        writer.writeheader()
        writer.writerows(rows)


def main():
    parser = argparse.ArgumentParser(description="Compare routing on synthetic trail encounters")
    parser.add_argument("--config", type=Path, default=Path(__file__).with_name("linear.json"))
    parser.add_argument("--scenario", choices=(*SCENARIOS, "all"))
    parser.add_argument("--workload", choices=("private", "reports"))
    parser.add_argument("--failures", action="store_true", help="Inject setup failures and mid-link drops")
    parser.add_argument("--runs", type=int, default=1)
    parser.add_argument("--out", type=Path, default=Path("simulator/results"))
    args = parser.parse_args()
    if args.runs < 1:
        parser.error("--runs must be positive")

    config = json.loads(args.config.read_bytes())
    if args.workload:
        config["workload"] = args.workload
    if args.failures:
        config["failures"] = True
    reports = config.get("workload") == "reports"
    policies = REPORT_POLICIES if reports else POLICIES
    scenarios = SCENARIOS if args.scenario == "all" else [args.scenario or config["scenario"]]
    commit = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    dirty = bool(subprocess.check_output(["git", "status", "--porcelain", "--", "simulator"]))
    args.out.mkdir(parents=True, exist_ok=True)
    rows = []
    for scenario in scenarios:
        out = args.out / scenario if args.scenario else args.out
        settings = config | {"scenario": scenario}
        rows.extend(simulate(settings, args.runs, out, commit, dirty, policies))

    with (args.out / "metrics.csv").open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=rows[0].keys())
        writer.writeheader()
        writer.writerows(rows)

    label = "public report pairs" if reports else "private messages"
    print(f"Synthetic {label}, {args.runs} seed(s). Results in {args.out}")
    for scenario in scenarios:
        print(scenario)
        for policy in policies:
            runs = [r for r in rows if r["scenario"] == scenario and r["policy"] == policy]
            delivered = sum(r["delivered"] for r in runs)
            total = sum(r["targets"] for r in runs)
            radio = sum(r["radio_bytes"] for r in runs)
            print(f"{policy:10} {delivered}/{total} delivered, {radio:,} radio bytes")


def simulate(config, runs, out, commit, dirty, policies):
    scenario = config["scenario"]
    raw = json.dumps(config, sort_keys=True).encode()
    for seed in range(config["seed"], config["seed"] + runs):
        messages, contacts = generate(config, seed)
        folder = out / str(seed)
        folder.mkdir(parents=True, exist_ok=True)
        trace = dict(messages=list(map(asdict, messages)), contacts=list(map(asdict, contacts)))
        write_json(folder / "trace.json", trace)
        write_json(folder / "manifest.json", dict(
            config=config, config_sha256=sha256(raw).hexdigest(), seed=seed, commit=commit,
            modified=dirty, provenance=f"{scenario}-v1", policy_versions=dict.fromkeys(policies, 2),
            trace_sha256=sha256((folder / "trace.json").read_bytes()).hexdigest()))
        arrivals = earliest_arrivals(config, messages, contacts)
        write_json(folder / "reachable.json", [
            dict(message=item, receiver=node, earliest_s=at)
            for (item, node), at in sorted(arrivals.items())
        ])
        disconnected = 0
        if scenario == "synthetic-isolated" and config.get("workload") != "reports":
            disconnected = sum(m.source % 2 != m.destination % 2 for m in messages)
        for policy in policies:
            metrics, transfers = replay(config, messages, contacts, policy)
            metrics.update(coverage(arrivals, metrics, transfers))
            if config.get("workload") != "reports":
                metrics["cross_group_messages"] = disconnected
            write_json(folder / f"{policy}.json", dict(metrics=metrics, transfers=transfers))
            yield dict(scenario=scenario, workload=config.get("workload", "private"),
                       failures=config.get("failures", False), seed=seed, policy=policy, **metrics)


if __name__ == "__main__":
    main()
