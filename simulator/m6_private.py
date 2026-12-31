"""M6 single-recipient transfers. The simulator models delivery, not decryption."""

import argparse
import csv
import json
import subprocess
from collections import Counter
from concurrent.futures import ProcessPoolExecutor
from dataclasses import asdict
from hashlib import sha256
from itertools import product
from pathlib import Path

from .m6_evaluation import LABELS
from .m6_evaluation import OUTPUT as PUBLIC
from .m6_evaluation import write
from .mobility import SCENARIOS
from .reachability import coverage, earliest_arrivals
from .routing import POLICIES, Contact, Message, Report, generate, replay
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


NAMES = {
    "direct": "Директно",
    "epidemic": "Епидемично",
    "spray": "Spray-and-Wait",
    "prophet": "PRoPHET",
}
LAYOUTS = LABELS | {"synthetic-linear": "Една пътека", "synthetic-branching": "Разклонения"}


def load(folder):
    manifest = json.loads((folder / "manifest.json").read_text())
    path = folder / "runs.csv"
    if (manifest["seeds"] != list(SEEDS) or manifest["profiles"] != PROFILES
            or manifest["base"] != BASE or manifest["workload"] != "private"
            or sha256(path.read_bytes()).hexdigest() != manifest["runs_sha256"]):
        raise ValueError("Check the private experiment version and results")
    runs, matched = {}, {}
    with path.open(encoding="utf-8", newline="") as file:
        for row in csv.DictReader(file):
            key = row["scenario"], row["profile"], int(row["seed"]), row["policy"]
            common = tuple(row[k] for k in ("targets", "contacts", "reachable", "setup_failures",
                                             "discovery_misses", "recipients"))
            if key in runs or matched.setdefault(key[:3], common) != common:
                raise ValueError(f"Unpaired or repeated run {key}")
            if (int(row["targets"]) != BASE["messages"]
                    or len(json.loads(row["delays_s"])) != int(row["delivered"])
                    or len(json.loads(row["recipient_rates"])) != int(row["recipients"])):
                raise ValueError(f"Inconsistent outcomes {key}")
            runs[key] = row
    if runs.keys() != set(product(SCENARIOS, PROFILES, SEEDS, POLICIES)):
        raise ValueError("Missing or unexpected runs")
    return runs


def summary(runs):
    import numpy as np

    from .analysis import BOOTSTRAP_SEED, BOOTSTRAPS

    rng = np.random.default_rng(BOOTSTRAP_SEED)
    draws = rng.integers(len(SEEDS), size=(BOOTSTRAPS, len(SEEDS)))
    for layout, profile in product(SCENARIOS, PROFILES):
        def series(policy):
            return [runs[layout, profile, seed, policy] for seed in SEEDS]

        reference = np.array([float(r["delivery_ratio"]) for r in series("spray")])
        for policy in POLICIES:
            group = series(policy)
            rates = np.array([float(r["delivery_ratio"]) for r in group])
            delta = 100 * (rates - reference)
            low, high = np.percentile(delta[draws].mean(axis=1), [2.5, 97.5])
            row = dict(scenario=layout, profile=profile, policy=policy,
                       delivered_pct=100 * rates.mean(), vs_spray_pp=delta.mean(),
                       low_pp=low, high_pp=high)
            for field in ("targets", "delivered", "reachable", "recipients", "recipients_missed",
                          "contacts", "successful_contacts", "radio_bytes", "control_bytes",
                          "relay_bytes", "partial_bytes", "partial_frames", "lost_confirmations",
                          "storage_rejections", "discovery_misses", "setup_failures"):
                row[field] = sum(int(r[field]) for r in group)
            for field, a, b in (("reachable_pct", "delivered", "reachable"),
                                ("missed_pct", "recipients_missed", "recipients"),
                                ("contact_success_pct", "successful_contacts", "contacts")):
                row[field] = 100 * row[a] / row[b] if row[b] else None
            row["mb_per_run"] = row["radio_bytes"] / len(group) / 1e6
            for field in ("delays_s", "recipient_rates"):
                values = [v for r in group for v in json.loads(r[field])]
                for q in (10, 50, 90):
                    row[f"{field}_p{q}"] = np.percentile(values, q) if values else None
            yield row


def plot(rows):
    import matplotlib.pyplot as plt

    fig, axes = plt.subplots(2, 2, figsize=(11, 6), sharex=True)
    colors = ("#10608b", "#af421f")
    for ax, layout in zip(axes.flat, SCENARIOS):
        ax.set_title(LAYOUTS[layout], loc="left", weight="bold")
        ax.set_yticks(range(4), list(NAMES.values()))
        ax.set_xlim(0, 100)
        ax.set_ylim(3.55, -.55)
        ax.spines[:].set_visible(False)
        ax.tick_params(length=0)
        ax.grid(axis="x", alpha=.2)
        for i, policy in enumerate(NAMES):
            for j, profile in enumerate(PROFILES):
                r = next(r for r in rows if (r["scenario"], r["policy"], r["profile"])
                         == (layout, policy, profile))
                ax.plot([r["delivered_pct"]], [i + (j-.5)*.24], "o", color=colors[j],
                        label=("Без допълнителни откази", "С откази и прекъсвания")[j] if i == 0 else None)
    fig.subplots_adjust(left=.16, right=.97, top=.79, bottom=.12, wspace=.55, hspace=.36)
    fig.text(.04, .92, "Какъв дял от личните съобщения достига получателя?", weight="bold", fontsize=17)
    fig.legend(*axes.flat[0].get_legend_handles_labels(), loc="upper left",
               bbox_to_anchor=(.025, .9), ncol=2, frameon=False)
    fig.text(.04, .025, "Доставки в проценти от 3000 съобщения за всяка точка. Симулация на преноса без дешифриране.")
    fig.savefig(OUTPUT / "delivery.png", dpi=150)
    plt.close(fig)


def public_plot():
    import matplotlib.pyplot as plt

    with (PUBLIC / "summary.csv").open(encoding="utf-8") as file:
        rows = list(csv.DictReader(file))
    fig, axes = plt.subplots(1, 2, figsize=(12, 5))
    for ax, profile, title in zip(axes, ("short-contacts", "heavy-traffic"),
                                  ("Кратки контакти", "Голямо натоварване")):
        ax.set_title(title, loc="left", weight="bold")
        for layout, color in zip(LABELS, ("#15664b", "#10608b", "#af421f")):
            pair = [r for r in rows if r["scenario"] == layout and r["profile"] == profile
                    and r["policy"] in ("epidemic", "fast")]
            if {r["policy"] for r in pair} != {"fast", "epidemic"} or len(pair) != 2:
                raise ValueError("Missing public comparison")
            ax.plot([float(r["mb_per_run"]) for r in pair],
                    [float(r["coverage_pct"]) for r in pair], color=color, label=LABELS[layout])
            for r in pair:
                ax.scatter(float(r["mb_per_run"]), float(r["coverage_pct"]), s=65,
                           marker="o" if r["policy"] == "fast" else "s", color=color, zorder=3)
        ax.grid(alpha=.2)
        ax.set_ylim(0, 100)
        ax.set_xlabel("Средно пренесени MB за 6 часа")
        ax.set_ylabel("Покритие на сигналите (%)")
    fig.subplots_adjust(left=.07, right=.97, top=.79, bottom=.23)
    fig.text(.04, .91, "Покритие и разход на данни при пренос на публични сигнали", fontsize=17, weight="bold")
    fig.legend(*axes[0].get_legend_handles_labels(), loc="lower left", bbox_to_anchor=(.025, .046),
               ncol=3, frameon=False)
    fig.text(.04, .02, "Кръг – fast. Квадрат – епидемично препращане. Симулация върху данни © OpenStreetMap contributors, ODbL 1.0.")
    fig.savefig(PUBLIC / "traffic.png", dpi=150)
    plt.close(fig)


def write_results():
    rows = list(summary(load(OUTPUT)))
    write("private/summary.csv", rows)
    plot(rows)
    public_plot()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--summary", action="store_true", help="Summarize existing runs without rerunning the simulation")
    args = parser.parse_args()
    if args.summary:
        write_results()
        return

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
