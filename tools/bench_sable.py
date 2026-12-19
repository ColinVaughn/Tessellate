#!/usr/bin/env python3
"""Measure Tessellate's Sable compat patches under a block-change load.

Sable sends every block change through its physics system, and Tessellate's patches serialize the
parts of that path that are not thread-safe (see docs/compat-patches.md). This measures the cost
when several regions change blocks at once.

Each area is a separate region with a grid of observer clocks, changing blocks on the region's
worker every few ticks, and small Sable sub-levels resting on the grid so the physics pipeline has
live bodies whose terrain keeps changing. As in bench_parallel.py, an item's Age measures each
area's TPS.

Requires Sable in run/mods. The script builds its own load and, unless --keep is given, removes it
afterwards: the sub-levels with `/sable remove`, then the blocks. Sub-levels left in the areas by an
earlier run are removed before building.

Usage:
    python tools/bench_sable.py --areas 4 --grid 48 --save /tmp/sable.json --label baseline
    python tools/bench_sable.py --report /tmp/sable.json
"""

import argparse
import json
import os
import re
import statistics
import sys
import time

from bench_parallel import AREA_SIZE, area_bounds, center, tick_stats, execution_mode
from rcon import Rcon
from regions import ParseError, parse

FLOOR_Y = 3
GRID_Y = 4
GRID_OFFSET = 4
BODY_SIZE = 3

# Sable's replies (assets/sable/lang/en_us.json in Sable 2.0.6). A dedicated server translates mod
# lang keys on NeoForge and Fabric; an untranslated reply reads as the raw key. Success is matched
# positively: Brigadier's parse errors ("Incorrect argument for command", "Expected whitespace to
# end one argument") and vanilla ones ("That position is not loaded") would pass a check for the
# word "error".
ASSEMBLED_RE = re.compile(r"Assembled a region \d+ blocks to a new sub-level"
                          r"|commands\.sable\.sub_level\.assemble\.region\.success")
FOUND_RE = re.compile(r"Found (\d+) sub-levels:")
NONE_FOUND_RE = re.compile(r"No sub-levels found|commands\.sable\.fail\.no_sub_levels")
# Sub-levels are selected by distance from the area's centre. Every block of an area is within
# AREA_SIZE of it, and areas are AREA_SPACING (2048) apart, so this never reaches a neighbour.
BODY_RADIUS = AREA_SIZE

FAILURES = []


def check(label, condition, detail=""):
    status = "PASS" if condition else "FAIL"
    print(f"  [{status}] {label}" + (f"  ({detail})" if detail else ""))
    if not condition:
        FAILURES.append(label)
    return bool(condition)


def run(rcon, command):
    return rcon.command(f"execute in minecraft:overworld run {command}")


def positive_int(text):
    value = int(text)
    if value < 1:
        raise argparse.ArgumentTypeError(f"must be at least 1, got {value}")
    return value


def non_negative_int(text):
    value = int(text)
    if value < 0:
        raise argparse.ArgumentTypeError(f"must not be negative, got {value}")
    return value


def positive_float(text):
    value = float(text)
    if not value > 0:
        raise argparse.ArgumentTypeError(f"must be greater than 0, got {text}")
    return value


def grid_size(text):
    value = int(text)
    largest = AREA_SIZE - GRID_OFFSET
    if not 2 <= value <= largest:
        raise argparse.ArgumentTypeError(f"must be 2..{largest} to fit the area, got {value}")
    return value


def prepare_world(rcon, areas):
    print("preparing the world")
    for rule, value in [
        ("doMobSpawning", "false"),
        ("doDaylightCycle", "false"),
        ("doWeatherCycle", "false"),
        ("doFireTick", "false"),
        ("randomTickSpeed", "0"),
        ("doTileDrops", "false"),
    ]:
        rcon.command(f"gamerule {rule} {value}")
    rcon.command("time set noon")
    run(rcon, "forceload remove all")
    rcon.command("kill @e[type=item]")
    for index in range(areas):
        lo, hi = area_bounds(index)
        run(rcon, f"forceload add {lo[0]} {lo[1]} {hi[0]} {hi[1]}")
    time.sleep(2.5)
    for index in range(areas):
        lo, hi = area_bounds(index)
        run(rcon, f"fill {lo[0]} {FLOOR_Y} {lo[1]} {hi[0]} {FLOOR_Y} {hi[1]} minecraft:stone")
        left = remove_bodies(rcon, index)
        if left:
            print(f"    could not remove {left} sub-level(s) left in area {index}")
        clear_area(rcon, index)


def grid_bounds(index, grid):
    lo, _ = area_bounds(index)
    x0, z0 = lo[0] + GRID_OFFSET, lo[1] + GRID_OFFSET
    return x0, z0, x0 + grid - 1, z0 + grid - 1


def build_clocks(rcon, index, grid):
    """Fill a grid x grid square with facing observer pairs, which clock each other forever."""
    x0, z0, x1, z1 = grid_bounds(index, grid)
    run(rcon, f"fill {x0} {GRID_Y} {z0} {x1} {GRID_Y} {z1} minecraft:observer[facing=east]")
    for x in range(x0 + 1, x1 + 1, 2):
        run(rcon, f"fill {x} {GRID_Y} {z0} {x} {GRID_Y} {z1} minecraft:observer[facing=west]")


def build_bodies(rcon, index, grid, count):
    """Assemble small stone cubes into Sable sub-levels resting on the clock grid."""
    x0, z0, x1, z1 = grid_bounds(index, grid)
    made = 0
    step = max(BODY_SIZE + 2, (grid - BODY_SIZE) // max(1, count))
    for i in range(count):
        bx = x0 + 1 + (i * step) % max(1, grid - BODY_SIZE)
        bz = z0 + 1 + ((i * step) // max(1, grid - BODY_SIZE)) * (BODY_SIZE + 2)
        if bz + BODY_SIZE > z1:
            break
        y = GRID_Y + 2
        lo = f"{bx} {y} {bz}"
        hi = f"{bx + BODY_SIZE - 1} {y + BODY_SIZE - 1} {bz + BODY_SIZE - 1}"
        run(rcon, f"fill {lo} {hi} minecraft:stone")
        out = run(rcon, f"sable assemble area {lo} {hi}")
        if assembled(out):
            made += 1
        else:
            print(f"    assemble failed in area {index}: {out.strip()}")
    return made


def assembled(reply):
    """Whether `/sable assemble area` reported a new sub-level."""
    return ASSEMBLED_RE.search(reply) is not None


def parse_body_count(reply):
    """Sub-levels listed by `/sable info`, 0 for none, None if the reply is neither."""
    match = FOUND_RE.search(reply)
    if match:
        return int(match.group(1))
    if NONE_FOUND_RE.search(reply):
        return 0
    return None


def at_area(index, command):
    lo, hi = area_bounds(index)
    cx, cz = center(lo, hi)
    return f"execute in minecraft:overworld positioned {cx} {GRID_Y} {cz} run {command}"


def count_bodies(rcon, index):
    """Sub-levels in the area, or None if `/sable info` gave no count (e.g. untranslated)."""
    reply = rcon.command(at_area(index, f"sable info @e[distance=..{BODY_RADIUS}]"))
    return parse_body_count(reply)


def remove_bodies(rcon, index):
    """Removes the area's sub-levels; returns how many are left, 0 if it cannot tell."""
    rcon.command(at_area(index, f"sable remove @e[distance=..{BODY_RADIUS}]"))
    return count_bodies(rcon, index) or 0


def separate_regions(regions_text, areas):
    """Region id per area from `/tessellate regions verbose`, None where no region is near."""
    try:
        world = parse(regions_text).get("minecraft:overworld")
    except ParseError as error:
        # A failed check rather than an exception, so the saved run is still marked invalid.
        print(f"    {error}")
        world = None
    ids = []
    for index in range(areas):
        rid = None
        if world is not None:
            rid, _ = world.region_near(*center(*area_bounds(index)))
        ids.append(rid)
    return ids


def spawn_probe(rcon, index):
    """An item whose Age counts the area's ticks. Selected by tag, so a body pushing it away or
    another item nearby cannot break the reading."""
    lo, hi = area_bounds(index)
    cx, cz = center(lo, hi)
    run(rcon, f"summon minecraft:item {cx} {GRID_Y} {cz} "
        '{Item:{id:"minecraft:diamond",count:1},Age:-30000s,PickupDelay:32767s,NoGravity:1b,'
        f'Tags:["tessellate_probe_{index}"]}}')
    return index


def read_age(rcon, index):
    out = run(rcon, f"data get entity @e[type=item,tag=tessellate_probe_{index},limit=1] Age")
    match = re.search(r"following entity data: (-?\d+)", out)
    if not match:
        raise RuntimeError(f"could not read the probe in area {index}: {out}")
    return int(match.group(1))


def clear_area(rcon, index):
    # One layer per command: a whole area at once is over /fill's 32768-block limit.
    lo, hi = area_bounds(index)
    for y in range(GRID_Y, GRID_Y + 13):
        out = run(rcon, f"fill {lo[0]} {y} {lo[1]} {hi[0]} {y} {hi[1]} minecraft:air")
        if "Too many" in out:
            raise RuntimeError(out)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--areas", type=positive_int, default=4)
    parser.add_argument("--grid", type=grid_size, default=48, help="observer grid edge per area")
    parser.add_argument("--bodies", type=non_negative_int, default=4,
                        help="Sable sub-levels per area")
    parser.add_argument("--window", type=positive_float, default=10.0)
    parser.add_argument("--samples", type=positive_int, default=5)
    parser.add_argument("--warmup", type=non_negative_int, default=2)
    parser.add_argument("--hold", type=float, default=0.0,
                        help="seconds to keep the load running after sampling, e.g. for a profiler")
    parser.add_argument("--keep", action="store_true", help="leave the load in place afterwards")
    parser.add_argument("--label", help="name for this arm")
    parser.add_argument("--save", metavar="FILE")
    parser.add_argument("--report", metavar="FILE")
    args = parser.parse_args()

    if args.report:
        return report(args.report)

    with Rcon(timeout=600.0) as rcon:
        mode = execution_mode(rcon)
        compat = rcon.command("tessellate compat")
        print(f"tessellate Sable block-change benchmark\nexecution: {mode}")
        check("Sable is installed and patched", "sable." in compat,
              "" if "sable." in compat else "no sable patches listed")

        prepare_world(rcon, args.areas)
        probes = [spawn_probe(rcon, i) for i in range(args.areas)]

        print(f"\nbuilding {args.grid}x{args.grid} observer clocks and {args.bodies} "
              f"sub-level(s) in each of {args.areas} area(s)")
        bodies = 0
        for index in range(args.areas):
            build_clocks(rcon, index, args.grid)
            bodies += build_bodies(rcon, index, args.grid, args.bodies)
        expected = args.areas * args.bodies
        check("every sub-level assembled", bodies == expected, f"{bodies} of {expected}")
        counts = [count_bodies(rcon, index) for index in range(args.areas)]
        if None in counts:
            print("    /sable info gave no count; relying on the assemble replies")
        else:
            check("every area holds its sub-levels", counts == [args.bodies] * args.areas,
                  f"per area {counts}, expected {args.bodies}")
        time.sleep(4.0)

        print(f"\n{args.warmup} warmup window(s), then {args.samples} measured")
        sample_tps, sample_mspt = [], []
        for sample in range(args.warmup + args.samples):
            before = [(read_age(rcon, probe), time.monotonic()) for probe in probes]
            time.sleep(args.window)
            after = [(read_age(rcon, probe), time.monotonic()) for probe in probes]
            rates = [(end_age - start_age) / (end_time - start_time)
                     for (start_age, start_time), (end_age, end_time)
                     in zip(before, after, strict=True)]
            mean_mspt, p95_mspt = tick_stats(rcon)
            warmup = sample < args.warmup
            print(f"    {'warmup' if warmup else 'sample'}: "
                  f"{min(rates):5.2f}..{max(rates):5.2f} TPS, "
                  f"{mean_mspt:6.1f} ms mean, {p95_mspt:6.1f} ms p95")
            if not warmup:
                sample_tps.append(rates)
                sample_mspt.append(mean_mspt)

        if args.hold > 0:
            print(f"\nholding the load for {args.hold:.0f}s")
            time.sleep(args.hold)

        tps = [statistics.median(rates) for rates in zip(*sample_tps, strict=True)]
        mean_tps = statistics.mean(tps)
        mspt = statistics.median(sample_mspt)
        print("\n  medians")
        for index, rate in enumerate(tps):
            print(f"  area {index}       {rate:5.2f} TPS")
        print(f"  mean area    {mean_tps:5.2f} TPS")
        print(f"  main MSPT    {mspt:.1f} ms")
        save(args, mode, tps, mean_tps, mspt, sample_tps, sample_mspt)

        # Matched to the areas by position: a count of region# lines would also count spawn's.
        ids = separate_regions(rcon.command("tessellate regions verbose"), args.areas)
        check("every area is a separate region",
              None not in ids and len(set(ids)) == args.areas,
              "region per area: " + ", ".join(str(rid) for rid in ids))
        compat = rcon.command("tessellate compat")
        # Disabled is not a failure: ab_sable.sh disables a patch for its "without" arm. Printed
        # below so a run can be matched to its arm.
        check("no Sable patch failed or was skipped",
              not re.search(r"sable\.[^\n]*: (failed|unsupported|not loaded)", compat),
              "see /tessellate compat")
        for line in compat.splitlines():
            if "sable." in line and line.rstrip().endswith("disabled"):
                print(f"    disabled for this run: {line.strip()}")
        if FAILURES:
            # Saved before the checks so an RCON error can't lose the run; flag it instead.
            mark_invalid(args)

        if not args.keep:
            print("\ncleaning up")
            for index in range(args.areas):
                left = remove_bodies(rcon, index)
                if left:
                    print(f"    could not remove {left} sub-level(s) in area {index}")
                clear_area(rcon, index)
            rcon.command("kill @e[type=item]")
            run(rcon, "forceload remove all")

    print("\n" + "=" * 68)
    if FAILURES:
        print(f"{len(FAILURES)} check(s) FAILED")
        for name in FAILURES:
            print(f"  - {name}")
        return 1
    print("all harness checks passed")
    return 0


def save(args, mode, tps, mean_tps, mspt, sample_tps, sample_mspt):
    """Appends this run as soon as it is measured, so a later RCON hiccup cannot lose it."""
    if not (args.save and args.label):
        return
    runs = []
    if os.path.exists(args.save):
        with open(args.save, encoding="utf-8") as handle:
            runs = json.load(handle)
    runs.append({"label": args.label, "mode": mode, "areas": args.areas, "grid": args.grid,
                 "bodies": args.bodies, "tps": tps, "mean_tps": mean_tps, "mspt": mspt,
                 "sample_tps": sample_tps, "sample_mspt": sample_mspt,
                 "valid": not FAILURES})
    with open(args.save, "w", encoding="utf-8") as handle:
        json.dump(runs, handle, indent=2)
    print(f"saved to {args.save}")


def mark_invalid(args):
    """Marks the last saved run with this label as invalid."""
    if not (args.save and args.label and os.path.exists(args.save)):
        return
    with open(args.save, encoding="utf-8") as handle:
        runs = json.load(handle)
    for entry in reversed(runs):
        if entry["label"] == args.label:
            entry["valid"] = False
            break
    with open(args.save, "w", encoding="utf-8") as handle:
        json.dump(runs, handle, indent=2)


def report(path):
    with open(path, encoding="utf-8") as handle:
        runs = json.load(handle)
    by_label = {}
    for entry in runs:
        by_label.setdefault(entry["label"], []).append(entry)
    print(f"\n{'arm':24s} {'runs':>4s} {'mean area TPS':>14s} {'per run':>28s} {'MSPT':>7s}")
    for label, entries in by_label.items():
        # Invalid runs are listed but left out of the mean and MSPT: a run whose areas merged
        # into one region or whose patches failed measures something else.
        valid = [e for e in entries if e.get("valid", True)]
        per_run = " ".join(f"{e['mean_tps']:5.2f}" + ("" if e.get("valid", True) else "*")
                           for e in entries)
        if valid:
            mean = f"{statistics.mean(e['mean_tps'] for e in valid):14.2f}"
            mspt = f"{statistics.median(e['mspt'] for e in valid):7.1f}"
        else:
            mean, mspt = f"{'-':>14s}", f"{'-':>7s}"
        note = "" if len(valid) == len(entries) else \
            f"  (* {len(entries) - len(valid)} invalid run(s) left out)"
        print(f"{label:24s} {len(valid):>4d} {mean} {per_run:>28s} {mspt}{note}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
