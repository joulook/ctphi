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
"""A check of the largest clock values of composed graphs, by a search in which clocks count without end.

A composed graph cuts each clock to one more than the largest constant compared with it. That is right if
a state and the same state with cut values have the same moves, to states that again correspond. Then for
every distance h from the start, counted in ticks and steps,

  1. the uncapped states at distance at most h, with their values cut, are the states of the graph at
     distance at most h; and
  2. the moves that leave these uncapped states, with the values of both ends cut, are the moves that leave
     these states of the graph, wherever they lead.

Nothing is claimed of the distance of a target: an uncapped move can lead to distance h + 1 while the cut
target is at a smaller distance."""

KEPT = 20_000


class Difference(Exception):
    """The graph and the search disagree."""


class Result:
    """How far a graph was compared: `distance`, and whether an edge left the states at some distance h while
    its cut target was already within h."""

    def __init__(self):
        self.distance = 0
        self.returned = False


def compare(graph, distance, kept=KEPT):
    """Compares a `composed.Graph` with a valid start with the search up to `distance`, or up to the last
    distance at which at most `kept` uncapped states are found."""
    moves = graph.moves
    clocks = graph.network.clocks

    def cut(state):
        locations, values, events = state
        return locations, tuple(min(value, graph.caps[clock]) for clock, value in zip(clocks, values)), events

    result = Result()
    uncapped = {moves.start}
    layer = [moves.start]
    capped = {moves.start}
    capped_layer = [moves.start]
    images = {moves.start}
    left = set()
    expected = set()
    for h in range(distance + 1):
        if images != capped:
            raise Difference("states at distance %d: %s" % (h, images ^ capped))
        result.distance = h
        following = []
        for state in layer:
            source = cut(state)
            for kind, origin, target in moves.leave(state, None):
                image = cut(target)
                left.add((source, kind, origin, image))
                if target not in uncapped:
                    result.returned = result.returned or image in images
                    following.append(target)
        capped_following = {}
        for state in capped_layer:
            for (kind, target), origins in graph.leaving[state].items():
                expected.update((state, kind, origin, target) for origin in origins or (None,))
                if target not in capped:
                    capped_following[target] = None
        if left != expected:
            raise Difference("moves from distance %d: %s" % (h, left ^ expected))
        layer = list(dict.fromkeys(following))
        if len(uncapped) + len(layer) > kept:
            break
        uncapped.update(layer)
        images.update(map(cut, layer))
        capped_layer = list(capped_following)
        capped.update(capped_layer)
    return result
