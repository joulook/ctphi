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

"""The reference for the distance of two events, on graphs whose verdicts were worked out by hand."""

import math
import random
import unittest

from diff import divergence
from diff.divergence import INF, Graph
from distance.product import verdict

IDLE = (1, 1)


def chain(*parts):
    """A graph that is one path: labels, as strings of one-letter names, and between them the
    intervals of the edges. The last state gets a loop of duration 1."""
    labels, intervals = parts[::2], parts[1::2]
    edges = [(q, q + 1, lower, upper) for q, (lower, upper) in enumerate(intervals)]
    last = len(labels) - 1
    return Graph(labels, edges + [(last, last) + IDLE])


# a at 4 and 7, b at 8, and then a and b in turn, 2 and 1 later
CYCLE = Graph(["", "a", "a", "b"], [(0, 1, 4, 4), (1, 2, 3, 3), (2, 3, 1, 1), (3, 2, 2, 2)])
LATE_CYCLE = Graph(CYCLE.labels, [(0, 1, 4, 4), (1, 2, 3, 3), (2, 3, 1, 5), (3, 2, 2, 2)])
SOURCE_THEN_NOTHING = chain("a", (1, 1), "")
TARGET_FIRST = chain("b", (1, 1), "a", (1, 1), "")
# after a: wait for ever, or take b
MAYBE_NEVER = [(0, 1, 1, 1), (1, 2, 1, 1), (2, 3, 1, 1), (3, 3, 1, 1)]


class HandValuesTest(unittest.TestCase):
    """Every expected value was derived by hand from the definition and the rules in `product`."""

    def check(self, graph, l, u, register, *acceptances):
        result = verdict(graph, "a", "b", l, u)
        self.assertEqual(("FAILS" if acceptances else "HOLDS", sorted(acceptances), register),
                         (result.verdict, result.acceptances, result.register))

    def test_second_target_too_late(self):
        self.check(chain("a", (1, 1), "a", (7, 7), "b", (2, 2), "b", (1, 1), ""), 4, 8, 9, "target-too-late")

    def test_no_target_with_a_finite_bound(self):
        self.check(SOURCE_THEN_NOTHING, 0, 5, 6, "target-too-late")

    def test_target_and_source_at_one_time(self):
        self.check(chain("b", (0, 0), "a", (1, 1), ""), 0, 5, 6)

    def test_target_before_its_source(self):
        self.check(TARGET_FIRST, 0, 5, 6, "source-too-late")

    def test_simultaneous_but_zero_not_allowed(self):
        self.check(chain("ab", (1, 1), ""), 1, 5, 6, "simultaneous-occurrences")

    def test_simultaneous_and_zero_is_an_end(self):
        self.check(chain("ab", (1, 1), ""), 0, 5, 6)
        self.check(chain("ab", (1, 1), ""), -5, 0, 6)

    def test_step_longer_than_every_bound(self):
        self.check(chain("a", (10, 10), ""), 0, 5, 6, "target-too-late")

    def test_lower_bound_reached_exactly_without_upper_bound(self):
        self.check(chain("a", (2, 2), "b", (1, 1), ""), 2, math.inf, 3)

    def test_target_may_never_come(self):
        self.check(Graph(["a", "", "b", ""], MAYBE_NEVER + [(1, 1, 1, 1)]), 0, math.inf, 1, "target-missing")

    def test_target_always_comes(self):
        self.check(Graph(["a", "", "b", ""], MAYBE_NEVER), 0, math.inf, 1)

    def test_no_run_whose_time_grows_without_end(self):
        self.check(Graph(["a", "", ""], [(0, 1, 1, 1), (1, 1, 0, 0), (1, 2, 5, 5)]), 0, 3, 4)

    def test_cycle(self):
        self.check(CYCLE, 4, 8, 9)
        self.check(CYCLE, 4, 4, 5)
        self.check(CYCLE, 5, 8, 9, "target-too-early")
        self.check(CYCLE, 0, 3, 4, "target-too-late")

    def test_cycle_with_a_longer_step(self):
        self.check(LATE_CYCLE, 4, 8, 9, "target-too-late")

    def test_negative_bounds(self):
        self.check(CYCLE, -3, -1, 4, "source-before-target")
        self.check(TARGET_FIRST, 1, 5, 6, "target-before-source")
        self.check(TARGET_FIRST, -8, -4, 9, "source-too-early")
        self.check(TARGET_FIRST, -1, -1, 2)
        self.check(TARGET_FIRST, -1, 5, 6)

    def test_source_may_never_come_without_lower_bound(self):
        self.check(chain("b", (1, 1), ""), -math.inf, 0, 1, "source-missing")

    def test_step_around_the_upper_bound(self):
        for (lower, upper), kinds in (((5, 5), []), ((6, 6), ["target-too-late"]),
                                      ((7, 7), ["target-too-late"]), ((0, INF), ["target-too-late"])):
            self.check(chain("a", (lower, upper), "b", (1, 1), ""), 0, 5, 6, *kinds)

    def test_more_sources_than_targets(self):
        self.check(chain("a", (0, 0), "a", (0, 0), "ab", (0, 0), "b", (1, 1), ""), 0, math.inf, 1, "target-missing")
        burst = Graph(["", "a", ""], [(0, 1, 0, 0), (1, 1, 0, 0), (1, 2, 1, 1), (2, 2, 1, 1)])
        self.check(burst, 0, math.inf, 1, "target-missing")

    def test_only_targets(self):
        self.check(chain("", (1, 1), "b", (1, 1), "b"), 0, 0, 1, "source-too-late")

    def test_occurrences_at_one_position_with_different_numbers(self):
        self.check(chain("a", (1, 1), "ab", (1, 1), "b", (1, 1), ""), 1, 1, 2)

    def test_no_events_satisfy_even_the_empty_interval(self):
        self.check(chain("", (1, 1), ""), 3, 1, 1)
        self.check(chain("ab", (1, 1), ""), 3, 1, 1, "simultaneous-occurrences")

    def test_an_event_in_a_dead_end_does_not_count(self):
        for label, l, u, register in (("a", 0, 5, 6), ("a", 3, 1, 1), ("ab", 1, 5, 6)):
            self.check(Graph(["", label, ""], [(0, 1, 1, 1), (0, 2, 1, 1), (2, 2, 1, 1)]), l, u, register)
        self.check(Graph(["", "a", "b", ""], [(0, 1, 1, 1), (1, 2, 1, 1), (0, 3, 1, 1), (3, 3, 1, 1)]), 2, 4, 5)

    def test_start_in_another_state(self):
        result = verdict(CYCLE, "a", "b", 0, 0, initial=3)
        self.assertEqual(["source-too-late"], result.acceptances)

    def test_equal_events_are_refused(self):
        with self.assertRaises(ValueError):
            verdict(CYCLE, "a", "a", 0, 1)


def random_graph(rng):
    size = rng.randint(1, 4)
    labels = [rng.choice(["", "", "a", "a", "b", "b", "ab"]) for _ in range(size)]
    edges = [(rng.randrange(size), rng.randrange(size)) + rng.choice([(0, 0), (0, 1), (1, 1), (2, 3), (1, INF)])
             for _ in range(rng.randint(1, 7))]
    return Graph(labels, edges)


def diverging(graph, allowed):
    """The states from which time can grow without end inside allowed, computed as a greatest fixed
    point: the states of the largest set from each of which an edge that can take time and leads
    into the set is reached."""
    kept = set(allowed)
    while True:
        reach = set()
        grown = True
        while grown:
            grown = {source for source, target, _, upper in graph.edges
                     if source in kept and source not in reach
                     and (target in reach or target in kept and upper != 0)}
            reach |= grown
        if reach == kept:
            return kept
        kept = reach


class RandomGraphsTest(unittest.TestCase):

    def test_exchanged_events(self):
        exchanged = {"source": "target", "target": "source"}
        for seed in range(400):
            rng = random.Random(seed)
            graph = random_graph(rng)
            l, u = rng.choice([-math.inf, -3, -1, 0, 1, 2]), rng.choice([-2, 0, 1, 3, math.inf])
            one, other = verdict(graph, "a", "b", l, u), verdict(graph, "b", "a", -u, -l)
            renamed = ["-".join(exchanged.get(word, word) for word in kind.split("-")) for kind in one.acceptances]
            self.assertEqual((one.verdict, sorted(renamed), one.register), tuple(other), "seed %d" % seed)

    def test_wider_intervals(self):
        for seed in range(400):
            rng = random.Random(seed)
            graph = random_graph(rng)
            l, u = rng.randint(-3, 2), rng.randint(-2, 4)
            if verdict(graph, "a", "b", l, u).verdict == "HOLDS":
                for wider in ((l - 1, u), (l, u + 1), (-math.inf, u), (l, math.inf)):
                    self.assertEqual("HOLDS", verdict(graph, "a", "b", *wider).verdict, "seed %d" % seed)

    def test_divergent_states(self):
        for seed in range(1000):
            graph = random_graph(random.Random(seed))
            states = set(range(graph.size))
            self.assertEqual(diverging(graph, states), divergence.div(graph), "seed %d" % seed)
            for event in "ab":
                allowed = {q for q in states if event not in graph.labels[q]}
                self.assertEqual(diverging(graph, allowed), divergence.div_avoiding(graph, [event]), "seed %d" % seed)


if __name__ == "__main__":
    unittest.main()
