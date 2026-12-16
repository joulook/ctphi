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

"""Reachability, strongly connected components and divergence of a discrete timed graph.

Written from the definitions, for small graphs, without regard to running time:

- A graph has states 0..n-1, a set of propositions per state, and edges (source, target, lower,
  upper) with naturals lower <= upper, or upper = INF.
- An edge admits a positive duration if its upper endpoint is at least 1 or infinite.
- Two states are in the same strongly connected component if each reaches the other.
- A state diverges in a set G of allowed states if some infinite path from it stays in G and takes
  infinitely many edges that admit a positive duration. Such a path exists if and only if the state
  reaches, inside G, the source u of a positive edge (u, v) inside G whose target v reaches u inside
  G: the path can then repeat the cycle through (u, v) forever. Conversely, an infinite path in a
  finite graph takes some edge infinitely often, which then lies on a cycle.
- div uses all states; div_avoiding the states whose label contains none of the given
  propositions; div_in(Y) is div_avoiding with a fresh proposition that labels exactly the states
  outside Y.
"""

INF = "inf"


class Graph:
    """A graph as plain lists: labels[q] is a set of names, edges a list of 4-tuples."""

    def __init__(self, labels, edges):
        self.labels = [frozenset(label) for label in labels]
        self.edges = list(edges)

    @property
    def size(self):
        return len(self.labels)


def positive(edge):
    """True if the edge admits a positive duration."""
    upper = edge[3]
    return upper == INF or upper >= 1


def reachable(graph, starts, allowed=None):
    """The states reachable from starts by paths whose states are all allowed (None: all)."""
    def ok(q):
        return allowed is None or q in allowed

    seen = {q for q in starts if ok(q)}
    frontier = list(seen)
    while frontier:
        q = frontier.pop()
        for source, target, _, _ in graph.edges:
            if source == q and ok(target) and target not in seen:
                seen.add(target)
                frontier.append(target)
    return seen


def components(graph):
    """The strongly connected components, as a set of frozensets, by mutual reachability."""
    reach = [reachable(graph, [q]) for q in range(graph.size)]
    return {frozenset(r for r in reach[q] if q in reach[r]) for q in range(graph.size)}


def _div_within(graph, allowed):
    cycle_sources = set()
    for edge in graph.edges:
        source, target = edge[0], edge[1]
        if source in allowed and target in allowed and positive(edge):
            if source in reachable(graph, [target], allowed):
                cycle_sources.add(source)
    return {q for q in allowed if reachable(graph, [q], allowed) & cycle_sources}


def div(graph):
    """The divergent states."""
    return _div_within(graph, set(range(graph.size)))


def div_avoiding(graph, propositions):
    """The states that diverge while never visiting a state labeled with one of propositions."""
    avoided = set(propositions)
    return _div_within(graph, {q for q in range(graph.size) if not graph.labels[q] & avoided})


def div_in(graph, states):
    """The states that diverge while staying in states, by a fresh proposition outside them."""
    fresh = object()
    labels = [graph.labels[q] if q in states else graph.labels[q] | {fresh} for q in range(graph.size)]
    return div_avoiding(Graph(labels, graph.edges), [fresh])
