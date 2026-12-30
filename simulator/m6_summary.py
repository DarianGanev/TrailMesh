"""Build the M6 tables and figure from the recorded public-report runs."""

import csv
import json

import matplotlib.pyplot as plt

from .m5_summary import summarize
from .m6_evaluation import LAYOUTS, OUTPUT, PROFILES, SEEDS

LABELS = {
    "synthetic-isolated": "Изолирани групи",
    "synthetic-hut": "Оживена хижа",
    "rila-corridors": "Пътеки в Рила",
}


def comparisons(rows):
    index = {(r["scenario"], r["profile"], r["policy"]): r for r in rows}
    for layout in LAYOUTS:
        for profile in PROFILES:
            fast, protected, epidemic = (
                index[layout, profile, name] for name in ("fast", "protected", "epidemic")
            )
            ratio = fast["pairs_per_mb"] / epidemic["pairs_per_mb"]
            yield dict(
                scenario=layout, profile=profile, timely_pct=fast["timely_pct"],
                timely_gain_pp=fast["on_time_vs_protected_pp"],
                low=fast["on_time_vs_protected_low"], high=fast["on_time_vs_protected_high"],
                ordinary_gain_pp=fast["ordinary_pct"] - protected["ordinary_pct"],
                coverage_gain_pp=fast["delivered_vs_protected_pp"],
                coverage_vs_epidemic_pp=fast["delivered_vs_epidemic_pp"],
                yield_ratio=ratio, met_target=ratio >= 1.15 and fast["delivered_vs_epidemic_pp"] >= 0,
            )


def plot(cases):
    fig, axes = plt.subplots(1, 2, figsize=(13, 5.5), sharey=True)
    fig.subplots_adjust(left=.31, right=.97, top=.74, bottom=.22, wspace=.12)
    fig.text(.035, .9, "Какво се променя, когато предупрежденията са с предимство?", weight="bold", fontsize=18)
    fig.text(.035, .835, "Разлика спрямо преноса без приоритет в процентни пунктове. Положителните стойности означават повече доставки.")
    for ax, title in zip(axes, ("Предупреждения до 15 минути", "Други сигнали преди изтичане")):
        ax.set_title(title, fontsize=11, loc="left", weight="bold", pad=12)
        ax.axvline(0, color="#758594", lw=1)
        ax.spines[:].set_visible(False)
        ax.tick_params(length=0, pad=6, labelsize=10)
        ax.set_xlim(-8, 8)
        ax.set_xticks(range(-8, 9, 4))
        ax.grid(axis="y", color="#e5ebef")
        ax.set_ylim(len(cases)-.5, -.5)
    labels = []
    for i, row in enumerate(cases):
        profile = "кратки контакти" if row["profile"] == "short-contacts" else "голямо натоварване"
        labels.append(f"{LABELS[row['scenario']]}  /  {profile}")
        axes[0].plot([row["low"], row["high"]], [i, i], lw=2, color="#116597")
        for ax, key in zip(axes, ("timely_gain_pp", "ordinary_gain_pp")):
            value = row[key]
            color = "#116597" if value >= 0 else "#ad421c"
            ax.plot(value, i, "o", color=color)
            ax.text(7.95 if value >= 0 else 1, i, f"{value:+.2f}".replace(".", ","), ha="right" if value >= 0 else "left",
                    va="center", color=color, weight="bold", fontsize=9)
    axes[0].set_yticks(range(len(labels)), labels)
    fig.text(.035, .09, "30 повторения на сценарий. Отсечките показват 95% доверителни интервали за разликата при предупрежденията.", fontsize=10)
    fig.text(.035, .04, "Симулирани срещи. Пътеки в Рила © OpenStreetMap contributors, ODbL 1.0, чрез Geofabrik.", fontsize=9)
    fig.savefig(OUTPUT / "comparison.png", dpi=150)
    plt.close(fig)


def write(name, rows):
    with (OUTPUT / name).open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=rows[0])
        writer.writeheader()
        writer.writerows(rows)


if __name__ == "__main__":
    manifest = json.loads((OUTPUT / "manifest.json").read_text())
    if (manifest["profiles"] != PROFILES or manifest["seeds"] != list(SEEDS)
            or manifest["scenarios"] != list(LAYOUTS) or manifest["modified"]):
        raise ValueError("Rebuild M6 runs from a clean simulator checkout with the reserved profiles")
    rows = list(summarize(OUTPUT))
    cases = list(comparisons(rows))
    write("summary.csv", rows)
    write("comparisons.csv", cases)
    plot(cases)
