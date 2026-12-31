"""GeoRoute v1 for synthetic public reports. No private message inputs."""

from dataclasses import dataclass
from math import exp, isfinite, sqrt
from random import Random

WEIGHTS = {"relevance": .40, "severity": .25, "evidence": .15, "carrier": .15, "diversity": .05}
INPUTS = (*WEIGHTS, "freshness")
CELL_WIDTH = 4
SEGMENT_METERS = 500
CELL_BYTES = 8


def cell(site):
    arm, position = site
    return arm, position // CELL_WIDTH


def subscriptions(centers, seed, fraction=0):
    """Emit at most one unordered area cell per consenting synthetic hiker."""
    if not 0 <= fraction <= 1:
        raise ValueError("Invalid sharing fraction")
    rng = Random(f"consent-{seed}")
    return {node: cell(centers[node]) for node in sorted(centers) if rng.random() < fraction}


def proximity(site, area, radius, isolated):
    arm, offset = site
    other, index = area
    low = index * CELL_WIDTH
    high = low + CELL_WIDTH - 1
    if arm == other:
        distance = max(low - offset, offset - high, 0)
    elif isolated:
        return 0.0
    else:
        distance = offset + low
    return 1.0 if distance <= radius else exp(-distance * SEGMENT_METERS / 3000)


@dataclass(frozen=True)
class Attributes:
    severity: float
    evidence: float = 0.5

    def __post_init__(self):
        if not all(isfinite(x) and 0 <= x <= 1 for x in (self.severity, self.evidence)):
            raise ValueError("Scores must be finite values between zero and one")


def synthetic_attributes(reports, seed):
    rng = Random(f"attributes-{seed}")
    return {report.id: Attributes(rng.choice((0.25, 0.5, 1.0)), rng.choice((0.25, 0.5, 0.75)))
            for report in reports}


@dataclass(frozen=True)
class GeoRoute:
    areas: dict
    attributes: dict
    radius: int
    isolated: bool
    omit: str | None = None

    def __post_init__(self):
        if self.omit is not None and self.omit not in INPUTS:
            raise ValueError("Unknown GeoRoute input")

    diversity_cell = staticmethod(cell)

    def relevance(self, site, node):
        return proximity(site, self.areas[node], self.radius, self.isolated)

    def exchange_bytes(self, a, b):
        return CELL_BYTES * ((a in self.areas) + (b in self.areas))

    def priority(self, sender, peer, item_id, site, size, age, lifetime, cell_count):
        attributes = self.attributes[item_id]
        relevance, improvement = 0.5, 0.0
        if peer in self.areas:
            relevance = self.relevance(site, peer)
            if sender in self.areas:
                local = self.relevance(site, sender)
                improvement = max(0.0, relevance - local)

        freshness = 1.0 if self.omit == "freshness" else 2 ** (-2 * max(age, 0) / lifetime)
        inputs = dict(relevance=relevance, severity=attributes.severity,
                      evidence=attributes.evidence, carrier=improvement, diversity=1 / cell_count)
        utility = sum(weight * inputs[key] for key, weight in WEIGHTS.items() if key != self.omit)
        return freshness * utility / sqrt(max(size, 256))
