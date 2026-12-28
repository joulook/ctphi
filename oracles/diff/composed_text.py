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
"""The model file of a composed graph, written from the rules of the format, and the reading of such a file.

`text(...)` writes the file of a graph of `composed.py`, which has its own numbers for states and edges by
the same rules on order, so the file of ctphi must have the same bytes.

`differences(...)` reads a file with `input_reader.py` and compares it with the graph: the comments do not
matter for it, only what a model checker reads."""

import json

from diff import composed, input_reader

HEAD = [
    "// Discrete timed graph of the network %s, written by 'ctphi compose'.",
    "// Source files, in command-line order:",
]
INVALID = "// The initial state of the network violates its invariant; the graph is one state without label and edges."
COMPONENTS = [
    "// The components are composed by ctphi's own rule: a step is one edge of one component or one handshake of two.",
    "// Kronos also lets independent edges of several components move together, so its product can differ.",
]
NOTES = [
    "// composed-graph-no-dense-verdict: A graph written by `compose` is checked as a graph, so it gets no dense-time"
    " verdict even where its source network would.",
    "// network-tick-semantics: A `clauseS` written directly in the property (raw, not generated from a member) on a"
    " network is decided in the tick semantics only, not in the integer or event-trace semantics.",
    "// A state's label holds the events of the step that led to it, the location of each automaton, and propositions.",
    "// The clock values of a state follow it: x=2 is the value 2; x>2 any value above 2, the largest constant for x.",
    "// Edges: [1,1] lets one time unit pass; [0,0] is a step. A:1 is the first edge of automaton A as written,",
    "// A:1+B:2 a handshake of a sending and a receiving edge; a comma separates steps with the same result.",
]


def _names(network):
    """The events, and the other names of labels, each in its order."""
    locations = [location.name for automaton in network.automata for location in automaton.locations.values()]
    return network.events, list(dict.fromkeys(locations + network.props))


def _label(network, state):
    """The names true in a state, in the order of the lists."""
    locations = [automaton.locations[key] for automaton, key in zip(network.automata, state[0])]
    true = {location.name for location in locations}.union(state[2], *(location.props for location in locations))
    events, others = _names(network)
    return [name for name in events + others if name in true]


def _value(clock, value, cap):
    return "%s>%d" % (clock, cap - 1) if value == cap else "%s=%d" % (clock, value)


def _origin(network, origin):
    return "+".join("%s:%d" % (network.automata[index].name, edge + 1) for index, edge in origin)


def text(graph, name, written, sources):
    """The bytes of the file. `name` is that of the network, `written` that of the graph in the file, and
    `sources` are the names of the input files without their directories."""
    network = graph.network
    lines = [HEAD[0] % name, HEAD[1]] + ["//   " + json.dumps(source) for source in sources]
    if not graph.valid:
        lines.append(INVALID)
    if sources[0].endswith(".tg"):
        lines += COMPONENTS
    lines += NOTES
    events, others = _names(network)
    lines.append("dtg %s {" % written)
    lines.append("  events%s;" % (" " + ", ".join(events) if events else ""))
    lines.append("  props %s;" % ", ".join(others))
    if graph.valid:
        order, edges = graph.numbered()
        for number, state in enumerate(order):
            line = "  state q%d {%s};" % (number, ", ".join(_label(network, state)))
            if network.clocks:
                line += " // " + ", ".join(_value(clock, value, graph.caps[clock])
                                           for clock, value in zip(network.clocks, state[1]))
            lines.append(line)
        for source, target, origins in edges:
            line = "  edge q%d -> q%d %s;" % (source, target, "[0,0]" if origins else "[1,1]")
            if origins:
                line += " // " + ", ".join(_origin(network, origin) for origin in origins)
            lines.append(line)
    else:
        lines.append("  state q0;")
    return "".join(line + "\n" for line in lines + ["  init q0;", "}"]).encode("ascii")


def size(graph):
    """The numbers of states and edges."""
    return len(graph.states), len(graph.edges)


def summary(graph, path, name, written):
    """The lines that ctphi writes to standard error for a graph, besides warnings; the names are short."""
    states, edges = size(graph)
    is_open = graph.network.negated() or graph.network.strict()
    lines = ["ctphi: wrote '%s': network '%s' composed%s, %d state%s, %d edge%s, constraints %s" % (
        path, name, "" if name == written else " as '%s'" % written, states, "" if states == 1 else "s",
        edges, "" if edges == 1 else "s", "not closed" if is_open else "closed")]
    if not graph.valid:
        lines.append("ctphi: the initial state of the network violates its invariant; the model has one state"
                     " without label")
    return lines


def differences(data, graph, written):
    """What the independent reader finds in a file besides the graph, as a list of texts; empty if nothing."""
    reading = input_reader.read(data, "CTM")
    if not reading.parsed or reading.diagnostics:
        return ["diagnostics: %s" % reading.diagnostics[:5]]
    if [(item.kind, item.name.text) for item in reading.items] != [("dtg", written)]:
        return ["not one graph of the name " + written]
    graph_read = reading.items[0]
    events, others = _names(graph.network)
    order, edges = graph.numbered() if graph.valid else ([None], [])
    expected = {
        "events": events,
        "propositions": others,
        "states": [("q%d" % number, _label(graph.network, state) if state else [])
                   for number, state in enumerate(order)],
        "edges": [("q%d" % source, "q%d" % target) + (("0", "0") if origins else ("1", "1"))
                  for source, target, origins in edges],
        "initial state": "q0",
    }
    actual = {
        "events": [token.text for token in graph_read.events],
        "propositions": [token.text for token in graph_read.props],
        "states": [(state.text, [token.text for token in label]) for state, label in graph_read.states],
        "edges": [(source.text, target.text, lower.text, upper.text if upper else "inf")
                  for source, target, _, lower, upper in graph_read.edges],
        "initial state": graph_read.init.text,
    }
    return [what for what in expected if expected[what] != actual[what]]


def graph_of(files, limit=None):
    """The name of the only network of the files and its graph, or None for the graph beyond the limit."""
    network, = composed.read(files)
    name = "system"
    if files[0][0].endswith(".ctm"):
        name, = (item.name.text for item in input_reader.read(files[0][1], "CTM").items if item.kind == "network")
    try:
        return name, composed.Graph(network, limit)
    except composed.TooManyStates:
        return name, None
