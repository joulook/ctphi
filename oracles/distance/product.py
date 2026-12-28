# Copyright 2026 The ctphi Authors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""The verdict of sd(a, b, l, u) on a discrete timed graph, for small graphs and small bounds.

sd(a, b, l, u) holds if on every run whose time grows without end, a and b occur equally often and,
for every i, the time of the i-th b minus the time of the i-th a lies in [l, u]. It fails if and
only if a run can reach one of the violations below in a state from which time can still grow
without end. A pushdown system goes along all runs and looks for them.

Lag. Its stack holds how many more a than b have occurred, up to and with the current position: over
the bottom Z as many A, or as many B if b leads. At a position it may select the event that occurs
there and whose number is not yet reached by the other event: an a with an A on top, a b with a B on
top. From then on it reads only the other event, which takes one symbol off per occurrence; the one
that uncovers Z is the partner of the selected event. A register holds the time since the selection.

Intervals. For a selected a, the b must follow within [max(l, 0), u]; for a selected b, the a must
follow within [max(-u, 0), -l]. An interval whose lower end is above its upper end is empty.

Register. E is the largest finite end of the intervals that are not empty, at least 0. Only
comparisons with ends matter, so all times above E are taken together as E + 1: the register stops
there, and a step of a duration in [lower, upper] adds a number between the two, each at most E + 1.

Violations, for a selected a (source) and its partner b (target); the same with the names exchanged
for a selected b:
- simultaneous-occurrences: a and b occur at one position with the same number, and 0 is not in the
  interval of a selected a;
- source-before-target: an a is selected and its interval is empty;
- target-too-late: the register is above the upper end, before the b of the position is read;
- target-missing: the upper end is infinite, the partner has not come, and time can grow without end
  from here without another b;
- target-too-early: the partner comes, and the register is below the lower end.

Divergence comes from `diff.divergence`; the reachability of each violation from `saturation`.
"""

import math
from collections import namedtuple

from diff import divergence
from distance.saturation import PushdownSystem

BOTTOM = "Z"
SYMBOLS = (BOTTOM, "A", "B")

SCAN = "scan"
WATCH = "watch"
FOUND = "found"
VIOLATED = "violated"

HOLDS = "HOLDS"
FAILS = "FAILS"

# A direction of selection: the selected event and its partner, the symbol on the stack while the
# partner is missing, the interval for the partner, and the names used in the violations.
Side = namedtuple("Side", "selected partner symbol lower upper name other")

# A pushdown system with its start, and the number E + 1 at which the register stops.
Product = namedtuple("Product", "system control stack register")

# The verdict, the violations that can be reached, sorted, and the number E + 1.
Result = namedtuple("Result", "verdict acceptances register")


def _sides(a, b, l, u):
    return (Side(a, b, "A", max(l, 0), u, "source", "target"),
            Side(b, a, "B", max(-u, 0), -l, "target", "source"))


def _register(sides):
    ends = [0]
    for side in sides:
        if side.lower <= side.upper:
            ends += [end for end in (side.lower, side.upper) if end != math.inf]
    return max(ends) + 1


def _counted(top, change):
    """What replaces the top symbol when the lag changes by change."""
    if change == 0:
        return (top,)
    more, fewer = ("A", "B") if change > 0 else ("B", "A")
    return () if top == fewer else (more, top)


def product(graph, a, b, l, u, initial=0):
    """The pushdown system for sd(a, b, l, u) on a `divergence.Graph`. The bounds are integers, or
    -math.inf for l and math.inf for u. The control (VIOLATED, kind) means a violation."""
    if a == b:
        raise ValueError("the two events must differ")
    sides = _sides(a, b, l, u)
    register = _register(sides)
    diverging = divergence.div(graph)
    rules = {}    # used as an ordered set

    def rule(control, top, following, word):
        rules[control, top, following, word] = None

    def violated(control, top, kind):
        rule(control, top, (VIOLATED, kind), (top,))

    def change(state):
        return (a in graph.labels[state]) - (b in graph.labels[state])

    for source, target, _, _ in graph.edges:
        for top in SYMBOLS:
            rule((SCAN, source), top, (SCAN, target), _counted(top, change(target)))

    zero_allowed = sides[0].lower <= 0 <= sides[0].upper
    for state, label in enumerate(graph.labels):
        if a in label and b in label and not zero_allowed and state in diverging:
            violated((SCAN, state), BOTTOM, "simultaneous-occurrences")

    for side in sides:
        empty = side.lower > side.upper
        forever = divergence.div_avoiding(graph, [side.partner]) if side.upper == math.inf else ()
        for state, label in enumerate(graph.labels):
            if side.selected not in label:
                continue
            if not empty:
                rule((SCAN, state), side.symbol, (WATCH, side.name, state, 0), (side.symbol,))
                if state in forever:
                    violated((SCAN, state), side.symbol, side.other + "-missing")
            elif state in diverging:
                violated((SCAN, state), side.symbol, "%s-before-%s" % (side.name, side.other))
        if empty:
            continue
        for source, target, lower, upper in graph.edges:
            effects = range(min(lower, register),
                            (register if upper == divergence.INF else min(upper, register)) + 1)
            for before in range(register + 1):
                for effect in effects:
                    time = min(before + effect, register)
                    control = (WATCH, side.name, source, before)
                    if time > side.upper and target in diverging:
                        violated(control, side.symbol, side.other + "-too-late")
                    if target in forever:
                        violated(control, side.symbol, side.other + "-missing")
                    if side.partner in graph.labels[target]:
                        rule(control, side.symbol, (FOUND, side.name, target, time), ())
                    else:
                        rule(control, side.symbol, (WATCH, side.name, target, time), (side.symbol,))
        for state, label in enumerate(graph.labels):
            if side.partner not in label:
                continue
            for time in range(register + 1):
                control = (FOUND, side.name, state, time)
                rule(control, side.symbol, (WATCH, side.name, state, time), (side.symbol,))
                if time < side.lower and state in diverging:
                    violated(control, BOTTOM, side.other + "-too-early")

    start = _counted(BOTTOM, change(initial))
    return Product(PushdownSystem(SYMBOLS, rules), (SCAN, initial), start, register)


def verdict(graph, a, b, l, u, initial=0):
    """The Result for sd(a, b, l, u) on a `divergence.Graph` that starts in the state initial."""
    built = product(graph, a, b, l, u, initial)
    kinds = {following[1] for _, _, following, _ in built.system.rules if following[0] == VIOLATED}
    reached = sorted(kind for kind in kinds
                     if built.system.reaching((VIOLATED, kind)).accepts(built.control, built.stack))
    return Result(FAILS if reached else HOLDS, reached, built.register)
