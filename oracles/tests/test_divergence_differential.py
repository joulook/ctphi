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

"""Divergence, components and reachability: the Java library against the reference in diff/."""

import json
import unittest

from diff import divergence, testkit
from diff.divergence import INF, Graph
from diff.random_graphs import random_case, to_text

SEEDS = range(1000)


def canonical(value):
    """The canonical JSON text of a value: keys sorted, no spaces."""
    return json.dumps(value, sort_keys=True, separators=(",", ":"))


class ReferenceTest(unittest.TestCase):
    """The reference implementation on graphs worked out by hand."""

    def test_zero_duration_self_loop_does_not_diverge(self):
        self.assertEqual(divergence.div(Graph([set()], [(0, 0, 0, 0)])), set())

    def test_self_loop_of_up_to_one_unit_diverges(self):
        self.assertEqual(divergence.div(Graph([set()], [(0, 0, 0, 1)])), {0})

    def test_positive_edge_into_a_dead_end_does_not_diverge(self):
        self.assertEqual(divergence.div(Graph([set(), set()], [(0, 1, 1, 1)])), set())

    def test_zero_duration_loop_before_a_dead_end_does_not_diverge(self):
        graph = Graph([{"a"}, set(), set()], [(0, 1, 1, 1), (1, 1, 0, 0), (1, 2, 5, 5)])
        self.assertEqual(divergence.div(graph), set())

    def test_divergence_through_avoided_states_is_lost(self):
        graph = Graph([set(), {"psi"}], [(0, 0, 0, 0), (0, 1, 1, 1), (1, 1, 1, 1)])
        self.assertEqual(divergence.div(graph), {0, 1})
        self.assertEqual(divergence.div_avoiding(graph, ["psi"]), set())
        self.assertEqual(divergence.div_in(graph, {0}), set())
        self.assertEqual(divergence.div_in(graph, {1}), {1})

    def test_unbounded_edge_is_positive(self):
        self.assertEqual(divergence.div(Graph([set()], [(0, 0, 0, INF)])), {0})

    def test_components_by_mutual_reachability(self):
        graph = Graph([set()] * 4, [(0, 1, 0, 0), (1, 0, 0, 0), (1, 2, 0, 0), (3, 3, 0, 0)])
        self.assertEqual(divergence.components(graph), {frozenset({0, 1}), frozenset({2}), frozenset({3})})


@unittest.skipUnless(testkit.available(), "the Java adapter is run by './gradlew diffTest' only")
class DivergenceDifferentialTest(unittest.TestCase):
    """Runs the adapter on random graphs from fixed seeds and compares with the reference."""

    def test_random_graphs_agree_with_the_reference(self):
        cases = [random_case(seed) for seed in SEEDS]
        lines = testkit.run("graphs", "".join(to_text(*case) for case in cases))
        self.assertEqual(len(lines), len(cases))
        for seed, (graph, avoid, within), line in zip(SEEDS, cases, lines):
            with self.subTest(seed=seed):
                actual = json.loads(line)
                self.assertEqual(line, canonical(actual), "not canonical JSON")
                expected = {
                    "div": sorted(divergence.div(graph)),
                    "divAvoiding": sorted(divergence.div_avoiding(graph, avoid)),
                    "divIn": sorted(divergence.div_in(graph, set(within))),
                    "reach": sorted(divergence.reachable(graph, [0])) if graph.size else [],
                }
                self.assertEqual({key: actual[key] for key in expected}, expected)
                found = actual["components"]
                self.assertEqual({frozenset(c) for c in found}, divergence.components(graph))
                self.assertEqual(sum(len(c) for c in found), graph.size)
                # An edge between two components leads to the one listed first.
                index = {q: i for i, c in enumerate(found) for q in c}
                for source, target, _, _ in graph.edges:
                    self.assertLessEqual(index[target], index[source])

    def test_malformed_input_is_refused_with_one_line(self):
        cases = {
            "a second label line": "graph 1\nlabel 0 p\nlabel 0 q\nend\n",
            "a lower endpoint of inf": "graph 1\nedge 0 0 inf inf\nend\n",
            "a negative number of states": "graph -1\nend\n",
            "an interval with n > m": "graph 1\nedge 0 0 5 4\nend\n",
            "a state out of range": "graph 2\nwithin 0 2\nend\n",
            "an unknown line": "graph 1\nstate 0\nend\n",
            "a missing end": "graph 1\n",
            "a plus sign": "graph 1\nedge 0 0 +1 1\nend\n",
            "a minus zero": "graph 1\nedge 0 0 -0 1\nend\n",
            "a non-ASCII digit": "graph 1\nedge 0 0 1 \u0663\nend\n",
            "a leading zero": "graph 00001\nend\n",
            "an end line with arguments": "graph 1\nend unexpected tokens\n",
            "a line after the last end": "graph 1\nend\nextra\n",
        }
        for name, text in cases.items():
            with self.subTest(name):
                result = testkit.run_raw("graphs", text)
                self.assertEqual(result.returncode, 1, result.stderr)
                self.assertEqual(len(result.stderr.splitlines()), 1, result.stderr)
                self.assertTrue(result.stderr.startswith("testkit: line "), result.stderr)
        stray = testkit.run_raw("graphs", "graph 1\nend\nextra\n")
        self.assertIn("line 3: expected 'graph STATES'", stray.stderr)
        self.assertEqual(testkit.run_raw("nothing", "").returncode, 2)


if __name__ == "__main__":
    unittest.main()
