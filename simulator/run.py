"""Run from the repository root with python -m simulator.run."""

import argparse
import csv
from dataclasses import asdict
from hashlib import sha256
import json
from pathlib import Path
import subprocess

from .routing import POLICIES, generate, replay


def write_json(path, value):
    path.write_text(json.dumps(value, sort_keys=True, indent=2) + "\n", encoding="utf-8", newline="\n")


def main():
    parser = argparse.ArgumentParser(description="Compare routing on synthetic trail encounters")
    parser.add_argument("--config", type=Path, default=Path(__file__).with_name("linear.json"))
    parser.add_argument("--runs", type=int, default=1)
    parser.add_argument("--out", type=Path, default=Path("simulator/results"))
    args = parser.parse_args()
    if args.runs < 1:
        parser.error("--runs must be positive")

    raw = args.config.read_bytes()
    config = json.loads(raw)
    commit = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    dirty = bool(subprocess.check_output(["git", "status", "--porcelain", "--", "simulator"]))
    args.out.mkdir(parents=True, exist_ok=True)
    rows = []
    for seed in range(config["seed"], config["seed"] + args.runs):
        messages, contacts = generate(config, seed)
        folder = args.out / str(seed)
        folder.mkdir(exist_ok=True)
        trace = dict(messages=list(map(asdict, messages)), contacts=list(map(asdict, contacts)))
        write_json(folder / "trace.json", trace)
        write_json(folder / "manifest.json", dict(
            config=config, config_sha256=sha256(raw).hexdigest(), seed=seed, commit=commit,
            modified=dirty, provenance="synthetic-linear-v1", policy_versions=dict.fromkeys(POLICIES, 1),
            trace_sha256=sha256((folder / "trace.json").read_bytes()).hexdigest()))
        for policy in POLICIES:
            metrics, transfers = replay(config, messages, contacts, policy)
            rows.append(dict(seed=seed, policy=policy, **metrics))
            write_json(folder / f"{policy}.json", dict(metrics=metrics, transfers=transfers))

    with (args.out / "metrics.csv").open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=rows[0].keys())
        writer.writeheader()
        writer.writerows(rows)

    print(f"Synthetic unicast, {args.runs} seed(s). Results in {args.out}")
    for policy in POLICIES:
        runs = [row for row in rows if row["policy"] == policy]
        delivered = sum(r["delivered"] for r in runs)
        total = sum(r["generated"] for r in runs)
        radio = sum(r["radio_bytes"] for r in runs)
        print(f"{policy:10} {delivered}/{total} delivered, {radio:,} radio bytes")


if __name__ == "__main__":
    main()
