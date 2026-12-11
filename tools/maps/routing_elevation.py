"""Prepare pinned Mapzen Skadi data for the Rila Valhalla build."""

import gzip
from pathlib import Path
import sys

from fetch_pbf import cache_source


SOURCE = "https://elevation-tiles-prod.s3.amazonaws.com/skadi"
# The six degree squares intersecting 22.95,41.75,24.05,42.50.
TILES = {
    "N41E022": (13455671, "9dfdacbc421b0d0993b6f710cf5a41900c8929609ac014d5a7d19d708ea28e19"),
    "N41E023": (14453355, "c989b8c705ef651f59a06d64e2061ce5f45024a01015d0c2e70b68b983d518f6"),
    "N41E024": (14655295, "ad3bbb8447ee9ae53cb9a32f5f23782c0b91e3e58c6a80ba69cf28080af67260"),
    "N42E022": (14440349, "ed5468d9536dc550b55685291d5995fc35f2b48c68678f791faf7eafd0fd5365"),
    "N42E023": (13309442, "513c9c4b49b5623555e4cd150f95a8b8c53dde80d28721cd8054b0bf70aa516e"),
    "N42E024": (11478038, "47dc11b0f13cd39e7916bd5bcd0694692cbd755710d0e327a2b5e8a061ee4b3f"),
}
HGT_BYTES = 3601 * 3601 * 2


def prepare_elevation(work_dir):
    cache = work_dir / "skadi-cache"
    cache.mkdir(parents=True, exist_ok=True)
    for tile, (size, digest) in TILES.items():
        latitude = tile[:3]
        archive = cache / f"{tile}.hgt.gz"
        cache_source(archive, f"{SOURCE}/{latitude}/{archive.name}", size, digest)
        with gzip.open(archive, "rb") as compressed:
            samples = compressed.read(HGT_BYTES + 1)
        if len(samples) != HGT_BYTES:
            raise ValueError(f"{tile}: unexpected height grid size")
        destination = work_dir / "routing-elevation" / latitude / f"{tile}.hgt"
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_bytes(samples)


if __name__ == "__main__":
    prepare_elevation(Path(sys.argv[1]))
