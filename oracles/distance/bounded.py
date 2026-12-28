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

"""Plain searches that check the reference on small random inputs from fixed seeds.

The search over configurations, `reaches`, visits the configurations of a pushdown system from a
start, forwards, up to a height of the stack. For a start of height 1, the height
P * S * (P + 2) + 1 is enough, where P is the number of controls without the target and S the number
of symbols: if the target is reached at all, it is reached without a higher stack. Proof: take a
shortest run to the target and a time t before its last step, when the stack has height H. For each
level i <= H consider the last time up to t at which the height is i; the control p and the top
symbol X at that time; and the control r in which the height first becomes i - 1 after t, or that it
never does. From that time until then the run does not look below level i, so (p, X, r) decides what
is possible there. If two levels i < j had the same triple, the part of the run that belongs to i
could be replaced by the part that belongs to j, moved down, and the run would be shorter. So the
triples of the levels differ; there are P * S * (P + 2) of them, r being one of the P controls, the
target or "never". The last step adds at most 1.

The search over runs, `violating_run`, looks for a run of a graph that violates sd(a, b, l, u) as the
definition says it: a and b occur equally often, and for every i the time of the i-th b minus the time
of the i-th a is in [l, u]. It tries every path of a few steps that ends in a cycle which takes time,
with a few durations per edge, and repeats the cycle a few times. What it finds is a violation; when
it finds nothing, there may still be one with other durations, on a longer path, or one that shows
only after more repetitions of the cycle.

The search `kinds_seen` goes along runs of the same form and collects the kinds of violation, as
`product` names them, that it sees there. Each of them does occur; for the same reasons as above, a
kind that is not seen may occur too.
"""

import itertools
import math
import random

from diff.divergence import INF, Graph

CONTROLS = ("p", "q")
TARGET = "t"
SYMBOLS = ("X", "Y")
ENOUGH = len(CONTROLS) * len(SYMBOLS) * (len(CONTROLS) + 2) + 1


def reaches(rules, control, stack, target, height):
    """Whether a run from the configuration (control, stack) whose stacks have at most height
    symbols reaches the control target. Rules are as in `saturation`."""
    steps = {}
    for source, top, following, word in rules:
        steps.setdefault((source, top), []).append((following, tuple(word)))
    start = (control, tuple(stack))
    seen = {start}
    todo = [start]
    while todo:
        control, stack = todo.pop()
        if control == target:
            return True
        if not stack:
            continue
        for following, word in steps.get((control, stack[0]), ()):
            after = (following, word + stack[1:])
            if len(after[1]) <= height and after not in seen:
                seen.add(after)
                todo.append(after)
    return False


def random_system(seed):
    """At most six rules over two controls besides the target and two symbols."""
    rng = random.Random(seed)
    return [(rng.choice(CONTROLS), rng.choice(SYMBOLS), rng.choice(CONTROLS + CONTROLS + (TARGET,)),
             tuple(rng.choice(SYMBOLS) for _ in range(rng.randrange(3))))
            for _ in range(rng.randint(1, 6))]


def _durations(lower, upper):
    """The durations tried for an edge: the ends of its interval and the one after the lower end."""
    if upper == INF:
        return (lower, lower + 1, lower + 5)
    return sorted({lower, min(lower + 1, upper), upper})


def _violates(graph, a, b, l, u, path, loop, repeats):
    """Whether the run along path, a list of (state, time), whose part after the index loop is
    repeated for ever, is seen to violate sd(a, b, l, u) when that part is run repeats times."""
    period = path[-1][1] - path[loop][1]
    times = {}
    in_loop = {}
    for event in (a, b):
        positions = [(i, time) for i, (state, time) in enumerate(path) if event in graph.labels[state]]
        repeated = [time for i, time in positions if i > loop]
        in_loop[event] = len(repeated)
        times[event] = [time for _, time in positions]
        times[event] += [time + n * period for n in range(1, repeats) for time in repeated]
    if any(not l <= second - first <= u for first, second in zip(times[a], times[b])):
        return True
    if in_loop[a] and in_loop[b]:
        return False    # both occur infinitely often
    return bool(in_loop[a] or in_loop[b]) or len(times[a]) != len(times[b])


def _kinds_on(graph, a, b, l, u, path, loop, repeats):
    """The kinds of violation of sd(a, b, l, u) that are seen on the run along path, as in
    `_violates`. Every occurrence whose partner has not come before is taken as the selected one."""
    period = path[-1][1] - path[loop][1]
    run = path + [(state, time + n * period) for n in range(1, repeats) for state, time in path[loop + 1:]]
    # for each event, how often it has occurred up to and with each position
    counts = {event: list(itertools.accumulate(int(event in graph.labels[state]) for state, _ in run))
              for event in (a, b)}
    kinds = set()
    for selected, partner, lower, upper, name, other in ((a, b, max(l, 0), u, "source", "target"),
                                                         (b, a, max(-u, 0), -l, "target", "source")):
        partner_ends = not any(partner in graph.labels[state] for state, _ in path[loop + 1:])
        for start, (state, begin) in enumerate(run):
            number = counts[selected][start]
            if selected not in graph.labels[state] or counts[partner][start] > number:
                continue
            if counts[partner][start] == number:
                if partner in graph.labels[state] and not lower <= 0 <= upper:
                    kinds.add("simultaneous-occurrences")
                continue
            if lower > upper:
                kinds.add("%s-before-%s" % (name, other))
                continue
            for position in range(start + 1, len(run)):
                elapsed = run[position][1] - begin
                if elapsed > upper:
                    kinds.add(other + "-too-late")
                if counts[partner][position] >= number:
                    if elapsed < lower:
                        kinds.add(other + "-too-early")
                    break
            if upper == math.inf and partner_ends and counts[partner][-1] < number:
                kinds.add(other + "-missing")
    return kinds


def _repeated_paths(graph, steps, initial):
    """The paths of at most steps edges, lists of (state, time), that end in a cycle which takes time,
    each with the index at which the cycle starts."""
    leaving = {}
    for source, target, lower, upper in graph.edges:
        for duration in _durations(lower, upper):
            leaving.setdefault(source, set()).add((target, duration))
    todo = [[(initial, 0)]]
    while todo:
        path = todo.pop()
        state, time = path[-1]
        for loop, (earlier, start) in enumerate(path[:-1]):
            if earlier == state and time > start:
                yield path, loop
        if len(path) <= steps:
            todo += [path + [(target, time + duration)] for target, duration in sorted(leaving.get(state, ()))]


def violating_run(graph, a, b, l, u, steps=6, repeats=4, initial=0):
    """A run that violates sd(a, b, l, u), as (path, index at which the repeated part starts), or
    None if none was seen on the paths of at most steps edges."""
    for path, loop in _repeated_paths(graph, steps, initial):
        if _violates(graph, a, b, l, u, path, loop, repeats):
            return path, loop
    return None


def kinds_seen(graph, a, b, l, u, steps=4, repeats=5, initial=0):
    """The kinds of violation of sd(a, b, l, u) that were seen on the paths of at most steps edges."""
    kinds = set()
    for path, loop in _repeated_paths(graph, steps, initial):
        kinds |= _kinds_on(graph, a, b, l, u, path, loop, repeats)
    return kinds


def random_question(seed):
    """A graph of at most four states with events a and b, and bounds from -3 to 4 or infinite."""
    rng = random.Random(seed)
    size = rng.randint(1, 4)
    labels = [rng.choice(("", "", "a", "a", "b", "b", "ab")) for _ in range(size)]
    pairs = [(q, rng.randrange(size)) for q in range(size) if rng.random() < 0.9]
    pairs += [(rng.randrange(size), rng.randrange(size)) for _ in range(rng.randrange(3))]
    edges = []
    for source, target in pairs:
        lower = rng.choice((0, 0, 1, 1, 2, 3))
        edges.append((source, target, lower, rng.choice((lower, lower, lower + 1, lower + 3, INF))))
    l = rng.choice((-math.inf, -3, -2, -1, 0, 0, 1, 2, 3, 4))
    u = rng.choice((math.inf, -3, -2, -1, 0, 1, 2, 3, 4, 4))
    if l > u and rng.random() < 0.8:
        l, u = u, l    # few empty intervals: most graphs violate them at once
    return Graph(labels, edges), l, u
