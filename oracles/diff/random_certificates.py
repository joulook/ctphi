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

"""Random small graphs, constraints and certificates for them, from fixed seeds.

A case is a graph, one constraint and a path of the graph that is closed to a loop. Its certificate cuts the
path into parts, writes each part as a random tree of `cat` and `pow` nodes, and has a random kind and random
marks. Often they are chosen among those that `certificate.judge` confirms, if there are some; otherwise first
a reason and then a kind and marks that are rejected for it, so that rare reasons occur too. Every second
certificate is then changed in one place."""

import hashlib
import random

from diff import certificate as checker

EVENTS = ("a", "b")
INTERVALS = ((0, 0), (0, 0), (0, 1), (1, 1), (1, 3), (2, 2), (0, None), (1, None), (2**70, 2**70 + 1))
COMPARISONS = ("<", "<=", "==", ">=", ">")
# Kinds and reasons that few runs show, which are chosen more often where they can be.
RARE = frozenset({"target-too-early", "source-too-early", "left-fails-before-target", "target-condition-fails",
                  "target-outside-window", "candidate-inside-window",
                  "the target condition holds at the decided position",
                  "the left condition holds at the decided position",
                  "the event still occurs after the decided position",
                  "the matching occurrence comes before the decided position is reached",
                  "the two occurrences at the trigger position have different numbers"})


class Case:
    """The bytes of the three files of a case, and whether its certificate was changed."""

    def __init__(self, model, properties, data, changed):
        self.model = model
        self.properties = properties
        self.data = data
        self.changed = changed


def graph_text(rng):
    size = rng.randrange(1, 6)
    lines = ["dtg model {", "  events a, b;", "  props p;"]
    for state in range(size):
        labels = [label for label in ("a", "b", "p") if rng.random() < 0.4]
        lines.append("  state q%d {%s};" % (state, ", ".join(labels)))
    edges = [(source, rng.randrange(size)) for source in range(size) for _ in range(rng.randrange(1, 3))]
    rng.shuffle(edges)
    for source, target in edges:
        lower, upper = rng.choice(INTERVALS)
        lines.append("  edge q%d -> q%d [%d,%s;" % (source, target, lower, "inf)" if upper is None else "%d]" % upper))
    return "\n".join(lines + ["  init q0;", "}"]) + "\n"


def _formula(rng, atoms, depth=2):
    if depth == 0 or rng.random() < 0.5:
        return atoms()
    if rng.random() < 0.3:
        return "!(%s)" % _formula(rng, atoms, depth - 1)
    return "(%s) %s (%s)" % (_formula(rng, atoms, depth - 1), rng.choice(("&&", "||")), _formula(rng, atoms, depth - 1))


def constraint_text(rng):
    if rng.random() < 0.4:
        lower, upper = rng.randrange(-4, 5), rng.randrange(-4, 5)
        if rng.random() < 0.8 and lower > upper:
            lower, upper = upper, lower
        if rng.random() < 0.4:
            # Bounds that a match soon after the other occurrence violates.
            lower = rng.randrange(1, 7)
            lower, upper = rng.choice(((lower, lower + 2), (-lower - 2, -lower)))
        return "sd(%s, %s, %s, %s)" % (*rng.sample(EVENTS, 2), "-inf" if rng.random() < 0.15 else lower,
                                       "inf" if rng.random() < 0.15 else upper)
    e, f = rng.sample(EVENTS, 2)

    def state_atom():
        if rng.random() < 0.5:
            return rng.choice(("a", "b", "p", "true", "false"))
        left, right = rng.sample(EVENTS, 2)
        return "#%s %s #%s" % (left, rng.choice(COMPARISONS), right)

    def left_atom():
        return "#%s %s $x" % (f, rng.choice(COMPARISONS)) if rng.random() < 0.5 else rng.choice(("a", "b", "p", "true"))

    trigger = rng.choice((e, f, "true", None)) or _formula(rng, state_atom)
    skip = "false" if rng.random() < 0.6 else _formula(rng, state_atom)
    low, high = rng.randrange(0, 4), rng.randrange(0, 5)
    word = rng.choice(("clauseI", "clauseR", "clauseR", "clauseR", "clauseS", "clauseS"))
    if word == "clauseI":
        return "clauseI(%s, %s; %s)" % (e, f, _formula(rng, state_atom))
    if word == "clauseR":
        left = "true" if rng.random() < 0.5 else _formula(rng, left_atom)
        target = _formula(rng, lambda: rng.choice(("a", "b", "p", "true")), 1)
        window = rng.choice(("empty", "[%d, inf)" % low, "(%d, inf)" % low, "[%d, %d]" % (low, high), "[%d, %d)" % (
            low, high), "(%d, %d]" % (low, high), "(%d, %d)" % (low, high)))
        return "clauseR(%s, %s; trigger %s; skip %s; left %s; within %s; target %s)" % (
            e, f, trigger, skip, left, window, target)
    window = rng.choice(("(%d, inf)" % low, "[%d, inf)" % low, "[0, %d]" % high, "[0, %d)" % high))
    return "clauseS(%s, %s; trigger %s; skip %s; within %s)" % (e, f, trigger, skip, window)


def random_path(rng, graph):
    """Steps (state, edge, duration) from the initial state and the number of the first step of a loop that
    ends at the end of the path and takes time, or None if none was found."""
    for _ in range(60):
        states, steps = [graph.initial], []
        for _ in range(rng.randrange(1, 9)):
            edge = rng.randrange(len(graph.edges[states[-1]]))
            target, lower, upper = graph.edges[states[-1]][edge]
            duration = rng.randrange(lower, (lower + 3 if upper is None else upper) + 1)
            steps.append((states[-1], edge + 1, duration))
            states.append(target)
        starts = [i for i in range(len(steps)) if states[i] == states[-1] and any(step[2] for step in steps[i:])]
        if starts:
            return steps, states, rng.choice(starts)
    return None


class Writer:
    """Collects the nodes of a certificate."""

    def __init__(self, rng, graph):
        self.rng = rng
        self.graph = graph
        self.nodes = []

    def add(self, *node):
        if node in self.nodes and self.rng.random() < 0.7:
            return self.nodes.index(node) + 1
        self.nodes.append(node)
        return len(self.nodes)

    def group(self, steps, repeated=False):
        """A node for some steps, in which closed pieces may be repeated."""
        end = self.graph.edges[steps[-1][0]][steps[-1][1] - 1][0]
        if steps[0][0] == end and not repeated and self.rng.random() < 0.5:
            return self.add("pow", self.group(steps, True), self.rng.randrange(1, 4))
        if len(steps) == 1:
            return self.add("step", *steps[0])
        cut = self.rng.randrange(1, len(steps))
        return self.add("cat", self.group(steps[:cut]), self.group(steps[cut:]))


def certificate_of(rng, graph, constraint):
    """A certificate for a random path; None if no loop was found, and often if no marks show a violation."""
    path = random_path(rng, graph)
    if path is None:
        return None
    steps, states, start = path
    cuts = sorted({0, start, len(steps)} | {i for i in range(len(steps)) if rng.random() < 0.6})
    writer = Writer(rng, graph)
    result = checker.Certificate()
    result.start = graph.initial
    result.parts = [writer.group(steps[i:j]) for i, j in zip(cuts, cuts[1:])]
    result.nodes = writer.nodes
    result.loop = cuts.index(start)
    if rng.random() < 0.4:
        # The loop once more before it, so that the decided position can be in it.
        result.parts += result.parts[result.loop:]
        result.loop += len(cuts) - 1 - result.loop
    run, boundaries = checker.expand(result, graph)
    marks = [(k, w) for w in range(result.loop + 1) for k in range(w + 1)]
    confirmed, rejected = {}, {}
    for kind in constraint.kinds():
        for k, w in marks:
            outcome = checker.judge(kind, constraint, run, boundaries[k], boundaries[w])
            if outcome == checker.CONFIRMED:
                confirmed.setdefault(kind, []).append((kind, k, w))
            else:
                rejected.setdefault(outcome, []).append((kind, k, w))
    if not confirmed and rng.random() < 0.6:
        return None
    choices = confirmed if confirmed and (not rejected or rng.random() < 0.7) else rejected
    names = sorted(choices)
    chosen, = rng.choices(names, [8 if name in RARE else 1 for name in names])
    result.kind, result.trigger, result.decided = rng.choice(choices[chosen])
    return result


def text(certificate, model, properties):
    lines = ["ctphi-certificate-1", "tool random", "model " + hashlib.sha256(model).hexdigest(),
             "property " + hashlib.sha256(properties).hexdigest(), "check c", "job c.1", "witness " + certificate.kind,
             "start " + certificate.start]
    for number, node in enumerate(certificate.nodes, 1):
        lines.append(" ".join(["node", str(number)] + [str(value) for value in node]))
    lines += ["part %d" % part for part in certificate.parts]
    lines += ["trigger %d" % certificate.trigger, "decided %d" % certificate.decided, "loop %d" % certificate.loop, "end"]
    return "\n".join(lines) + "\n"


def change(rng, data):
    """The text with one value after the line of the job changed, or one line dropped or doubled."""
    lines = data.split("\n")
    index = rng.randrange(6, len(lines) - 2)
    words = lines[index].split(" ")
    if rng.random() < 0.05:
        lines[index:index + 1] = rng.choice(([], [lines[index]] * 2))
    elif words[0] == "witness":
        words[1] = rng.choice(sorted(checker.KINDS))
        lines[index] = " ".join(words)
    else:
        place = rng.randrange(3, len(words)) if words[0] == "node" and rng.random() < 0.95 else 1
        if words[place].isdigit():
            words[place] = str(max(0, int(words[place]) + rng.choice((-1, 1, 1, 2))))
        else:
            words[place] = "q%d" % rng.randrange(0, 7)
        lines[index] = " ".join(words)
    return "\n".join(lines)


def case(seed):
    """The Case of a seed."""
    rng = random.Random(seed)
    while True:
        model = graph_text(rng).encode()
        properties = ("check c { %s; }\n" % constraint_text(rng)).encode()
        graph, constraint = checker.look_up("c", [model], properties)
        certificate = certificate_of(rng, graph, constraint)
        if certificate is not None:
            break
    data = text(certificate, model, properties)
    changed = seed % 2 == 1
    return Case(model, properties, (change(rng, data) if changed else data).encode(), changed)
