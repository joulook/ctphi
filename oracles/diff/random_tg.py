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

"""Random .tg component files, and groups of them, from fixed seeds. A file is valid, or drawn with a
small chance of a fault wherever a choice is made (names used twice or not declared, refused constants
and atoms, wrong counts, missing and repeated locations), or a valid one changed in one or two places
(a token deleted, doubled, swapped or replaced, a reserved word as a name, a directive, a number, a
product marker, bytes that are not UTF-8). Spacing, line ends, comments and headers are random."""

import random

from diff.random_inputs import BAD_BYTES

CLOCKS = ("x", "y", "z", "loc", "L")
LABELS = ("a", "b", "s", "t", "prop")
PROPS = ("P", "Q", "R", "Idle", "state")
RESERVED = ("RESET", "goto", "and", "or", "TRUE", "true", "FALSE", "false", "init", "fresh")
STRUCTURAL = RESERVED[:4]
COMPARISONS = ("<", "<=", "=", ">=", ">")
REFUSED = ("-1", "+3", "- 2", "1.5", "2.", "1e3", "1.5E-3", "+0", "-0.5")
TOO_LONG = "9" * 1001
SEPARATORS = ("  ", "\t", "\n", "\r\n", "\r", "\n\n", " /* note */ ", "/* a /* b */", "/***/", "/* one\rtwo */",
              "/* one\r\ntwo */", "/* \u00e9 \U0001f600 */", "/* Vector state, vector\nstate */")
INSERTS = ("{", "}", "(", ")", ";", ",", "=>", "<=", ">", "=", ":=", ":", "-", "+", "/", "//", "/*", "*/", "%", "'",
           "3x", "1.2.3", "1e+", "2.5", "007", "#", "# locs", "#foo", "#clocks", "#sync", "#states 1", "loc:", "state:",
           "prop:", "invar:", "trans:", "L:", "=C>", "/* vector state */", "\u00e9", "\u0000", "\ufeff", "==", "x",
           "not", "RESET", "goto", "and", "or", "TRUE", "init", "fresh", "7", TOO_LONG)


class _File:
    """The tokens of one file being drawn; `fault` is the chance of a fault at each choice."""

    def __init__(self, rng, fault, clocks, sync, labels, props):
        self.rng = rng
        self.fault = fault
        self.clocks = clocks
        self.sync = sync
        self.labels = labels
        self.props = props
        self.tokens = []

    def bad(self, weight=1.0):
        return self.rng.random() < self.fault * weight

    def some(self, items, low=0, high=3):
        items = list(items)
        return self.rng.sample(items, min(len(items), self.rng.randint(low, high)))

    def repeated(self, names):
        """The names, sometimes with one of them again or a reserved word."""
        names = list(names)
        if names and self.bad(2):
            names.insert(self.rng.randint(0, len(names)), self.rng.choice(names))
        if self.bad():
            names.insert(self.rng.randint(0, len(names)), self.rng.choice(RESERVED))
        return names

    def number(self, value):
        if self.bad(0.1):
            return TOO_LONG
        return "0" * self.rng.choice((0, 0, 0, 0, 1, 2)) + str(value)

    def clock(self):
        if self.bad() or not self.clocks:
            return self.rng.choice(("w", "x", "fresh", "init", "TRUE") if self.bad(5) else ("w", "x"))
        return self.rng.choice(self.clocks)

    def constant(self):
        if self.bad(2):
            return self.rng.choice(REFUSED)
        return self.number(self.rng.choice((0, 1, 2, 3, 5, 10 ** 30)))

    def atom(self, invariant):
        if not self.clocks and not self.bad() or self.rng.random() < 0.15:
            words = ("TRUE", "true") if invariant and not self.bad(3) else ("TRUE", "true", "FALSE", "false")
            return [self.rng.choice(words)]
        if self.bad(1.5):
            return [self.clock(), "-", self.clock(), self.rng.choice(COMPARISONS), self.constant()]
        if not invariant or self.bad(3):
            return [self.clock(), self.rng.choice(COMPARISONS), self.constant()]
        if self.rng.random() < 0.2:
            return [self.clock(), "=", "0"]
        return [self.clock(), self.rng.choice(("<", "<=")), self.constant()]

    def guard(self, invariant, depth=3):
        out = []
        for index in range(self.rng.choice((1, 1, 1, 2, 2, 3))):
            if index:
                out.append("and" if invariant and not self.bad(2) else self.rng.choice(("and", "or")))
            if depth and self.rng.random() < 0.2:
                out += ["(", *self.guard(invariant, depth - 1), ")"]
            else:
                out += self.atom(invariant)
        return out

    def reset(self):
        clocks = self.repeated(self.some(self.clocks) if self.clocks else ())
        if self.bad():
            clocks.append("w")
        form = self.rng.random()
        if form < 0.5 or not clocks:
            out = ["RESET", "{"]
            for index, clock in enumerate(clocks):
                out += [","] if index and self.rng.random() < 0.5 else []
                out.append(clock)
            return out + ["}"] if form < 0.7 else []
        out = []
        for index, clock in enumerate(clocks):
            value = self.rng.choice(REFUSED + ("1", "x", "w", "fresh")) if self.bad(3) else self.number(0)
            out += [","] if index else []
            out += [clock, ":=", value]
        return out

    def edge(self, numbers):
        labels = self.some(self.labels, 0, 2)
        if self.sync and self.rng.random() < 0.6:
            labels += self.some(self.sync, 1, 3 if self.bad(2) else 1)
        self.rng.shuffle(labels)
        target = self.rng.choice(("7", "99")) if self.bad() else self.number(self.rng.choice(numbers))
        return [*self.guard(False), "=>", *self.repeated(labels), ";", *self.reset(), ";", "goto", target]

    def header(self, word, written, names=()):
        """One directive with its count, sometimes a wrong one, and its names."""
        out = [word]
        if word != "#sync" and (word != "#clocks" or self.rng.random() < 0.5):
            out.append(self.number(written + 1 if self.bad(2) else written))
        return out + list(names)

    def draw(self):
        rng = self.rng
        numbers = list(range(rng.randint(1, 4)))
        marked = rng.random() < 0.3
        if marked and rng.random() < 0.5:
            numbers = rng.sample(range(12), len(numbers))
        rng.shuffle(numbers)
        initial = {rng.choice(numbers)} if marked else set()
        if self.bad(2):
            initial = set(rng.sample(numbers, min(2, len(numbers))))
        if self.bad(2):
            numbers.append(rng.choice(numbers))
        if self.bad() and 0 in numbers:
            numbers = [number for number in numbers if number]
        body = []
        edges = 0
        for number in numbers:
            body += [rng.choice(("loc:", "loc:", "state:")), self.number(number)]
            props = self.some(self.props)
            if number in initial:
                props.insert(rng.randint(0, len(props)), "init")
            if props or rng.random() < 0.3:
                body += ["prop:", *self.repeated(props)]
            if rng.random() < 0.7:
                body += ["invar:", *self.guard(True)]
            if rng.random() < 0.8:
                body.append("trans:")
                for _ in range(rng.randint(0, 3)):
                    body += self.edge(numbers)
                    edges += 1
        clocks = self.repeated(self.clocks)
        headers = [self.header("#clocks", len(clocks), clocks)] if clocks or rng.random() < 0.3 else []
        if self.sync or rng.random() < 0.2:
            headers.append(self.header("#sync", 0, self.repeated(self.sync)))
        spelling = rng.choice(("#locs", "#states"))
        if rng.random() < 0.6:
            headers.append(self.header(spelling, len(numbers)))
        if rng.random() < 0.6:
            headers.append(self.header("#trans", edges))
        rng.shuffle(headers)
        if self.bad(3):
            headers.insert(rng.randint(0, len(headers)), rng.choice((
                ["#foo", "3", "bar", TOO_LONG], ["#clocks", "2", "w", "w"], ["#sync", "a", "fresh", "a"],
                ["#states", "1"], ["#locs", "1"], ["#trans", "5"])))
        return [token for header in headers for token in header] + body


def change(rng, tokens):
    """Changes the tokens of a file in one place."""
    index = rng.randrange(len(tokens))
    kind = rng.randrange(9)
    if kind == 0:
        del tokens[index]
    elif kind == 1:
        tokens.insert(index, tokens[index])
    elif kind == 2:
        other = rng.randrange(len(tokens))
        tokens[index], tokens[other] = tokens[other], tokens[index]
    elif kind == 3:
        tokens[index] = rng.choice(INSERTS)
    elif kind == 4:
        tokens.insert(index, rng.choice(INSERTS))
    elif kind == 5:
        names = [i for i, token in enumerate(tokens) if token in CLOCKS + LABELS + PROPS]
        tokens[rng.choice(names) if names else index] = rng.choice(RESERVED + STRUCTURAL)
    elif kind == 6:
        numbers = [i for i, token in enumerate(tokens) if token.isdigit()]
        tokens[rng.choice(numbers) if numbers else index] = rng.choice(REFUSED + (TOO_LONG, "0", "1", "00"))
    elif kind == 7:
        tokens.insert(index, rng.choice(("/* vector state */", "/* vvector state", "L:", "=C>")))
    else:
        sections = [i for i, token in enumerate(tokens) if token.endswith(":")]
        tokens.insert(index, tokens[rng.choice(sections)] if sections else "loc:")


def render(rng, tokens):
    """The text of the tokens with random separators; next to a bracket or a separator sign of the
    language there may be none."""
    noise = rng.choice((0.0, 0.1, 0.3))
    out = []
    for index, token in enumerate(tokens):
        out.append(token)
        after = tokens[index + 1:index + 2]
        if rng.random() < noise:
            out.append(rng.choice(SEPARATORS))
        elif not after or token in ("{", "}", "(", ")", ";", ",") or after[0] in ("{", "}", "(", ")", ";", ","):
            out.append(rng.choice(("", " ")))
        else:
            out.append(" ")
    return "".join(out).encode("utf-8")


def _spoil(rng, data):
    """The bytes with a byte-order mark in front, or a bad sequence somewhere."""
    if rng.random() < 0.1:
        data = b"\xef\xbb\xbf" + data
    if rng.random() < 0.08:
        cut = rng.randint(0, len(data))
        data = data[:cut] + rng.choice(BAD_BYTES) + data[cut:]
    return data


def single(seed):
    """A random file from a seed, as (name, bytes)."""
    rng = random.Random(seed)
    mode = rng.random()
    faulty = 0.4 <= mode < 0.75
    clocks = rng.sample(CLOCKS, rng.randint(0, 3))
    sync = rng.sample(LABELS, rng.choice((0, 1, 2)))
    labels = [label for label in LABELS if label not in sync]
    tokens = _File(rng, 0.06 if faulty else 0.0, clocks, sync, labels, PROPS).draw()
    if faulty and rng.random() < 0.05:
        tokens = tokens[:rng.randint(0, 6)] if rng.random() < 0.5 else []
    if mode >= 0.75:
        for _ in range(rng.randint(1, 2)):
            if tokens:
                change(rng, tokens)
    data = render(rng, tokens)
    if mode >= 0.4:
        data = _spoil(rng, data)
    name = rng.choice(("a-b.tg", "3x.tg", ".tg", "A B.tg")) if faulty and rng.random() < 0.08 else "A.tg"
    return name, data


def group(seed):
    """A random group of one to four files from a seed, as a list of (name, bytes). The names of the
    components, the clocks, the labels and the propositions come from small pools; most groups keep
    the clocks apart and give a synchronisation label two components."""
    rng = random.Random(seed)
    count = rng.choice((1, 2, 2, 2, 3, 3, 4))
    names = rng.sample(("A", "B", "C", "D", "true"), count)
    if count > 1 and rng.random() < 0.05:
        names[-1] = names[0]
    if rng.random() < 0.03:
        names[0] = "a-b"
    clocks = [[] for _ in names]
    for clock in rng.sample(("x", "y", "z", "u", "v"), 5):
        for index in rng.sample(range(count), 2 if count > 1 and rng.random() < 0.04 else 1):
            clocks[index].append(clock)
    sync = [[] for _ in names]
    used = [[] for _ in names]
    for label in rng.sample(("s", "t"), rng.choice((0, 1, 1, 2))):
        usual = count > 1 and rng.random() < 0.85
        declaring = 2 if usual else rng.randint(1, max(1, count - 1))
        chosen = rng.sample(range(count), declaring)
        for index in chosen:
            sync[index].append(label)
        if rng.random() < (0.05 if usual else 0.6):
            others = [index for index in range(count) if index not in chosen]
            used[rng.choice(others or chosen)].append(label)
    files = []
    for index, name in enumerate(names):
        labels = rng.sample(("m", "n", "k"), 2) + [label for label in used[index] if label not in sync[index]]
        props = ("P", "Q", "R", "m") if rng.random() < 0.03 else ("P", "Q", "R")
        tokens = _File(rng, 0.03 if rng.random() < 0.08 else 0.0, clocks[index], sync[index], labels,
                       rng.sample(props, len(props))).draw()
        if rng.random() < 0.05:
            change(rng, tokens)
        files.append(("%d/%s.tg" % (index, name), render(rng, tokens)))
    return files
