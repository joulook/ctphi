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

"""Random discrete timed graphs from fixed seeds, and their text form for the test-only adapter."""

import random

from diff.divergence import INF, Graph

PROPOSITIONS = ("p", "q", "r")

# Intervals, with zero-duration ones repeated so that cycles of only zero-duration edges are common.
INTERVALS = (
    (0, 0), (0, 0), (0, 0), (0, 0),
    (0, 1), (1, 1), (3, 7), (0, INF), (2, INF),
    (0, 2**64), (2**70, INF), (2**63 - 1, 2**63), (2**64, 2**64),
)


def random_case(seed):
    """Returns (graph, avoid, within) drawn from random.Random(seed)."""
    rng = random.Random(seed)
    size = rng.randrange(0, 10)
    labels = [set(rng.sample(PROPOSITIONS, rng.randrange(0, 3))) for _ in range(size)]
    edges = []
    if size:
        for _ in range(rng.randrange(0, 2 * size + 3)):
            lower, upper = rng.choice(INTERVALS)
            edges.append((rng.randrange(size), rng.randrange(size), lower, upper))
    avoid = sorted(rng.sample(PROPOSITIONS + ("s",), rng.randrange(0, 3)))
    within = sorted(q for q in range(size) if rng.random() < 0.6)
    return Graph(labels, edges), avoid, within


def to_text(graph, avoid, within):
    """The input block of the adapter's 'graphs' command for one case."""
    lines = ["graph %d" % graph.size]
    for q, label in enumerate(graph.labels):
        if label:
            lines.append("label %d %s" % (q, " ".join(sorted(label))))
    for source, target, lower, upper in graph.edges:
        lines.append("edge %d %d %d %s" % (source, target, lower, upper))
    if avoid:
        lines.append("avoid " + " ".join(avoid))
    if within:
        lines.append("within " + " ".join(str(q) for q in within))
    lines.append("end")
    return "\n".join(lines) + "\n"
