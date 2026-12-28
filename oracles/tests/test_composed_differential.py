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
"""Composed graphs of networks: the reference in diff/ against graphs derived by hand and against a search
without a largest clock value, and the graphs of ctphi against the reference."""

import collections
import functools
import os
import re
import tempfile
import unittest

from diff import composed, random_networks, testkit, tick_simulator

SEEDS = range(600)
GROUP_SEEDS = range(200)
STATE_LIMIT = 20_000
MODELS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "fixtures", "kronos")

HANDSHAKE = ("network N { events a, b; clocks x; channels c;"
             " automaton A { location l0 inv x <= 1; location l1; init l0;"
             " edge l0 -> l1 guard x == 1 sync c! emit {a}; }"
             " automaton B { location m0; location m1; init m0; edge m0 -> m1 sync c? reset x emit {b}; } }")
TWO_CLOCKS = ("network N { events a, b; clocks x, y; channels c;"
              " automaton A { location p; location q inv x <= 0; init p;"
              " edge p -> q guard x >= %d sync c! reset x emit {a}; }"
              " automaton B { location u; location v inv y <= 0; init u;"
              " edge u -> v guard y >= %d sync c? reset y emit {a, b}; } }")
ONE_CLOCK = "network N { events a, b; clocks x; automaton A { "
LARGE = (ONE_CLOCK + "location l inv x <= 1; init l; edge l -> l guard x == 1 && x < %d reset x emit {a};"
         " edge l -> l guard x > %d emit {b}; } }")
LARGE_ROWS = ["l; 0; {}; T 1", "l; 1; {}; S 2 [0:0]", "l; 0; {a}; T 1"]
LOOP = ("network N { events a; clocks x; automaton A { location l%s; init l;"
        " edge l -> l guard %s reset x emit {a}; } }")
FIVE_TICKS = ["l; 0; {}; T 1", "l; 1; {}; T 2", "l; 2; {}; T 3", "l; 3; {}; T 4", "l; 4; {}; T 4"]
DEAD_GUARD = ("network N { events ; clocks x; automaton A { location l; location dead; init l;"
              " edge dead -> dead guard x >= 3; } }")
DEAD_BOUND = "network N { events ; clocks x; automaton A { location l; location dead inv x <= 3; init l; } }"
NOT_COMPARED = "network N { events ; clocks x; automaton A { location l; init l; } }"
STRICT = ONE_CLOCK + "location l0; init l0; edge l0 -> l0 guard x > 1 reset x emit {a}; } }"
INVALID = ONE_CLOCK + "location l0 inv x < 0; location l1; init l0; edge l0 -> l1 emit {a}; } }"
COMPONENTS = [("A.tg", b"loc: 0 prop: P Q trans: TRUE => a ; ; goto 1 loc: 1 prop: P"), ("B.tg", b"loc: 0 prop: P R")]

# Each network with its size, constraints, caps and propositions, and a row per state: its locations, values and
# events, all propositions besides the events if they are more than the locations, and its successors, T for a tick
# and S for a step with its origins.
EXAMPLES = [
    (HANDSHAKE, "5/5 closed", "x=2", "a b l0 l1 m0 m1",
     ["l0,m0; 0; {}; T 1", "l0,m0; 1; {}; S 2 [0:0+1:0]", "l1,m1; 0; {a,b}; T 3", "l1,m1; 1; {}; T 4",
      "l1,m1; 2; {}; T 4"]),
    ("network N { events a; clocks ; automaton A { location l; location m; init l; edge l -> m emit {a};"
     " edge l -> m emit {a}; edge l -> l; } }", "3/5 closed", "", "a l m",
     ["l; ; {}; T 0, S 1 [0:0 0:1], S 0 [0:2]", "m; ; {a}; T 2", "m; ; {}; T 2"]),
    (ONE_CLOCK + "location l0 inv x <= 4; location l1 inv x <= 3; location l2 inv x <= 1; location l3 inv x <= 3;"
     " init l0; edge l0 -> l1 guard x == 4 reset x emit {a}; edge l1 -> l2 guard x == 3 reset x emit {a};"
     " edge l2 -> l3 guard x == 1 emit {b}; edge l3 -> l2 guard x == 3 reset x emit {a}; } }",
     "14/14 closed", "x=5", "a b l0 l1 l2 l3",
     ["l0; 0; {}; T 1", "l0; 1; {}; T 2", "l0; 2; {}; T 3", "l0; 3; {}; T 4", "l0; 4; {}; S 5 [0:0]",
      "l1; 0; {a}; T 6", "l1; 1; {}; T 7", "l1; 2; {}; T 8", "l1; 3; {}; S 9 [0:1]", "l2; 0; {a}; T 10",
      "l2; 1; {}; S 11 [0:2]", "l3; 1; {b}; T 12", "l3; 2; {}; T 13", "l3; 3; {}; S 9 [0:3]"]),
    ("network N { events a, c, b; clocks x; automaton A { location l0; location l1 inv x <= 1;"
     " location l2 inv x <= 1; location l3; init l0; edge l0 -> l1 reset x emit {a}; edge l1 -> l2 emit {c};"
     " edge l2 -> l3 guard x <= 1 emit {b}; } }", "12/17 closed", "x=2", "a c b l0 l1 l2 l3",
     ["l0; 0; {}; T 1, S 2 [0:0]", "l0; 1; {}; T 3, S 2 [0:0]", "l1; 0; {a}; T 4, S 5 [0:1]",
      "l0; 2; {}; T 3, S 2 [0:0]", "l1; 1; {}; S 6 [0:1]", "l2; 0; {c}; T 7, S 8 [0:2]", "l2; 1; {c}; S 9 [0:2]",
      "l2; 1; {}; S 9 [0:2]", "l3; 0; {b}; T 10", "l3; 1; {b}; T 11", "l3; 1; {}; T 11", "l3; 2; {}; T 11"]),
    (ONE_CLOCK + "location l0; location l1 inv x <= 0; location l2; init l0; edge l0 -> l1 reset x emit {a};"
     " edge l1 -> l2 emit {b}; } }", "5/7 closed", "x=1", "a b l0 l1 l2",
     ["l0; 0; {}; T 1, S 2 [0:0]", "l0; 1; {}; T 1, S 2 [0:0]", "l1; 0; {a}; S 3 [0:1]", "l2; 0; {b}; T 4",
      "l2; 1; {}; T 4"]),
    (STRICT, "4/5 open", "x=2", "a b l0",
     ["l0; 0; {}; T 1", "l0; 1; {}; T 2", "l0; 2; {}; T 2, S 3 [0:0]", "l0; 0; {a}; T 1"]),
    (ONE_CLOCK + "location l0; location l1 inv x <= 1; location l2; init l0; edge l0 -> l1 reset x emit {a};"
     " edge l1 -> l2 guard x > 0 && x < 1 emit {b}; } }", "5/7 open", "x=2", "a b l0 l1 l2",
     ["l0; 0; {}; T 1, S 2 [0:0]", "l0; 1; {}; T 3, S 2 [0:0]", "l1; 0; {a}; T 4", "l0; 2; {}; T 3, S 2 [0:0]",
      "l1; 1; {};"]),
    ("network N { events a, b, d, e; clocks ; channels c;"
     " automaton A { location s0; location s1; init s0; edge s0 -> s1 sync c! emit {a}; }"
     " automaton B { location t0; location t1; location t2; init t0; edge t0 -> t1 sync c! emit {b};"
     " edge t0 -> t2 sync c? emit {d}; }"
     " automaton C { location u0; location u1; init u0; edge u0 -> u1 sync c? emit {e}; } }",
     "7/10 closed", "", "a b d e s0 s1 t0 t1 t2 u0 u1",
     ["s0,t0,u0; ; {}; T 0, S 1 [0:0+1:1], S 2 [0:0+2:0], S 3 [1:0+2:0]", "s1,t2,u0; ; {a,d}; T 4",
      "s1,t0,u1; ; {a,e}; T 5", "s0,t1,u1; ; {b,e}; T 6", "s1,t2,u0; ; {}; T 4", "s1,t0,u1; ; {}; T 5",
      "s0,t1,u1; ; {}; T 6"]),
    (TWO_CLOCKS % (1, 2), "5/6 closed", "x=2 y=3", "a b p q u v",
     ["p,u; 0,0; {}; T 1", "p,u; 1,1; {}; T 2", "p,u; 2,2; {}; T 3, S 4 [0:0+1:0]",
      "p,u; 2,3; {}; T 3, S 4 [0:0+1:0]", "q,v; 0,0; {a,b};"]),
    (TWO_CLOCKS % (2, 1), "5/6 closed", "x=3 y=2", "a b p q u v",
     ["p,u; 0,0; {}; T 1", "p,u; 1,1; {}; T 2", "p,u; 2,2; {}; T 3, S 4 [0:0+1:0]",
      "p,u; 3,2; {}; T 3, S 4 [0:0+1:0]", "q,v; 0,0; {a,b};"]),
    (LARGE % (10 ** 999, 10 ** 999), "3/3 open", "x=2147483647", "a b l", LARGE_ROWS),
    (LARGE % (2147483645, 2147483645), "3/3 open", "x=2147483646", "a b l", LARGE_ROWS),
    (LARGE % (2147483646, 2147483646), "3/3 open", "x=2147483647", "a b l", LARGE_ROWS),
    (LARGE % (2147483647, 2147483647), "3/3 open", "x=2147483647", "a b l", LARGE_ROWS),
    (LARGE % (2147483648, 2147483648), "3/3 open", "x=2147483647", "a b l", LARGE_ROWS),
    ("network N { events a; clocks ; channels c; automaton A { location l; location m; init l;"
     " edge l -> m sync c! emit {a}; edge l -> m sync c?; } }", "1/1 closed", "", "a l m", ["l; ; {}; T 0"]),
    (DEAD_GUARD, "5/5 closed", "x=4", "l dead", FIVE_TICKS),
    (DEAD_BOUND, "5/5 closed", "x=4", "l dead", FIVE_TICKS),
    (NOT_COMPARED, "2/2 closed", "x=1", "l", ["l; 0; {}; T 1", "l; 1; {}; T 1"]),
    (COMPONENTS, "3/4 closed", "", "a A@0 A@1 B@0 P Q R",
     ["A@0,B@0; ; {} {A@0,B@0,P,Q,R}; T 0, S 1 [0:0]", "A@1,B@0; ; {a} {A@1,B@0,P,R}; T 2",
      "A@1,B@0; ; {} {A@1,B@0,P,R}; T 2"]),
    ("network N { events ; clocks x; automaton A { location l inv x <= 1; location m inv x <= 0; init l;"
     " edge l -> m guard x >= 1; } }", "2/1 closed", "x=2", "l m", ["l; 0; {}; T 1", "l; 1; {};"]),
    ("network N { events ; clocks ; channels c; automaton A { location l; init l; edge l -> l sync c!; edge l -> l; }"
     " automaton B { location u; init u; edge u -> u sync c?; } }", "1/2 closed", "", "l u",
     ["l,u; ; {}; T 0, S 0 [0:0+1:0 0:1]"]),
    (ONE_CLOCK + "location l inv x <= 1; init l; edge l -> l guard x >= 1 && true || false reset x emit {a};"
     " edge l -> l guard false emit {b}; } }", "3/3 closed", "x=2", "a b l", LARGE_ROWS),
    (LOOP % (" inv x <= 2", "x <= 0 || x >= 2"), "4/6 closed", "x=3", "a l",
     ["l; 0; {}; T 1, S 2 [0:0]", "l; 1; {}; T 3", "l; 0; {a}; T 1, S 2 [0:0]", "l; 2; {}; S 2 [0:0]"]),
    (LOOP % ("", "!(x < 3)"), "6/8 open", "x=4", "a l",
     ["l; 0; {}; T 1", "l; 1; {}; T 2", "l; 2; {}; T 3", "l; 3; {}; T 4, S 5 [0:0]", "l; 4; {}; T 4, S 5 [0:0]",
      "l; 0; {a}; T 1"]),
    (LOOP % ("", "!(x <= 2)"), "5/6 open", "x=3", "a l",
     ["l; 0; {}; T 1", "l; 1; {}; T 2", "l; 2; {}; T 3", "l; 3; {}; T 3, S 4 [0:0]", "l; 0; {a}; T 1"]),
]

# One row per state of the graph of two of the models, the locations of its two components by their numbers.
METRO = """0,0; 0,0,0,0; {}; T 1
0,0; 1,1,1,1; {}; T 2
0,0; 2,2,1,2; {}; T 3
0,0; 3,3,1,3; {}; T 4
0,0; 4,4,1,4; {}; T 5
0,0; 5,5,1,5; {}; T 6
0,0; 6,5,1,5; {}; T 7
0,0; 7,5,1,5; {}; T 8
0,0; 8,5,1,5; {}; T 9
0,0; 9,5,1,5; {}; T 10
0,0; 10,5,1,5; {}; S 11 [0:0]
1,0; 0,0,1,5; {TAU_A_1}; T 12
1,0; 1,1,1,5; {}; T 13
1,0; 2,2,1,5; {}; T 14
1,0; 3,3,1,5; {}; T 15
1,0; 4,4,1,5; {}; S 16 [0:1]
2,0; 4,0,1,5; {TAU_A_2}; S 17 [0:2+1:1]
3,0; 4,0,0,5; {GETDATA}; S 18 [0:3+1:0]
4,1; 4,0,0,0; {RUNME}; S 19 [0:4]
0,1; 4,0,0,0; {TAU_A_3}; T 20
0,1; 5,1,1,1; {}; T 21
0,1; 6,2,1,2; {}; T 22
0,1; 7,3,1,3; {}; T 23
0,1; 8,4,1,4; {}; S 24 [1:2]
0,2; 8,4,1,0; {TAU_B_1}; S 25 [1:4]
0,0; 8,4,1,0; {TAU_B_2}; T 26
0,0; 9,5,1,1; {}; T 27
0,0; 10,5,1,2; {}; S 28 [0:0]
1,0; 0,0,1,2; {TAU_A_1}; T 29
1,0; 1,1,1,3; {}; T 30
1,0; 2,2,1,4; {}; T 14""".split("\n")

METRO1 = """0,0; 0,0,0,0; {}; T 1
0,0; 1,1,1,1; {}; T 2
0,0; 2,2,1,2; {}; T 3
0,0; 3,2,1,3; {}; S 4 [0:0]
1,0; 0,0,1,3; {TAU_A_1}; T 5
1,0; 1,1,1,4; {}; S 6 [0:1]
2,0; 1,0,1,4; {TAU_A_2}; S 7 [0:2+1:1]
3,0; 1,0,0,4; {GETDATA}; S 8 [0:3+1:0]
4,1; 1,0,0,0; {RUNME}; S 9 [0:4]
0,1; 1,0,0,0; {TAU_A_3}; T 10
0,1; 2,1,1,1; {}; T 11
0,1; 3,2,1,2; {}; S 12 [0:0]
1,1; 0,0,1,2; {TAU_A_1}; T 13
1,1; 1,1,1,3; {}; S 14 [0:1]
2,1; 1,0,1,3; {TAU_A_2}; S 15 [0:2+1:3]
3,1; 1,0,0,3; {GETDATA}; S 16 [0:3+1:4]
4,1; 1,0,0,3; {RUNME}; S 17 [0:4]
0,1; 1,0,0,3; {TAU_A_3}; T 18
0,1; 2,1,1,4; {}; S 19 [1:2]
0,2; 2,1,1,0; {TAU_B_1}; S 20 [1:5]
0,0; 2,1,1,0; {TAU_B_2}; T 21
0,0; 3,2,1,1; {}; S 22 [0:0]
1,0; 0,0,1,1; {TAU_A_1}; T 23
1,0; 1,1,1,2; {}; S 24 [0:1]
2,0; 1,0,1,2; {TAU_A_2}; S 25 [0:2+1:1]
3,0; 1,0,0,2; {GETDATA}; S 8 [0:3+1:0]""".split("\n")

TWO_COMPONENTS = [
    ("METRO", METRO, "31/31 closed", "X1=11 Y1=5 Z1=1 Y2=5"),
    ("PC/METRO1", METRO1, "26/26 closed", "X1=4 Y1=2 Z1=1 Y2=5"),
]
PROPS_A = ("START1", "TRIGGERED1", "PROCESSING1", "OUTPUT1", "SOURCE")
PROPS_B = ("START2", "TRIGGERED2", "TARGET")
NAMES = ("TAU_A_1 TAU_A_2 GETDATA RUNME TAU_A_3 TAU_B_1 TAU_B_2"
         " swcA@0 swcA@1 swcA@2 swcA@3 swcA@4 swcB@0 swcB@1 swcB@2"
         " START1 TRIGGERED1 PROCESSING1 OUTPUT1 SOURCE START2 TRIGGERED2 TARGET")

SITUATIONS = {
    "a step edge with two origins",
    "an edge from an edge alone and a handshake",
    "a tick and a step with one target",
    "a handshake whose sides use one clock",
    "a handshake with resets on both sides",
    "an invariant refuses a step",
    "an invariant holds thanks to a reset",
    "three automata on one channel",
    "a channel used on one side only",
    "a receiver before its sender",
    "a state without a successor",
    "every clock reaches its largest value",
    "two states that differ in their events only",
    "a largest constant that no reached part has",
    "a clock that is not compared",
    "a proposition true in two components",
    "a proposition true in a later component only",
    "closed with a constant in a guard",
    "open by a negation only",
    "a negation over a strict comparison",
    "a guard with a negation holds",
    "a guard with a negation fails",
    "only the left side of a disjunction",
    "only the right side of a disjunction",
    "a largest constant under a negation only",
    "a very large constant",
    "a move beyond a distance whose cut target is within it",
}


def files_of(source):
    return [("m.ctm", source.encode())] if isinstance(source, str) else source


def expected(size, caps, propositions, rows):
    """The dump of an example."""
    size, constraints = size.split(" ")
    states = []
    edges = []
    for number, row in enumerate(rows):
        locations, values, events, successors = [part.strip() for part in row.split(";")]
        others = "" if "} {" in events else " {%s}" % ",".join(sorted(locations.split(",")))
        states.append("state %d (%s) (%s) %s%s" % (number, locations, values, events, others))
        for successor in filter(None, successors.split(", ")):
            kind, target, *origins = successor.replace("[", "").replace("]", "").split(" ")
            edges.append(" ".join(["edge %d %s" % (number, target), "tick" if kind == "T" else "step"] + origins))
    assert size == "%d/%d" % (len(states), len(edges)), size
    return ["start valid", "constraints " + constraints, ("caps " + caps).strip(), "propositions " + propositions,
            "states %d edges %d" % (len(states), len(edges))] + states + edges


def model_files(group):
    """The component files of a model, in the order of their names."""
    directory = os.path.join(MODELS, *group.split("/"))
    files = []
    for name in sorted(os.listdir(directory)):
        if name.endswith(".tg"):
            with open(os.path.join(directory, name), "rb") as file:
                files.append((name, file.read()))
    return files


def listed_models():
    """The names of the models with the sizes of their graphs, from the list beside them."""
    with open(os.path.join(MODELS, "composed.txt"), encoding="utf-8") as file:
        return [re.fullmatch("group (.*) (states [0-9]+ edges [0-9]+)\n", line).groups() for line in file]


@functools.cache
def reference(limit=STATE_LIMIT):
    """The graphs of the random networks as (files, network, graph), the graph None beyond the limit."""
    results = []
    for files in [random_networks.model(seed) for seed in SEEDS] + [random_networks.group(s) for s in GROUP_SEEDS]:
        network, = composed.read(files)
        try:
            results.append((files, network, composed.Graph(network, limit)))
        except composed.TooManyStates:
            results.append((files, network, None))
    return results


def situations(network, graph):
    """The situations that a network and its graph show, some of them noted by the search."""
    met = set(graph.seen)
    automata = network.automata
    for (_, kind, _), origins in graph.edges.items():
        if len(origins) >= 2:
            met.add("a step edge with two origins")
        if len({len(origin) for origin in origins}) == 2:
            met.add("an edge from an edge alone and a handshake")
        for origin in origins:
            if len(origin) == 2:
                first, second = (automata[i].edges[e] for i, e in origin)
                used = [edge.resets.union(atom[0] for atom in (edge.guard.atoms if edge.guard else ()))
                        for edge in (first, second)]
                if used[0] & used[1]:
                    met.add("a handshake whose sides use one clock")
                if first.resets and second.resets:
                    met.add("a handshake with resets on both sides")
                if origin[1][0] < origin[0][0]:
                    met.add("a receiver before its sender")
    for leaving in graph.leaving.values():
        if not leaving:
            met.add("a state without a successor")
        if len({target for _, target in leaving}) < len(leaving):
            met.add("a tick and a step with one target")
    channels = collections.defaultdict(lambda: (set(), set()))
    for index, automaton in enumerate(automata):
        for edge in automaton.edges:
            if edge.channel:
                channels[edge.channel][edge.sends].add(index)
    if any(len(receivers | senders) >= 3 for receivers, senders in channels.values()):
        met.add("three automata on one channel")
    if any(not receivers or not senders for receivers, senders in channels.values()):
        met.add("a channel used on one side only")
    if network.clocks and all(any(state[1][number] == graph.caps[clock] for state in graph.states)
                              for number, clock in enumerate(network.clocks)):
        met.add("every clock reaches its largest value")
    if len({state[:2] for state in graph.states}) < len(graph.states):
        met.add("two states that differ in their events only")
    reached = [{state[0][index] for state in graph.states} for index in range(len(automata))]
    parts = {"all": {}, "reached": {}, "not negated": {}}

    def compared(clock, value, *kinds):
        for kind in kinds:
            parts[kind][clock] = max(parts[kind].get(clock, 0), value)

    for automaton, locations in zip(automata, reached):
        for key, location in automaton.locations.items():
            for clock, _, value in location.bounds:
                compared(clock, value, "all", "not negated", *(["reached"] if key in locations else []))
        for edge in automaton.edges:
            for clock, sign, value, negated in edge.guard.atoms if edge.guard else []:
                compared(clock, value, "all", *([] if negated else ["not negated"]),
                         *(["reached"] if edge.source in locations else []))
                if value in random_networks.VERY_LARGE:
                    met.add("a very large constant")
                if negated and sign in "<>":
                    met.add("a negation over a strict comparison")
    for clock in network.clocks:
        if clock not in parts["all"]:
            met.add("a clock that is not compared")
        elif parts["reached"].get(clock, 0) < parts["all"][clock]:
            met.add("a largest constant that no reached part has")
        if parts["not negated"].get(clock, 0) < parts["all"].get(clock, 0):
            met.add("a largest constant under a negation only")
    constant = any(edge.guard and edge.guard.constant() for automaton in automata for edge in automaton.edges)
    if constant and not network.negated() and not network.strict():
        met.add("closed with a constant in a guard")
    if network.negated() and not network.strict():
        met.add("open by a negation only")
    for state in graph.states:
        props = [automaton.locations[key].props for automaton, key in zip(automata, state[0])]
        for index, true in enumerate(props):
            if true & frozenset().union(*props[:index]):
                met.add("a proposition true in two components")
            if index and true - frozenset().union(*props[:index]):
                met.add("a proposition true in a later component only")
    return met


class ComposedReferenceTest(unittest.TestCase):
    """The reference on graphs derived by hand, and against the search without a largest clock value."""

    maxDiff = None

    def test_graphs_derived_by_hand(self):
        for source, size, caps, propositions, rows in EXAMPLES:
            with self.subTest(source):
                self.assertEqual(composed.dump(files_of(source), None), expected(size, caps, propositions, rows))
        self.assertEqual(composed.dump(files_of(INVALID), None),
                         ["start invalid", "constraints open", "caps x=1", "propositions a b l0 l1",
                          "states 1 edges 0", "state 0 invalid"])
        for group, table, size, caps in TWO_COMPONENTS:
            rows = []
            for row in table:
                a, b = int(row[0]), int(row[2])
                others = ",".join(sorted(["swcA@%d" % a, "swcB@%d" % b, PROPS_A[a], PROPS_B[b]]))
                rows.append("swcA@%d,swcB@%d%s" % (a, b, row[3:].replace("}", "} {%s}" % others)))
            with self.subTest(group):
                self.assertEqual(composed.dump(model_files(group), None), expected(size, caps, NAMES, rows))

    def test_the_largest_clock_values(self):
        for source, *_ in EXAMPLES:
            network, = composed.read(files_of(source))
            with self.subTest(source):
                self.assertEqual(tick_simulator.compare(composed.Graph(network), 12).distance, 12)
        # Moves that are cut back to a state nearer to the start are no difference.
        for source, returned in ((NOT_COMPARED, 1), (DEAD_GUARD, 4), (DEAD_BOUND, 4)):
            network, = composed.read(files_of(source))
            graph = composed.Graph(network)
            for distance in range(8):
                result = tick_simulator.compare(graph, distance)
                self.assertEqual((result.distance, result.returned), (distance, distance >= returned))
        # A largest value that is too small is found.
        network, = composed.read(files_of(STRICT))
        wrong = composed.Graph(network, caps={"x": 1})
        tick_simulator.compare(wrong, 1)
        with self.assertRaisesRegex(tick_simulator.Difference, "moves from distance 2"):
            tick_simulator.compare(wrong, 12)

    def test_models(self):
        """The search ends at distance 100, or before it keeps more than 5,000 states, to keep the test short. So
        for the larger models it does not reach the states farthest from the start, and says nothing about the
        largest clock values there."""
        models = listed_models()
        self.assertEqual(len(models), 22)
        for group, size in models:
            network, = composed.read(model_files(group))
            graph = composed.Graph(network)
            with self.subTest(group):
                self.assertEqual(graph.lines()[4], size)
                self.assertGreaterEqual(tick_simulator.compare(graph, 100, 5000).distance, 40)

    def test_random_networks_reach_every_situation(self):
        met = collections.Counter()
        invalid = beyond = 0
        for files, network, graph in reference():
            if graph is None:
                beyond += 1
                continue
            if not graph.valid:
                invalid += 1
                continue
            result = tick_simulator.compare(graph, 12)
            self.assertGreaterEqual(result.distance, 6, files)
            met.update(situations(network, graph))
            if result.returned:
                met["a move beyond a distance whose cut target is within it"] += 1
        counts = {situation: met[situation] for situation in SITUATIONS}
        self.assertEqual({situation: count for situation, count in counts.items() if count < 20}, {}, counts)
        self.assertGreaterEqual(invalid, 5)
        # No comparison ends at the state limit, so all the others are compared with every state and edge.
        self.assertEqual(beyond, 0)
        self.assertGreaterEqual(len(reference()) - invalid, 700)


@unittest.skipUnless(testkit.available(), "needs the Java adapter, which diffTest provides")
class ComposedDifferentialTest(unittest.TestCase):
    """The graphs of ctphi and of the reference are the same: first their states and edges, then every line."""

    maxDiff = None

    def compare(self, groups, dumps):
        with tempfile.TemporaryDirectory() as directory:
            text = []
            for number, files in enumerate(groups):
                os.mkdir(os.path.join(directory, str(number)))
                paths = [os.path.join(directory, str(number), name) for name, _ in files]
                for path, (_, data) in zip(paths, files):
                    with open(path, "xb") as file:
                        file.write(data)
                text.append("\t".join([str(STATE_LIMIT)] + paths) + "\n")
            lines = testkit.run("composed", "".join(text))
        results = [[]]
        for line in lines:
            if line == "end":
                results.append([])
            else:
                results[-1].append(line)
        self.assertEqual(results.pop(), [])
        self.assertEqual(len(results), len(groups))
        for files, java, python in zip(groups, results, dumps):
            with self.subTest([(name, data[:2000]) for name, data in files]):
                # assertEqual would take many minutes to describe the difference of two large graphs.
                for what, ours, theirs in zip(("states", "edges"), composed.by_names(java), composed.by_names(python)):
                    if ours != theirs:
                        self.fail("%s: only in ctphi %s, only in the reference %s"
                                  % (what, list(ours - theirs)[:5], list(theirs - ours)[:5]))
                if java != python:
                    self.fail("the same states and edges, but not their order or the first lines: %d and %d lines, %s"
                              % (len(java), len(python), [pair for pair in zip(java, python) if pair[0] != pair[1]][:5]))

    def test_examples(self):
        groups = [files_of(source) for source, *_ in EXAMPLES] + [files_of(INVALID)]
        groups += [model_files(group) for group, *_ in TWO_COMPONENTS]
        self.compare(groups, [composed.dump(files, STATE_LIMIT) for files in groups])

    def test_models(self):
        groups = [model_files(group) for group, _ in listed_models()]
        self.compare(groups, [composed.dump(files, STATE_LIMIT) for files in groups])

    def test_random_networks(self):
        results = reference()
        self.compare([files for files, _, _ in results],
                     [["limit states"] if graph is None else graph.lines() for _, _, graph in results])


if __name__ == "__main__":
    unittest.main()
