"""M6 public reports. Keep these profiles and seeds separate from policy tuning."""

import argparse
from functools import partial
from pathlib import Path

from .m5_evaluation import compare
from .reader_experiment import run_matrix

OUTPUT = Path("simulator/results/m6")
SEEDS = range(16100, 16130)
LAYOUTS = ("synthetic-isolated", "synthetic-hut", "rila-corridors")
PROFILES = {
    "short-contacts": dict(nodes=36, messages=72, warning_pct=20, tokens=4,
                           buffer_bytes=6144, goodput_bytes_s=96, payload_bytes=768,
                           setup_s=[4, 8, 16, 24], failures=True),
    "heavy-traffic": dict(nodes=60, messages=144, warning_pct=40, tokens=8,
                          buffer_bytes=12288, goodput_bytes_s=128, payload_bytes=1536,
                          setup_s=[2, 4, 8, 16], failures=True),
}

evaluate = partial(compare, profiles=PROFILES)

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--workers", type=int, default=4)
    args = parser.parse_args()
    run_matrix(evaluate, OUTPUT, SEEDS, args.workers, layouts=LAYOUTS, profiles=PROFILES)
