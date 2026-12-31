"""Offline PDF and PNG views of the sensitivity tables."""

from matplotlib.backends.backend_pdf import PdfPages
from matplotlib.figure import Figure
from matplotlib.lines import Line2D
from matplotlib.ticker import PercentFormatter

from .routing import POLICIES, REPORT_POLICIES

INK = "#143343"
MUTED = "#486375"
COLORS = dict(direct="#687988", epidemic="#C55421", spray="#007D72", prophet="#5F53BF")
LABELS = dict(direct="Direct", epidemic="Flooding", spray="Limited copies", prophet="PRoPHET-style")
COLUMNS = (("private", "Private messages", POLICIES), ("reports", "Public reports", REPORT_POLICIES))
SIZES = (4, 8, 16, 32, 64)


def page(title, subtitle, manifest):
    fig = Figure(figsize=(12, 7.5), facecolor="white")
    fig.text(.067, .929, "TRAILMESH    /    M4     •     SYNTHETIC TRAIL EXPERIMENTS",
             color=COLORS["spray"], weight="bold", size=10)
    fig.text(.067, .856, title, size=23, weight="bold", color=INK)
    fig.text(.067, .808, subtitle, size=11, color=MUTED)
    fig.text(.067, .043, f'{len(manifest["seeds"])} matched seeds   /   4 trail layouts   /   '
             f'50 hikers   /   100 items per run   /   {manifest["commit"][:7]}', size=9, color=MUTED)
    return fig


def axes(fig, rect, title):
    ax = fig.add_axes(rect)
    ax.set_title(title, loc="left", fontsize=13, weight="bold", color=INK, pad=13)
    ax.tick_params(length=0, pad=7, colors=MUTED, labelsize=10)
    ax.spines[:].set_visible(False)
    ax.set_axisbelow(True)
    return ax


def buffers(fig, stats):
    for i, (work, title, policies) in enumerate(COLUMNS):
        ax = axes(fig, [.085 + i * .48, .23, .395, .46], title)
        ax.set_ylim(0, 102)
        ax.yaxis.set_major_formatter(PercentFormatter(100))
        ax.grid(axis="y", color="#E0E9EE")
        ax.set_xticks(range(len(SIZES)), SIZES)
        ax.set_xlabel("Buffer per hiker (KiB)", color=MUTED, labelpad=9)
        for policy in policies:
            rows = [stats[work, policy, f"buffer-{size}"] for size in SIZES]
            x = range(len(rows))
            ax.fill_between(x, [r["ci_low"] for r in rows], [r["ci_high"] for r in rows],
                            color=COLORS[policy], alpha=.14, linewidth=0)
            ax.plot(x, [r["percent"] for r in rows], color=COLORS[policy], marker="o",
                    linewidth=2.3, markersize=5, label=LABELS[policy])
    fig.legend(*fig.axes[0].get_legend_handles_labels(), loc="lower center",
               bbox_to_anchor=(.5, .077), ncol=4, frameon=False, labelcolor=INK)


def effects(fig, comparisons, policy, rows):
    changes = {(c["workload"], c["profile"]): c for c in comparisons
               if c["policy"] == policy and c["reference_policy"] == policy}
    extent = max(abs(changes[work, profile][field]) for work, _, _ in COLUMNS
                 for profile, _ in rows for field in ("ci_low_pp", "ci_high_pp"))
    for i, (work, title, _) in enumerate(COLUMNS):
        ax = axes(fig, [.235 + i * .39, .175, .29, .51], title)
        ax.set_xlim(-extent * 1.15, extent * 1.15)
        ax.axvline(0, color=INK, lw=1)
        ax.set_ylim(len(rows) - .5, -.5)
        ax.set_yticks(range(len(rows)), [label if i == 0 else "" for _, label in rows])
        ax.grid(axis="y", color="#E0E9EE")
        ax.set_xlabel("Change in percentage points", color=MUTED, labelpad=9)
        for j, (profile, _) in enumerate(rows):
            row = changes[work, profile]
            ax.plot([row["ci_low_pp"], row["ci_high_pp"]], [j, j], lw=2, color=COLORS[policy])
            ax.scatter(row["delta_pp"], j, color=COLORS[policy], s=40, zorder=3)
            ax.text(1.04, j, f'{row["delta_pp"]:+.2f}', transform=ax.get_yaxis_transform(),
                    va="center", color=INK, size=10)


def table(fig, stats, profile):
    columns = [.068, .33, .495, .625, .76, .922]
    for i, (work, title, policies) in enumerate(COLUMNS):
        y = .712 - .34 * i
        fig.text(columns[0], y, title, color=INK, size=13, weight="bold")
        labels = ["Policy", "Delivered", "95% interval", "Missed", "Mean delay", "MB / run"]
        y -= .052
        for x, label in zip(columns, labels):
            fig.text(x, y, label, size=10, color=MUTED, ha="left" if x == columns[0] else "right")
        for policy in policies:
            r = stats[work, policy, profile]
            delay = r["mean_latency_min"]
            values = [LABELS[policy], f'{r["percent"]:.1f}%', f'{r["ci_low"]:.1f}–{r["ci_high"]:.1f}%',
                      f'{r["missed"]:,}', f"{delay:.1f} min" if delay is not None else "—",
                      f'{r["mb_per_run"]:.2f}']
            fig.add_artist(Line2D([.068, .922], [y - .018] * 2, color="#E0E9EE", lw=.9))
            y -= .057
            for x, value in zip(columns, values):
                first = x == columns[0]
                fig.text(x, y, value, size=11, color=COLORS[policy] if first else INK,
                         ha="left" if first else "right", weight="bold" if first else "normal")
    fig.text(.068, .097, "Misses count messages or eligible report–reader pairs. Traffic includes control bytes.",
             size=10, color=MUTED)


def render(folder, manifest, stats, comparisons):
    network = [("discovery-40", "Discovery 40%"), ("discovery-60", "Discovery 60%"),
               ("discovery-100", "Discovery 100%"), ("setup-2", "Setup time ×2"),
               ("setup-4", "Setup time ×4"), ("speed-64", "64 bytes/s"),
               ("speed-128", "128 bytes/s"), ("speed-1024", "1,024 bytes/s"),
               ("buffer-16-loss", "Added failures")]
    with PdfPages(folder / "TrailMesh-M4.pdf") as pdf:
        def save(fig, name):
            pdf.savefig(fig)
            fig.savefig(folder / f"{name}.png", dpi=150)

        fig = page("How storage changes delivery", "Delivery and relevant report coverage. "
                   "Shading shows 95% bootstrap intervals under the baseline link model.", manifest)
        buffers(fig, stats)
        save(fig, "buffers")
        fig = page("Delivery, delay and radio traffic", "16 KiB per hiker with baseline links. "
                   "Mean delay includes only deliveries completed before expiry.", manifest)
        table(fig, stats, "buffer-16")
        save(fig, "baseline")
        fig = page("More storage changes the trade-off",
                   "32 KiB per hiker with baseline links. Compare the extra deliveries with the radio traffic per run.",
                   manifest)
        table(fig, stats, "buffer-32")
        save(fig, "larger-buffer")
        fig = page("Limited copies under changing link conditions",
                   "Paired 95% intervals versus 80% discovery, baseline setup and 512 bytes/s. "
                   "Each comparison uses 16 KiB.", manifest)
        effects(fig, comparisons, "spray", network)
        save(fig, "network")
        fig = page("Does link loss change flooding performance?",
                   "Added failures minus baseline at each buffer size. Lines show paired 95% intervals. "
                   "Positive values favor the impaired links.", manifest)
        effects(fig, comparisons, "epidemic", [(f"buffer-{k}-loss", f"{k} KiB") for k in SIZES])
        save(fig, "flooding")
