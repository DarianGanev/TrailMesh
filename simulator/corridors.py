"""Real trail geometry with synthetic out-and-back hikes and public reports."""

from bisect import bisect_right
from collections import defaultdict
from functools import lru_cache
from itertools import accumulate, pairwise
from math import dist, exp, floor, hypot
from random import Random

from .georoute import CELL_BYTES, GeoRoute
from .routing import Contact, Report
from .trails import METERS, ORIGIN

RADIUS_M = 1000
CONTACT_M = 60
MAX_CELLS = 8
# Precision-five geohashes have 13 longitude bits and 12 latitude bits.
WIDTH, HEIGHT = 360 / 8192 * METERS[0], 180 / 4096 * METERS[1]
X0, Y0 = (ORIGIN[0] + 180) * METERS[0], (ORIGIN[1] + 90) * METERS[1]


@lru_cache(maxsize=4096)
def bucket(site):
    return floor((site[0] + X0) / WIDTH), floor((site[1] + Y0) / HEIGHT)


@lru_cache(maxsize=32768)
def distance_to_cells(site, cells):
    x, y = site[0] + X0, site[1] + Y0
    return min(hypot(max(i * WIDTH - x, x - (i + 1) * WIDTH, 0),
                     max(j * HEIGHT - y, y - (j + 1) * HEIGHT, 0)) for i, j in cells)


class CorridorRanker(GeoRoute):
    diversity_cell = staticmethod(bucket)

    def relevance(self, site, node):
        distance = distance_to_cells(site, self.areas[node])
        return 1.0 if distance <= self.radius else exp(-distance / 3000)

    def exchange_bytes(self, a, b):
        return CELL_BYTES * (len(self.areas.get(a, ())) + len(self.areas.get(b, ())))


class Trail:
    def __init__(self, points):
        self.points = [tuple(p) for p in points]
        self.offsets = list(accumulate((dist(a, b) for a, b in pairwise(self.points)), initial=0))
        self.length = self.offsets[-1]
        if self.length <= 0:
            raise ValueError("A trail needs at least two distinct points")

    def point(self, offset):
        if offset >= self.length:
            return self.points[-1]
        i = bisect_right(self.offsets, offset) - 1
        fraction = (offset - self.offsets[i]) / (self.offsets[i + 1] - self.offsets[i])
        a, b = self.points[i:i + 2]
        return (a[0] + fraction * (b[0] - a[0]), a[1] + fraction * (b[1] - a[1]))

    def offset(self, distance):
        return self.length - abs(distance % (2 * self.length) - self.length)

    def visits(self, site, start, end, radius):
        # The local itinerary may turn at either endpoint during the report's lifetime.
        bounds = [self.offset(start), self.offset(end)]
        for turn in range(floor(start / self.length) + 1, floor(end / self.length) + 1):
            bounds.append(self.length if turn % 2 else 0)
        low, high = min(bounds), max(bounds)
        vertices = self.points[bisect_right(self.offsets, low):bisect_right(self.offsets, high)]
        x, y = site
        for (u, v), (w, z) in pairwise([self.point(low), *vertices, self.point(high)]):
            if not (min(u, w) - radius <= x <= max(u, w) + radius and
                    min(v, z) - radius <= y <= max(v, z) + radius):
                continue
            dx, dy = w - u, z - v
            norm = dx * dx + dy * dy
            t = max(0, min(1, ((x - u) * dx + (y - v) * dy) / norm)) if norm else 0
            if hypot(x - u - dx * t, y - v - dy * t) <= radius:
                return True
        return False

    @lru_cache(maxsize=64)
    def cells(self, stale=False):
        length = self.length / 3 if stale else self.length
        samples = {bucket(self.point(i)) for i in range(0, int(length), 100)}
        samples.add(bucket(self.point(length)))
        return frozenset(sorted(samples)[:MAX_CELLS])


def disclose(routes, assignments, seed, percent=0, error="accurate"):
    if not 0 <= percent <= 100 or error not in ("accurate", "half_wrong", "wrong", "stale"):
        raise ValueError("Invalid disclosure setting")
    order = list(range(len(assignments)))
    Random(f"share-{seed}").shuffle(order)
    areas = {}
    for i, node in enumerate(order[:round(len(order) * percent / 100)]):
        route = assignments[node]
        if error == "wrong" or (error == "half_wrong" and i % 2 == 0):
            route = (route + 1) % len(routes)
        areas[node] = routes[route].cells(stale=error == "stale")
    return areas


def trace(config, trails, seed):
    rng = Random(seed)
    nodes = range(config["nodes"])
    choices = [rng.randrange(len(trails)) for _ in nodes]
    plans = [(trails[i], rng.uniform(0, trails[i].length * 2), rng.uniform(.8, 1.5)) for i in choices]
    end, step = config["duration_s"], config["step_s"]
    reports, contacts = [], []
    scheduled = defaultdict(list)
    for item in range(config["messages"]):
        scheduled[rng.randrange(0, end, step)].append((item, rng.choice(nodes)))
    for now in range(0, end, step):
        locations = [trail.point(trail.offset(start + now * speed)) for trail, start, speed in plans]
        for item, source in scheduled[now]:
            site = locations[source]
            expires = now + config["ttl_s"]
            readers = tuple(n for n, (trail, start, speed) in enumerate(plans)
                            if n != source and trail.visits(site, start + now * speed,
                                                           start + min(end, expires) * speed, RADIUS_M))
            reports.append(Report(now, item, source, site, readers, config["payload_bytes"], expires))

        available = list(nodes)
        rng.shuffle(available)
        while available:
            a = available.pop()
            for b in available:
                if dist(locations[a], locations[b]) <= CONTACT_M:
                    available.remove(b)
                    contacts.append(Contact(now, a, b, min(step, end - now),
                                            rng.choice(config["setup_s"]),
                                            rng.random() < config["discovery_probability"]))
                    break
    return reports, contacts, choices
