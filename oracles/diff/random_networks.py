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
"""Random valid networks of timed automata, as model files and as groups of component files, from fixed
seeds. They are small, so that their graphs are, and their constants are at most 3, now and then with a
very large one that no clock reaches; the clock then has a bound in every location of the automaton, since
a guard alone would not keep it from counting up to that constant.

Three of every ten model files are made on purpose, with a clock, a guarded edge and no very large
constant, by the seed modulo 10. 0: one guard is `!(x # 3)` and every other constant compared with x is at
most 2. 1: only comparisons that are not strict, and exactly one guard with a negation. 2: only
comparisons that are not strict, no negation, and a guard with a constant `true` or `false` beside a
comparison."""

import random

EVENTS = ("a", "b", "d")
CLOCKS = ("x", "y", "z")
CHANNELS = ("c", "s")
SIGNS = ("<", "<=", "==", ">=", ">")
CLOSED_SIGNS = ("<=", "==", ">=")
VERY_LARGE = (2 ** 31 - 2, 2 ** 31 - 1, 2 ** 31, 2 ** 31 + 1, 10 ** 20)


class _Model:
    """One model file being drawn."""

    def __init__(self, seed):
        self.rng = random.Random("network %d" % seed)
        self.share = seed % 10
        self.special = self.share < 3
        self.clocks = CLOCKS[:self.rng.randint(1 if self.special else 0, 3)]
        self.channels = CHANNELS[:self.rng.choice((0, 1, 1, 2))]
        self.signs = CLOSED_SIGNS if self.share in (1, 2) else SIGNS
        # The clocks that the automaton being drawn compares with a very large constant.
        self.bounded = set()

    def number(self, clock):
        # The clock x of the first share has the constant 3 in one guard only.
        return self.rng.randint(0, 2 if self.share == 0 and clock == "x" else 3)

    def atom(self):
        clock = self.rng.choice(self.clocks)
        return "%s %s %d" % (clock, self.rng.choice(self.signs), self.number(clock))

    def formula(self, atoms):
        """A formula of `atoms` leaves with constants and, where they are allowed, negations."""
        if atoms == 1:
            text = self.rng.choice(("true", "false")) if self.rng.random() < 0.1 or not self.clocks else self.atom()
        else:
            left = self.rng.randint(1, atoms - 1)
            text = "(%s %s %s)" % (self.formula(left), self.rng.choice(("&&", "||")), self.formula(atoms - left))
        if self.share not in (1, 2) and self.rng.random() < 0.2:
            text = "!(%s)" % text
        return text

    def guard(self):
        if self.rng.random() < 0.4:
            return ""
        if not self.special and self.clocks and self.rng.random() < 0.05:
            clock = self.rng.choice(self.clocks)
            self.bounded.add(clock)
            return " guard %s <= 2 && %s %s %d" % (clock, clock, self.rng.choice(self.signs),
                                                   self.rng.choice(VERY_LARGE))
        return " guard " + self.formula(self.rng.choice((1, 1, 2, 3, 4)))

    def on_purpose(self):
        """The guard that makes a file one of its share."""
        if self.share == 0:
            return " guard !(x %s 3)" % self.rng.choice(SIGNS)
        if self.share == 1:
            return " guard !(%s)" % self.formula(self.rng.randint(1, 2))
        return " guard %s %s %s" % (self.atom(), self.rng.choice(("&&", "||")), self.rng.choice(("true", "false")))

    def bounds(self):
        if not self.clocks or self.rng.random() >= 0.6:
            return ""
        signs = ("<=",) if self.share in (1, 2) else ("<", "<=", "<=", "<=")
        clocks = self.rng.sample(self.clocks, self.rng.choice((1, 1, min(2, len(self.clocks)))))
        return " inv " + " && ".join("%s %s %d" % (clock, self.rng.choice(signs), self.number(clock))
                                     for clock in clocks)

    def with_bounded(self, bounds):
        """The bounds of a location, with one for each clock that this automaton compares with a very large
        constant. As every location of the automaton has one, the clock never counts far."""
        for clock in sorted(self.bounded):
            if clock + " <" not in bounds:
                bounds += "%s %s <= 3" % (" &&" if bounds else " inv", clock)
        return bounds

    def names(self, word, names, most):
        chosen = self.rng.sample(names, self.rng.randint(0, min(most, len(names))))
        return word % ", ".join(chosen) if chosen else ""

    def automaton(self, index, guarded):
        count = self.rng.randint(1, 4)
        names = ["l%d%d" % (index, number) for number in range(count)]
        bounds = [self.bounds() for _ in names]
        out = ["    init %s;" % names[0]]
        self.bounded = set()
        edges = self.rng.randint(1 if guarded else 0, 6)
        for number in range(edges):
            # The edge made on purpose leaves the initial location.
            source = names[0] if guarded and number == 0 else self.rng.choice(names)
            sync = ""
            if self.channels and self.rng.random() < 0.6:
                sync = " sync %s%s" % (self.rng.choice(self.channels), self.rng.choice("!?"))
            ends = "    edge %s -> %s" % (source, self.rng.choice(names))
            rest = self.names(" reset %s", self.clocks, 2) + self.names(" emit {%s}", EVENTS, 2) + ";"
            guard = self.on_purpose() if guarded and number == 0 else self.guard()
            out.append(ends + guard + sync + rest)
            if sync and self.rng.random() < 0.3:
                # The same edge without its channel, which can have the target of a handshake.
                out.append(ends + rest)
        locations = ["    location %s%s;" % (name, self.with_bounded(text)) for name, text in zip(names, bounds)]
        return ["  automaton A%d {" % index] + locations + out + ["  }"]

    def text(self):
        automata = self.rng.randint(1, 4)
        guarded = self.rng.randrange(automata) if self.special else None
        out = ["network N {", "  events %s;" % ", ".join(EVENTS), "  clocks %s;" % ", ".join(self.clocks)]
        if self.channels:
            out.append("  channels %s;" % ", ".join(self.channels))
        for index in range(automata):
            out += self.automaton(index, index == guarded)
        return "\n".join(out + ["}", ""])


def model(seed):
    """The model file of a seed, as [(name, bytes)]."""
    return [("m%d.ctm" % seed, _Model(seed).text().encode())]


def group(seed):
    """The component files of a seed, as [(name, bytes)]: one to three, with propositions. The first two
    share a label on which they join."""
    rng = random.Random("group %d" % seed)
    count = rng.randint(1, 3)
    files = []
    for index in range(count):
        clocks = ["%s%d" % (clock, index) for clock in CLOCKS[:rng.randint(0, 2 if count < 3 else 1)]]
        shared = ["go"] if count > 1 and index < 2 else []
        locations = rng.randint(1, 3)
        out = ["#clocks " + " ".join(clocks)] if clocks else []
        out += ["#sync go"] if shared else []

        def atom(signs, clocks=clocks):
            return "%s %s %d" % (rng.choice(clocks), rng.choice(signs), rng.randint(0, 3))

        for number in range(locations):
            out.append("loc: %d" % number)
            props = rng.sample(("P", "Q", "R"), rng.randint(0, 2))
            if props:
                out.append("prop: " + " ".join(props))
            if clocks and rng.random() < 0.6:
                out.append("invar: " + atom(("<", "<=", "<=", "<=")))
            # A label on which two components join must be on an edge of each.
            edges = [shared] if shared and number == 0 else []
            edges += [rng.choice((["e%d" % index], ["e%d" % index, "f"], shared, []))
                      for _ in range(rng.randint(0, 3))]
            if edges:
                out.append("trans:")
            for labels in edges:
                guard = "TRUE"
                if clocks and rng.random() < 0.6:
                    signs = ("<", "<=", "=", ">=", ">")
                    guard = atom(signs)
                    if rng.random() < 0.4:
                        guard += " %s %s" % (rng.choice(("and", "or")), atom(signs))
                resets = rng.sample(clocks, rng.randint(0, len(clocks)))
                out.append("%s => %s ; %s ; goto %d" % (
                    guard, " ".join(labels), "RESET{%s}" % " ".join(resets) if resets else "",
                    rng.randrange(locations)))
        files.append(("C%d.tg" % index, ("\n".join(out) + "\n").encode()))
    return files
