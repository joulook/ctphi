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
"""The model files that `ctphi compose` writes: the reference in diff/ against files written by hand, and the
files of ctphi against those of the reference, byte by byte, and through the independent reader."""

import collections
import os
import tempfile
import unittest

from diff import composed_text, testkit
from tests import test_composed_differential as graphs

FILES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "fixtures", "composed")
KEYWORDS = ("network N { events state, edge; clocks inf, q0; automaton dtg { location props inv inf <= 1;"
            " location init; init props; edge props -> init guard q0 >= 1 emit {state, edge}; } }")
INVALID = ("network N { events a, b; clocks x; automaton A { location l0 inv x < 0; location l1; init l0;"
           " edge l0 -> l1 emit {a}; } }")
CHAIN = "network N { events ; clocks x; automaton A { location l; location dead inv x <= 1000; init l; } }"
SITUATIONS = {
    "a value above the largest constant",
    "an edge with two origins",
    "a handshake",
    "no events",
    "no clocks",
    "a name that no automaton uses",
    "a file longer than 8192 bytes",
    "another name for the graph",
}


def example(pattern):
    """The only example whose text holds a pattern."""
    source, = (source for source, *_ in graphs.EXAMPLES if isinstance(source, str) and pattern in source)
    return source


def by_hand():
    """The input files of each file written by hand."""
    return {
        "handshake": [("n1.ctm", graphs.HANDSHAKE.encode())],
        "two-origins": [("n.ctm", example("edge l -> m emit {a}; edge l -> m emit {a}; edge l -> l;").encode())],
        "invalid-start": [("n.ctm", INVALID.encode())],
        "two-components": graphs.COMPONENTS,
        "clock-order": [
            ("A.tg", b"#clocks a b loc: 0 prop: Z invar: b <= 1 trans: b = 1 => go ; ; goto 1 loc: 1 prop: Y"),
            ("B.tg", b"#clocks d c loc: 0 prop: X Z invar: c <= 2 and d <= 3")],
        "METRO": graphs.model_files("METRO"),
        "no-successor": [("n.ctm", example("edge l -> m guard x >= 1;").encode())],
        "handshake-and-edge": [("n.ctm", example("edge l -> l sync c!; edge l -> l;").encode())],
        "keywords": [("n.ctm", KEYWORDS.encode())],
    }


def situations(graph, data, name, written):
    """What a network, its graph and its file show."""
    network = graph.network
    met = set()
    if any(value == graph.caps[clock] for state in graph.states for clock, value in zip(network.clocks, state[1])):
        met.add("a value above the largest constant")
    if any(len(origins) > 1 for origins in graph.edges.values()):
        met.add("an edge with two origins")
    if any(len(origin) == 2 for origins in graph.edges.values() for origin in origins):
        met.add("a handshake")
    if not network.events:
        met.add("no events")
    if not network.clocks:
        met.add("no clocks")
    used = {event for automaton in network.automata for edge in automaton.edges for event in edge.events}
    if set(network.events) - used:
        met.add("a name that no automaton uses")
    if len(data) > 8192:
        met.add("a file longer than 8192 bytes")
    if name != written:
        met.add("another name for the graph")
    return met


class ComposedTextReferenceTest(unittest.TestCase):
    """The writer of the reference against the files written by hand."""

    maxDiff = None

    def test_files_written_by_hand(self):
        cases = by_hand()
        self.assertEqual({name + ".ctm" for name in cases}, set(os.listdir(FILES)))
        for expected, files in cases.items():
            with self.subTest(expected), open(os.path.join(FILES, expected + ".ctm"), "rb") as file:
                name, graph = composed_text.graph_of(files)
                data = file.read()
                self.assertEqual(composed_text.text(graph, name, name, [source for source, _ in files]).decode(),
                                 data.decode())
                self.assertEqual(composed_text.differences(data, graph, name), [])

    def test_a_changed_file_is_found(self):
        name, graph = composed_text.graph_of(by_hand()["handshake"])
        data = composed_text.text(graph, name, name, ["n1.ctm"])
        for old, new, what in ((b"events a, b", b"events b, a", "events"), (b"l0, l1, m0", b"l1, l0, m0", "propositions"),
                               (b"{l0, m0}; // x=1", b"{l0, m1}; // x=1", "states"),
                               (b"q0 -> q1 [1,1]", b"q0 -> q1 [0,1]", "edges"), (b"init q0", b"init q1", "initial state")):
            self.assertIn(old, data)
            self.assertEqual(composed_text.differences(data.replace(old, new), graph, name), [what])

    def test_random_networks_show_every_situation(self):
        met = collections.Counter()
        invalid = 0
        for number, (files, network, graph) in enumerate(graphs.reference()):
            name, written = names(number, files)
            if not graph.valid:
                invalid += 1
                continue
            met.update(situations(graph, composed_text.text(graph, name, written, [files[0][0]]), name, written))
        counts = {situation: met[situation] for situation in SITUATIONS}
        self.assertEqual({situation: count for situation, count in counts.items() if count < 20}, {}, counts)
        self.assertGreaterEqual(invalid, 5)


def names(number, files):
    """The names of a random network and of its graph in the file, which every third run changes."""
    name = "N" if files[0][0].endswith(".ctm") else "system"
    return name, "M" if number % 3 == 0 else name


@unittest.skipUnless(testkit.available(), "needs the Java adapter, which diffTest provides")
class ComposedTextDifferentialTest(unittest.TestCase):
    """The files, the exit codes and the summaries of ctphi against those of the reference."""

    maxDiff = None

    def compare(self, cases):
        """Runs ctphi on cases (files, name of the network, name to write, limit of states, graph)."""
        with tempfile.TemporaryDirectory() as directory:
            text = []
            for number, (files, name, written, limit, _) in enumerate(cases):
                place = os.path.join(directory, str(number))
                os.mkdir(place)
                for source, data in files:
                    with open(os.path.join(place, source), "xb") as file:
                        file.write(data)
                arguments = [os.path.join(place, source) for source, _ in files]
                arguments += ["--output", os.path.join(place, "out.ctm"), "--max-states", str(limit)]
                if written != name:
                    arguments += ["--model-name", written]
                text.append("\t".join(arguments) + "\n")
            results = [[]]
            for line in testkit.run("compose", "".join(text)):
                if line == "end":
                    results.append([])
                else:
                    results[-1].append(line)
            self.assertEqual(results.pop(), [])
            self.assertEqual(len(results), len(cases))
            for number, ((files, name, written, limit, graph), result) in enumerate(zip(cases, results)):
                with self.subTest([(source, data[:2000]) for source, data in files], limit=limit):
                    if files[0][0].endswith(".tg"):
                        # Component files have no name for their network, so the name given is also its name.
                        name = written
                    path = os.path.join(directory, str(number), "out.ctm")
                    lines = [line for line in result[1:] if ": warning W-" not in line]
                    if composed_text.size(graph)[0] > limit:
                        self.assertEqual(result[0], "3")
                        self.assertEqual(lines, ["ctphi: the limit on states was reached; no model written"])
                        self.assertFalse(os.path.exists(path))
                        continue
                    self.assertEqual(result[0], "0", result[1:])
                    self.assertEqual(lines, composed_text.summary(graph, path, name, written))
                    with open(path, "rb") as file:
                        ours = file.read()
                    theirs = composed_text.text(graph, name, written, [source for source, _ in files])
                    if ours != theirs:
                        self.fail("the files differ: %d and %d bytes, %s" % (len(ours), len(theirs), [
                            pair for pair in zip(ours.split(b"\n"), theirs.split(b"\n")) if pair[0] != pair[1]][:5]))
                    self.assertEqual(composed_text.differences(ours, graph, written), [])

    def test_examples(self):
        groups = [graphs.files_of(source) for source, *_ in graphs.EXAMPLES] + list(by_hand().values())
        groups.append([("n.ctm", CHAIN.encode())])
        cases = []
        for files in groups:
            name, graph = composed_text.graph_of(files)
            states = composed_text.size(graph)[0]
            cases += [(files, name, name, states, graph), (files, name, "M", states, graph),
                      (files, name, name, states - 1, graph)]
        self.compare(cases)

    def test_models(self):
        cases = []
        for group, _ in graphs.listed_models():
            files = graphs.model_files(group)
            name, graph = composed_text.graph_of(files)
            cases.append((files, name, name, 200_000, graph))
        self.compare(cases)

    def test_random_networks(self):
        cases = []
        for number, (files, _, graph) in enumerate(graphs.reference()):
            states = composed_text.size(graph)[0]
            cases.append((files, *names(number, files), states - 1 if number % 10 == 0 else states, graph))
        self.compare(cases)

    def test_repeated_runs(self):
        cases = []
        for files, _, graph in list(graphs.reference())[::40]:
            name = names(0, files)[0]
            cases.append((files, name, name, composed_text.size(graph)[0], graph))
        self.assertEqual(len(cases), 20)
        self.compare(cases * 20)


if __name__ == "__main__":
    unittest.main()
