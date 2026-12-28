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

"""The reference for the distance of two events against a search for runs that violate the definition."""

import math
import unittest

from diff.divergence import Graph
from distance.bounded import kinds_seen, random_question, violating_run
from distance.product import verdict

SEEDS = range(500)

KINDS = {"simultaneous-occurrences"} | {
    kind % names for names in (("target",), ("source",)) for kind in ("%s-too-early", "%s-too-late", "%s-missing")
} | {"source-before-target", "target-before-source"}


class SearchTest(unittest.TestCase):
    """The search itself, on graphs with one run: a and b at the given times, and then nothing."""

    def check(self, expected, labels, durations, l, u):
        edges = [(q, q + 1, d, d) for q, d in enumerate(durations)]
        last = len(labels) - 1
        graph = Graph(labels, edges + [(last, last, 1, 1)])
        self.assertEqual(expected, violating_run(graph, "a", "b", l, u) is not None)

    def test_distances(self):
        self.check(False, ["a", "b", ""], [2, 1], 2, 2)
        self.check(True, ["a", "b", ""], [2, 1], 3, 4)
        self.check(True, ["a", "b", ""], [2, 1], 0, 1)
        self.check(False, ["b", "a", ""], [2, 1], -2, 0)
        self.check(True, ["b", "a", ""], [2, 1], -1, 0)

    def test_numbers_of_occurrences(self):
        self.check(True, ["a", ""], [1], -math.inf, math.inf)
        self.check(True, ["", "b", ""], [1, 1], -math.inf, math.inf)
        self.check(True, ["", "a"], [1], -math.inf, math.inf)
        self.check(False, ["ab", "ab"], [1], 0, 0)
        self.check(False, ["", ""], [1], 1, 0)

    def test_a_cycle_without_time_is_no_run(self):
        self.assertIsNone(violating_run(Graph(["a"], [(0, 0, 0, 0)]), "a", "b", 0, 0))

    def test_the_run_found_is_returned(self):
        graph = Graph(["a", ""], [(0, 1, 2, 2), (1, 1, 1, 1)])
        self.assertEqual(([(0, 0), (1, 2), (1, 3)], 1), violating_run(graph, "a", "b", 0, 5))

    def test_kinds(self):
        def check(expected, labels, durations, l, u):
            last = len(labels) - 1
            edges = [(q, q + 1, d, d) for q, d in enumerate(durations)] + [(last, last, 1, 1)]
            self.assertEqual(set(expected), kinds_seen(Graph(labels, edges), "a", "b", l, u))

        check([], ["a", "b", ""], [2, 1], 2, 2)
        check(["target-too-early"], ["a", "b", ""], [2, 1], 3, 4)
        check(["target-too-late"], ["a", "b", ""], [2, 1], 0, 1)
        check(["source-too-early"], ["b", "a", ""], [2, 1], -4, -3)
        check(["source-too-late"], ["b", "a", ""], [2, 1], -1, 0)
        check(["source-before-target"], ["a", "b", ""], [2, 1], -2, -1)
        check(["target-before-source"], ["b", "a", ""], [2, 1], 1, 2)
        check(["simultaneous-occurrences"], ["ab", ""], [1], 1, 2)
        check(["target-too-late"], ["a", ""], [1], 0, 3)
        check(["target-missing"], ["a", ""], [1], 0, math.inf)
        check(["source-missing"], ["b", ""], [1], -math.inf, 0)


class RandomQuestionsTest(unittest.TestCase):

    def test_verdicts_agree_with_the_search(self):
        """A run that is found proves the verdict FAILS. The converse is no theorem, since the search
        tries few durations, short paths and few repetitions of the cycle; that it finds a run
        whenever the verdict is FAILS is a property of these seeds, and guards against verdicts that
        fail without a reason."""
        verdicts = {"HOLDS": 0, "FAILS": 0}
        kinds = set()
        for seed in SEEDS:
            graph, l, u = random_question(seed)
            result = verdict(graph, "a", "b", l, u)
            found = violating_run(graph, "a", "b", l, u)
            self.assertEqual("HOLDS" if found is None else "FAILS", result.verdict, "seed %d: %s" % (seed, found))
            verdicts[result.verdict] += 1
            kinds.update(result.acceptances)
        self.assertGreater(min(verdicts.values()), 100)
        self.assertEqual(KINDS, kinds)

    def test_kinds_agree_with_the_kinds_seen(self):
        """A kind that is seen on a run must be listed. That every listed kind is also seen is again
        a property of these seeds; a few of them need paths of 5 edges."""
        for seed in SEEDS:
            graph, l, u = random_question(seed)
            listed = set(verdict(graph, "a", "b", l, u).acceptances)
            seen = kinds_seen(graph, "a", "b", l, u, steps=4)
            self.assertLessEqual(seen, listed, "seed %d" % seed)
            if seen != listed:
                self.assertEqual(listed, kinds_seen(graph, "a", "b", l, u, steps=5), "seed %d" % seed)


if __name__ == "__main__":
    unittest.main()
