#!/usr/bin/env python3
"""Require the server's REAL tick cadence under the known load: 20 TPS held.

The 20-TPS law (owner directive 2026-12-21, docs/ARCHITECTURE.md 4.6): the
cimtest_heavy probe measures the period between consecutive server-tick
event entries while armed ("load cadence" marker). The mean period is the
server's true inter-tick schedule cost on both stacks (real NeoForge 1.21.1
and the c-imagine layer) — if it exceeds the 50 ms schedule plus the standing
2 ms budget, the server is no longer running 20 TPS under the known 10 ms
load. The worst single period is receipted, not budgeted (GC pauses are
evidence, never a gate).

Missing, malformed, duplicated or inconsistent evidence fails — a contract
that cannot fail loudly is not a contract (the 14-dx lesson).
"""
import math
from pathlib import Path
import re
import sys


ARM = '[cimtest_heavy] load armed:'
DONE = '[cimtest_heavy] load done:'
CADENCE = '[cimtest_heavy] load cadence:'
TICKS = 600
GAPS = 599
BUDGET_MS = 52.0


def measure(text):
    armed = False
    completed = False
    cadence = None
    for line in text.splitlines():
        if ARM in line:
            match = re.fullmatch(r' msPerTick=(\d+) ticks=(\d+)\s*', line.split(ARM, 1)[1])
            if armed or not match or tuple(map(int, match.groups())) != (10, 600):
                raise ValueError('expected one 10ms/600tick arm')
            armed = True
        if DONE in line:
            match = re.fullmatch(
                r' ticks=(\d+) overMsTotal=(\d+) avgOverMsPerTick=(\S+)\s*',
                line.split(DONE, 1)[1])
            if not armed or completed or not match or int(match[1]) != 600:
                raise ValueError('expected one completed 600tick load after its arm')
            average = float(match[3])
            if not math.isfinite(average) or average < 0:
                raise ValueError('invalid tick overshoot')
            if abs(int(match[2]) / 600 - average) > 0.007:
                raise ValueError('inconsistent total and average tick overshoot')
            completed = True
        if CADENCE in line:
            match = re.fullmatch(
                r' ticks=(\d+) gaps=(\d+) periodTotalMs=(\d+)'
                r' avgPeriodMsPerTick=(\S+) maxPeriodMs=(\S+)\s*',
                line.split(CADENCE, 1)[1])
            if not completed or cadence is not None or not match:
                raise ValueError('expected one cadence line after the completed load')
            if tuple(map(int, match.groups()[:2])) != (TICKS, GAPS):
                raise ValueError(f'expected one {TICKS}tick/{GAPS}gap cadence')
            average, worst = float(match[4]), float(match[5])
            if not math.isfinite(average) or average < 0:
                raise ValueError('invalid tick period')
            if not math.isfinite(worst) or worst < 0:
                raise ValueError('invalid worst tick period')
            if abs(int(match[3]) / GAPS - average) > 0.007:
                raise ValueError('inconsistent period total and average')
            cadence = (average, worst)
    if not completed:
        raise ValueError('missing heavy-load completion measurement')
    if cadence is None:
        raise ValueError('missing tick-cadence measurement')
    return cadence


def main():
    try:
        average, worst = measure(Path(sys.argv[1]).read_text())
        ok = average <= BUDGET_MS
        print(f'tick-cadence avgPeriodMsPerTick={average} maxPeriodMs={worst}'
              f' (limit{BUDGET_MS}): {"PASS" if ok else "FAIL"}')
        return 0 if ok else 1
    except (ValueError, OSError, IndexError) as error:
        print(f'tick-cadence budget FAIL: {error}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    sys.exit(main())
