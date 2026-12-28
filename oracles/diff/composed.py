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
"""The composed graph of a network of timed automata, computed from its definition.

A state has a location of each automaton, a natural value of each clock and a set of events: those of
the step that led to it, none after a tick and at the start. A clock x counts up to C + 1, where C is the
largest constant that any guard or bound of the network, reached or not, compares x with, 0 if there is
none (at most to 2^31 - 1, a bound of the storage of ctphi; no value of a graph comes near it).

  - The start has the initial locations and all clocks 0. If it violates a bound, the start is invalid and
    the graph is one state without a label.
  - A tick of duration 1 adds 1 to every clock and then cuts it to C + 1. All bounds must hold after it.
  - A step of duration 0 takes one edge without a channel, or a sending and a receiving edge of two
    different automata on one channel. The guards must hold before it; its clocks are reset; all bounds of
    the new locations must hold after it.

The label of a state is its events, the names of its locations (`COMPONENT@NUMBER` for a component file)
and the propositions of its locations.

This module does not work like ctphi. It keeps states as tuples of names and exact integers in a set,
searches depth-first, tries every edge and every pair of edges at every state, and tests every bound.
The numbers are given afterwards, from the finished sets, by the rules on order: the start is 0; states are
numbered breadth-first; a state's edges are the tick, then the steps by the numbers of the automaton and
the edge without a channel or of the sender, then those of the receiver; steps with one target are one edge
with several origins, at the place of the first.

The dump has the lines `start valid` or `start invalid`; `constraints closed` or `open`; `caps NAME=CAP ...`;
`propositions NAME ...`, the events, then the locations, then the propositions of locations; `states N edges
M`; `state K (LOCATIONS) (VALUES) {EVENTS} {OTHER PROPOSITIONS}` for each state, or `state 0 invalid`; and
`edge FROM TO tick` or `edge FROM TO step ORIGIN ...` for each edge, an origin being `I:E` or `I:E+J:F`."""

import re

from diff import input_reader, tg_reader

LARGEST = 2 ** 31 - 1
TICK = "tick"
_ATOM = re.compile(r"([A-Za-z_][A-Za-z0-9_]*)(<=|>=|<|>|=)([0-9]+)")


class TooManyStates(Exception):
    """The graph has more states than allowed."""


class Guard:
    """A Boolean formula in postfix order. An item is True, False, a comparison (clock, sign, number), "not",
    "and" or "or". `atoms` are the comparisons, each with whether it stands under a negation."""

    def __init__(self, root, children):
        """`children(node)` returns the operator and the operands of a node, or an atom's text and None."""
        self.items = []
        self.atoms = []
        stack = [(root, False)]
        while stack:
            node, negated = stack.pop()
            word, operands = children(node)
            if operands is not None:
                self.items.append(word)
                stack += [(operand, negated or word == "not") for operand in operands]
            elif word in ("true", "false"):
                self.items.append(word == "true")
            else:
                clock, sign, number = _ATOM.fullmatch(word).groups()
                self.items.append((clock, sign, int(number)))
                self.atoms.append((clock, sign, int(number), negated))
        # Written root first and right operands before left ones; reversed, that is the postfix order.
        self.items.reverse()

    def constant(self):
        """True if the formula has a constant besides being just `true`."""
        return self.items != [True] and any(isinstance(item, bool) for item in self.items)

    def holds(self, values, seen=None):
        """The truth value for the clock values; adds to `seen` which side alone makes a disjunction true."""
        stack = []
        for item in self.items:
            if isinstance(item, bool):
                stack.append(item)
            elif isinstance(item, tuple):
                clock, sign, number = item
                stack.append(_compare(values[clock], sign, number))
            elif item == "not":
                stack.append(not stack.pop())
            else:
                right = stack.pop()
                left = stack.pop()
                stack.append(left and right if item == "and" else left or right)
                if seen is not None and item == "or" and left != right:
                    seen.add("only the left side of a disjunction" if left else "only the right side of a disjunction")
        return stack.pop()


def _compare(value, sign, number):
    if sign == "<":
        return value < number
    if sign == "<=":
        return value <= number
    if sign == "=":
        return value == number
    if sign == ">=":
        return value >= number
    return value > number


class Location:
    """A location: its name in labels, its propositions and its bounds as (clock, sign, number)."""

    def __init__(self, name, props, bounds):
        self.name = name
        self.props = props
        self.bounds = bounds

    def holds(self, values):
        return all(_compare(values[clock], sign, number) for clock, sign, number in self.bounds)


class Edge:
    """An edge: its locations by key, its guard or None, its channel or None, whether it sends on it, its
    resets and its events."""

    def __init__(self, source, target, guard, channel, sends, resets, events):
        self.source = source
        self.target = target
        self.guard = guard
        self.channel = channel
        self.sends = sends
        self.resets = frozenset(resets)
        self.events = frozenset(events)


class Automaton:
    """An automaton: its locations by key, in their order, the key of the initial one, and its edges."""

    def __init__(self, name, locations, initial, edges):
        self.name = name
        self.locations = locations
        self.initial = initial
        self.edges = edges


class Network:
    """A network: its automata, and its clocks, events and propositions in their orders."""

    def __init__(self, automata, clocks, events, props):
        self.automata = automata
        self.clocks = clocks
        self.events = events
        self.props = props

    def comparisons(self):
        """Every comparison of the network as (clock, sign, number, whether it stands under a negation)."""
        for automaton in self.automata:
            for location in automaton.locations.values():
                for clock, sign, number in location.bounds:
                    yield clock, sign, number, False
            for edge in automaton.edges:
                if edge.guard:
                    yield from edge.guard.atoms

    def caps(self):
        """The largest value of each clock."""
        largest = dict.fromkeys(self.clocks, 0)
        for clock, _, number, _ in self.comparisons():
            largest[clock] = max(largest[clock], number)
        return {clock: min(number + 1, LARGEST) for clock, number in largest.items()}

    def negated(self):
        """True if a guard has a negation."""
        return any("not" in edge.guard.items for automaton in self.automata for edge in automaton.edges if edge.guard)

    def strict(self):
        """True if a comparison is strict."""
        return any(sign in "<>" for _, sign, _, _ in self.comparisons())


def _model_children(node):
    return (node, None) if isinstance(node, str) else (node[0], node[1:])


def from_declaration(declaration):
    """The network of a valid declaration of a model file, a `NetworkText` of input_reader."""
    lines = {}
    for line in declaration.lines():
        # The last lists are those of the network.
        words = line.split(" ")
        lines[words[0]] = words[1:]
    automata = []
    for written in declaration.automata:
        locations = {}
        for name, bounds in written.locations:
            locations[name.text] = Location(name.text, frozenset(), [
                (clock.text, sign, int(number.text)) for clock, sign, number in bounds])
        edges = [Edge(edge.source.text, edge.target.text,
                      None if edge.guard is None else Guard(edge.guard, _model_children),
                      edge.channel.text if edge.channel else None, edge.sign == "!",
                      [token.text for token in edge.resets], [token.text for token in edge.emissions])
                 for edge in written.edges]
        automata.append(Automaton(written.name.text, locations, written.init.text, edges))
    return Network(automata, lines["clocks"], lines["events"], [])


def from_components(group):
    """The network of an accepted group of component files, a `Network` of tg_reader. On a channel the first
    component that declares it sends and the other one receives."""
    automata = []
    sending = {}
    tables = {"clocks": {}, "events": {}, "props": {}}
    for index, component in enumerate(group.components):
        for kind, table in tables.items():
            table.update(dict.fromkeys(tg_reader.component_table(component, kind)))
        for channel in component.sync:
            sending.setdefault(channel, index)
        nodes = component._nodes

        def children(number, nodes=nodes):
            node = nodes[number]
            return (node[0], None) if len(node) == 1 else (node[0], node[1:])

        locations = {}
        for text, props, bounds in component.locations:
            atoms = [_ATOM.fullmatch(bound).groups() for bound in bounds]
            locations[text] = Location(component.name + "@" + text, frozenset(props),
                                       [(clock, sign, int(number)) for clock, sign, number in atoms])
        edges = [Edge(source, target, Guard(guard, children), None if channel == "-" else channel,
                      sending.get(channel) == index, resets, events)
                 for source, guard, events, channel, resets, target in component.edges]
        automata.append(Automaton(component.name, locations, component.initial, edges))
    return Network(automata, *(list(table) for table in tables.values()))


def read(files):
    """The networks of one .ctm file, or of a group of .tg files, given as [(name, bytes)]; without an error."""
    if files[0][0].endswith(".ctm"):
        reading = input_reader.read(files[0][1], "CTM")
        if not reading.parsed or reading.diagnostics:
            raise ValueError("%s: %s" % (files[0][0], reading.diagnostics))
        return [from_declaration(item) for item in reading.items if item.kind == "network"]
    group = tg_reader.Network(files)
    if not group.accepted:
        raise ValueError("%s: %s" % ([name for name, _ in files], group.findings))
    return [from_components(group)]


class Moves:
    """The ticks and steps of a network. A state is (locations, values, events): a tuple of the keys of the
    locations, a tuple of the values in the order of the clocks, and a frozen set."""

    def __init__(self, network):
        self.network = network
        self.start = (tuple(automaton.initial for automaton in network.automata), (0,) * len(network.clocks),
                      frozenset())
        # An origin with its sender first, and its edges.
        self.candidates = []
        automata = network.automata
        for i, automaton in enumerate(automata):
            for e, edge in enumerate(automaton.edges):
                if edge.channel is None:
                    self.candidates.append((((i, e),), (edge,)))
                    continue
                for j in range(i + 1, len(automata)):
                    for f, other in enumerate(automata[j].edges):
                        if other.channel == edge.channel and other.sends != edge.sends:
                            sides = [((i, e), edge), ((j, f), other)]
                            if other.sends:
                                sides.reverse()
                            self.candidates.append(tuple(zip(*sides)))

    def allowed(self, locations, values):
        """True if the values satisfy the bounds of all locations."""
        return all(automaton.locations[location].holds(values)
                   for automaton, location in zip(self.network.automata, locations))

    def valid_start(self):
        return self.allowed(self.start[0], dict.fromkeys(self.network.clocks, 0))

    def leave(self, state, caps, seen=None):
        """The moves from a state as (TICK, None, target) and ("step", origin, target). Values are cut to
        `caps` unless that is None. Adds to `seen` which situations of the definition were met."""
        locations, numbers, _ = state
        clocks = self.network.clocks
        values = dict(zip(clocks, numbers))
        later = {clock: value + 1 for clock, value in values.items()}
        if self.allowed(locations, later):
            yield TICK, None, (locations, tuple(
                later[clock] if caps is None else min(later[clock], caps[clock]) for clock in clocks), frozenset())
        for origin, edges in self.candidates:
            if any(locations[i] != edge.source for (i, _), edge in zip(origin, edges)):
                continue
            enabled = True
            for edge in edges:
                holds = edge.guard is None or edge.guard.holds(values, seen)
                if seen is not None and edge.guard and "not" in edge.guard.items:
                    seen.add("a guard with a negation " + ("holds" if holds else "fails"))
                enabled = enabled and holds
            if not enabled:
                continue
            target = list(locations)
            after = dict(values)
            for (i, _), edge in zip(origin, edges):
                target[i] = edge.target
                after.update(dict.fromkeys(edge.resets, 0))
            if not self.allowed(target, after):
                if seen is not None:
                    seen.add("an invariant refuses a step")
                continue
            if seen is not None and not self.allowed(target, values):
                seen.add("an invariant holds thanks to a reset")
            yield "step", origin, (tuple(target), tuple(after[clock] for clock in clocks),
                                   frozenset().union(*(edge.events for edge in edges)))


class Graph:
    """The composed graph of a network: `states`, a set, and `edges`, the set of origins of each (source, kind,
    target), empty for a tick. `seen` are the situations met. Raises TooManyStates beyond `limit` states."""

    def __init__(self, network, limit=None, caps=None):
        self.network = network
        self.caps = network.caps() if caps is None else caps
        self.moves = Moves(network)
        self.valid = self.moves.valid_start()
        self.states = {self.moves.start}
        self.edges = {}
        self.leaving = {}
        self.seen = set()
        if limit is not None and limit < 1:
            raise TooManyStates
        stack = [self.moves.start] if self.valid else []
        while stack:
            state = stack.pop()
            leaving = self.leaving[state] = {}
            for kind, origin, target in self.moves.leave(state, self.caps, self.seen):
                origins = leaving.setdefault((kind, target), set())
                if origin:
                    origins.add(origin)
                if target not in self.states:
                    if limit is not None and len(self.states) == limit:
                        raise TooManyStates
                    self.states.add(target)
                    stack.append(target)
            for (kind, target), origins in leaving.items():
                self.edges[state, kind, target] = origins

    def numbered(self):
        """The states in the order of their numbers, and the edges as (source, target, sorted origins)."""
        numbers = {self.moves.start: 0}
        order = [self.moves.start]
        edges = []
        # An origin (sender, receiver) compares as the numbers of the rules do, a tick before all of them.
        for state in order:
            leaving = [(sorted(origins), target) for (_, target), origins in self.leaving[state].items()]
            for origins, target in sorted(leaving, key=lambda edge: edge[0][:1]):
                if target not in numbers:
                    numbers[target] = len(order)
                    order.append(target)
                edges.append((numbers[state], numbers[target], origins))
        return order, edges

    def _names(self, state):
        """The names of the locations and the propositions of a state."""
        locations = [automaton.locations[key] for automaton, key in zip(self.network.automata, state[0])]
        names = [location.name for location in locations]
        return names, sorted(set(names).union(*(location.props for location in locations)))

    def lines(self):
        """The dump."""
        network = self.network
        names = network.events + [location.name for automaton in network.automata
                                  for location in automaton.locations.values()] + network.props
        out = ["start valid" if self.valid else "start invalid",
               "constraints open" if network.negated() or network.strict() else "constraints closed",
               " ".join(["caps"] + ["%s=%d" % (clock, self.caps[clock]) for clock in network.clocks]),
               " ".join(["propositions", *dict.fromkeys(names)])]
        if not self.valid:
            return out + ["states 1 edges 0", "state 0 invalid"]
        order, edges = self.numbered()
        out.append("states %d edges %d" % (len(order), len(edges)))
        for number, state in enumerate(order):
            locations, others = self._names(state)
            out.append("state %d (%s) (%s) {%s} {%s}" % (
                number, ",".join(locations), ",".join(map(str, state[1])), ",".join(sorted(state[2])),
                ",".join(others)))
        for source, target, origins in edges:
            out.append(" ".join(["edge %d %d" % (source, target), "step" if origins else TICK]
                                + ["+".join("%d:%d" % side for side in origin) for origin in origins]))
        return out


def dump(files, limit):
    """The dumps of the networks of one .ctm file or one group of .tg files, `limit states` for each graph
    with more states than allowed."""
    out = []
    for network in read(files):
        try:
            out += Graph(network, limit).lines()
        except TooManyStates:
            out.append("limit states")
    return out


def by_names(lines):
    """The sets of states and of edges of the graph of a dump, without numbers: a state as the text of its
    line, an edge with those of its states and the set of its origins."""
    states = {}
    edges = set()
    for line in lines:
        words = line.split(" ")
        if words[0] == "state":
            states[words[1]] = " ".join(words[2:])
        elif words[0] == "edge":
            edges.add((states[words[1]], words[3], states[words[2]], frozenset(words[4:])))
    return set(states.values()), edges
