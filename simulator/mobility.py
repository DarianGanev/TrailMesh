"""Synthetic walks. A site is (trail arm, distance from the junction)."""

from collections import defaultdict

SCENARIOS = ("synthetic-linear", "synthetic-branching", "synthetic-isolated", "synthetic-hut")
JUNCTION = (-1, 0)
HUT_STEPS = 10
HUT_LINKS = 3


def walk(config, rng):
    scenario = config["scenario"]
    isolated = scenario == "synthetic-isolated"
    branching = scenario in ("synthetic-branching", "synthetic-hut")
    arms = 3 if branching else 2 if isolated else 1
    length, remainder = divmod(config["trail_segments"], arms)
    if not length or remainder:
        raise ValueError(f"{scenario} needs a positive multiple of {arms} trail segments")

    nodes = range(config["nodes"])
    positions = [rng.randint(0, length) for _ in nodes]
    directions = [rng.choice((-1, 1)) for _ in nodes]
    trails = [node % arms for node in nodes]
    hut = scenario == "synthetic-hut"
    resting = [HUT_STEPS - 1 if hut and pos == 0 else 0 for pos in positions]

    for now in range(0, config["duration_s"], config["step_s"]):
        groups = defaultdict(list)
        for node, position in enumerate(positions):
            junction = branching and position == 0
            site = JUNCTION if junction else (trails[node], position)
            groups[site].append(node)
            if resting[node]:
                resting[node] -= 1
                continue
            if position in (0, length):
                directions[node] = 1 if position == 0 else -1
            if rng.random() < 0.8:
                if junction:
                    # Choose either outgoing arm, never teleport between branches.
                    trails[node] = (trails[node] + rng.choice((1, 2))) % arms
                positions[node] += directions[node]
                if hut and positions[node] == 0:
                    resting[node] = HUT_STEPS - 1
        yield now, groups


def pairs(groups, scenario, rng):
    for site, group in groups.items():
        rng.shuffle(group)
        if scenario == "synthetic-hut" and site == JUNCTION:
            group = group[:2 * HUT_LINKS]
        yield from zip(group[::2], group[1::2])
