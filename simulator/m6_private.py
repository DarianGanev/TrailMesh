"""M6 single-recipient transfers. The simulator models delivery, not decryption."""

from collections import Counter
from concurrent.futures import ProcessPoolExecutor
import csv
from dataclasses import asdict
from hashlib import sha256
import json
from pathlib import Path
import subprocess

from .mobility import SCENARIOS
from .reachability import coverage, earliest_arrivals
from .routing import Contact, Message, POLICIES, Report, generate, replay
from .run import write_json

OUTPUT = Path("simulator/results/m6/private")
SEEDS = range(17200, 17230)
BASE = json.loads(Path(__file__).with_name("linear.json").read_text())
PROFILES = {
    "stable": dict(failures=False),
    "interrupted": dict(failures=True),
}


def sample(config, messages, contacts, arrivals, policy):
    metrics, transfers = replay(config, messages, contacts, policy)
    metrics.update(coverage(arrivals, metrics, transfers))
    created = {m.id: m.created for m in messages}
    targets = Counter(m.destination for m in messages)
    delivered = Counter()
    delays = []
    for event in transfers:
        if event["delivered"]:
            delivered[event["receiver"]] += 1
            delays.append(event["time"] - created[event["message"]])
    rates = [delivered[node] / total for node, total in targets.items()]
    return dict(policy=policy, **metrics, recipients=len(rates),
                recipients_missed=sum(rate == 0 for rate in rates),
                partial_bytes=sum(t.get("payload_bytes", 0) for t in transfers),
                delays_s=delays, recipient_rates=rates)


def compare(job):
    layout, seed = job
    rows = []
    for profile, overrides in PROFILES.items():
        config = BASE | overrides | dict(workload="private", scenario=layout, seed=seed)
        items, links = generate(config, seed)
        arrivals = earliest_arrivals(config, items, links)
        for policy in POLICIES:
            result = sample(config, items, links, arrivals, policy)
            rows.append(dict(scenario=layout, seed=seed, profile=profile, **result))
    return rows


def demo():
    """Only B can bridge A and C. Replay the two workloads separately."""
    links = [Contact(60, 0, 1, 60, 3, True), Contact(300, 1, 2, 60, 3, True)]
    trace = dict(nodes=["А", "Б", "В"], contacts=list(map(asdict, links)))
    for workload, item in (
        ("private", Message(0, 0, 0, 2, 1024, 5400)),
        ("reports", Report(0, 0, 0, (0, 0), (1, 2), 1024, 5400)),
    ):
        public = workload == "reports"
        settings = BASE | dict(workload=workload, nodes=3, messages=1, duration_s=600)
        runs = {}
        for policy in ("direct", "spray"):
            metrics, transfers = replay(settings, [item], links, policy,
                                        reader_relays=public and policy == "spray")
            runs[policy] = dict(metrics=metrics, transfers=transfers)
        trace[workload] = dict(config=settings, item=asdict(item), runs=runs)
    return trace


def main():
    if subprocess.check_output(["git", "status", "--porcelain", "--", "simulator"]):
        raise SystemExit("Commit simulator changes before recording results")
    OUTPUT.mkdir(parents=True, exist_ok=True)
    jobs = [(layout, seed) for layout in SCENARIOS for seed in SEEDS]
    path = OUTPUT / "runs.csv"
    with ProcessPoolExecutor(4) as pool, path.open("w", newline="", encoding="utf-8") as file:
        writer = None
        for rows in pool.map(compare, jobs):
            if writer is None:
                writer = csv.DictWriter(file, fieldnames=rows[0])
                writer.writeheader()
            writer.writerows(rows)
    write_json(OUTPUT / "demo.json", demo())
    write_json(OUTPUT / "manifest.json", dict(
        commit=subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip(),
        workload="private", base=BASE, scenarios=SCENARIOS, seeds=list(SEEDS),
        profiles=PROFILES, policies=POLICIES, runs_sha256=sha256(path.read_bytes()).hexdigest()))


if __name__ == "__main__":
    main()
