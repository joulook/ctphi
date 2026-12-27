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

"""An independent reader of Kronos component files (.tg), written from the lexical rules, the grammar
and the static checks of the supported subset, with the canonical dumps that the test-only Java
adapter also writes. It shares no code with the tool or with input_reader.py. It is a second reading
of the same rules, not a statement of how Kronos itself reads or composes such files.

Steps. *Parsing*: one file is decoded, split into tokens and parsed. An encoding error, a syntax
error, a number of more than 1000 digits and the marker of a file that Kronos generated each end the
file: the findings of its checks are dropped, and only the errors of parsing remain. A reserved word
taken as a name, an unsupported directive and a component name that is no identifier are reported
and reading goes on. *Per-file checks*: those that need this file only. *Checks across files*: names
of components, clocks, synchronisation labels, and names that are proposition and label; they run
only if every file was parsed, and they also use files with errors of their own.

Dump of one file, `dump(name, data)`: `file parsed` or `file failed`; `diag LINE:COLUMN CODE` for each
finding, sorted, `0:0` for one without a line; then `invalid` if the file has an error, otherwise
`component NAME`, the lists `clocks`, `channels`, `events` and `props`, one line
`location TEXT {PROPS} [BOUNDS]` for each location, `initial TEXT`, and one line
`edge SOURCE GUARD {EVENTS} CHANNEL {RESETS} TARGET` for each edge. `-` means none.

Dump of a group, `group_dump(files)`: for each file `file INDEX` and its dump; then `network skipped`
if a file was not parsed, otherwise `network accepted` or `network invalid`, the findings across files
as `diag INDEX LINE:COLUMN CODE`, and for an accepted network its lists, and for each component the
numbers of its names in the network and the direction of each of its channels.

Depth. Nothing here recurses on the input: guards are parsed and written with explicit stacks, so the
nesting of parentheses is limited only by memory.

Readings of cases that the rules do not state in so many words:
  1. A finding placed at a reserved word that was reported there is dropped, whatever it says about
     the construct around it: `fresh > 1` in an invariant gives the reserved word only. A finding of
     the construct at another token stands.
  2. A reserved word on an edge is no label: it does not count towards two synchronisation labels.
  3. `TRUE` and `FALSE`, in either spelling, are constants where an atom of a guard begins; elsewhere
     in a guard or reset where a name is needed they are taken as names.

`facts` of a result names the situations met, so that a test can assert what its inputs cover."""

import bisect
import re

MAX_DIGITS = 1000
STRUCTURAL = frozenset(("RESET", "goto", "and", "or"))
CONSTANTS = {"TRUE": "true", "true": "true", "FALSE": "false", "false": "false"}
RESERVED = STRUCTURAL | frozenset(CONSTANTS) | {"init", "fresh"}
HEADERS = ("#locs", "#states", "#trans", "#clocks", "#sync")
OTHER_SPELLING = {"#locs": "#states", "#states": "#locs"}
COMPARISONS = ("<", "<=", "=", ">=", ">")
MARKER = "vector state"

_LINE_END = re.compile(r"\r\n|\n|\r")
_SPACE = re.compile(r"[ \t\r\n]*+")
_IDENTIFIER = re.compile(r"[A-Za-z_][A-Za-z0-9_]*")
_TOKEN = re.compile(
    r"(?P<section>(?:loc|state|prop|invar|trans):(?!=))"
    r"|(?P<product>L:(?!=)|=C>)"
    r"|(?P<word>[A-Za-z_][A-Za-z0-9_]*+)"
    r"|(?P<directive>#[A-Za-z_][A-Za-z0-9_]*+)"
    r"|(?P<nat>[0-9]++(?![A-Za-z0-9_.]))"
    r"|(?P<decimal>[0-9]++(?:\.[0-9]*+)?+(?:[eE][+-]?[0-9]++)?+(?![A-Za-z0-9_.]))"
    r"|(?P<symbol>=>|<=|>=|:=|[<>=+\-{}();,])")


class _End(Exception):
    """An error that ends the file, at an index of its text."""

    def __init__(self, code, index):
        super().__init__(code)
        self.code = code
        self.index = index


class _Tokens:
    """The tokens of a file, found one at a time and only when asked for, so that a token is judged
    before anything after it is looked at. A token is (kind, text, index)."""

    def __init__(self, data):
        if data.startswith(b"\xef\xbb\xbf"):
            data = data[3:]
        try:
            self.text = data.decode("utf-8")
            self.broken = False
        except UnicodeDecodeError as error:
            self.text = data[:error.start].decode("utf-8")
            self.broken = True
        self.starts = [0] + [match.end() for match in _LINE_END.finditer(self.text)]
        self.index = 0
        self.next = None
        self.comments = []

    def position(self, index):
        line = bisect.bisect_right(self.starts, index)
        return line, index - self.starts[line - 1] + 1

    def peek(self):
        if self.next is None:
            self.next = self._find()
        return self.next

    def take(self):
        token = self.peek()
        self.next = None
        return token

    def _stop(self, code, index):
        """Ends the file at the end of the readable text: at a bad byte, or as given."""
        raise _End("E-TG-ENCODING", len(self.text)) if self.broken else _End(code, index)

    def _find(self):
        text = self.text
        while True:
            self.index = _SPACE.match(text, self.index).end()
            if not text.startswith("/*", self.index):
                break
            self._comment()
        start = self.index
        if start == len(text):
            if self.broken:
                self._stop(None, start)
            return "end", "", start
        match = _TOKEN.match(text, start)
        if match is None:
            raise _End("E-TG-SYNTAX", start)
        if match.lastgroup == "product":
            raise _End("E-TG-PRODUCT", start)
        self.index = match.end()
        return match.lastgroup, match.group(), start

    def _comment(self):
        start = self.index
        close = self.text.find("*/", start + 2)
        stop = len(self.text) if close < 0 else close
        if self.text.find(MARKER, start + 2, stop) >= 0:
            raise _End("E-TG-PRODUCT", start)
        if close < 0:
            self._stop("E-TG-SYNTAX", start)
        self.index = close + 2
        body = _LINE_END.findall(self.text, start, close)
        if "\r" in body:
            self.comments.append(("CR", start))
        if "\r\n" in body:
            self.comments.append(("CR LF", start))
        if not self.text[start:close].isascii():
            self.comments.append(("non-ASCII", start))


class _Names:
    """A table of names in the order of their first occurrence, each with its position."""

    def __init__(self):
        self.first = {}

    def add(self, name, position):
        """True if the name is new."""
        if name in self.first:
            return False
        self.first[name] = position
        return True

    def __contains__(self, name):
        return name in self.first

    def __iter__(self):
        return iter(self.first)


class Component:
    """What one file gives: the findings as (line, column, code), the names with their positions, the
    locations as [text, propositions, bounds] and the edges as [source, guard, events, channel,
    resets, target]."""

    def __init__(self, name, data):
        base = name.rsplit("/", 1)[-1]
        self.name = base[:-3] if base.endswith(".tg") else base
        self.facts = set()
        self.parsed = True
        self.clocks = _Names()
        self.sync = _Names()
        self.labels = _Names()
        self.props = _Names()
        self.locations = []
        self.edges = []
        self.initial = None
        self._given = []
        self._held = []
        self._reserved = set()
        self._counts = {}
        self._seen = set()
        self._clock_names = 0
        self._numbers = {}
        self._marks = []
        self._gotos = []
        self._first_section = None
        self._nodes = []
        self._tokens = _Tokens(data)
        if not _IDENTIFIER.fullmatch(self.name):
            self._given.append((0, 0, "E-TG-NAME"))
            self.facts.add("E-TG-NAME no identifier")
        try:
            self._file()
            self._end_checks()
            self.findings = sorted(self._given + self._held)
        except _End as end:
            self.parsed = False
            if self._held:
                self.facts.add("dropped before " + end.code)
            self.findings = sorted(self._given + [self._tokens.position(end.index) + (end.code,)])
        self.valid = not any(code.startswith("E-") for _, _, code in self.findings)
        for kind, index in self._tokens.comments:
            if any(finding[:2] > self._tokens.position(index) for finding in self.findings):
                self.facts.add("comment with " + kind)

    # Findings and tokens.

    def _hold(self, token, code, form=None):
        """Records a finding of a per-file check at a token, unless a reserved word is reported there."""
        if token[2] in self._reserved:
            self.facts.add("reserved word suppresses another finding")
            return
        self._held.append(self._tokens.position(token[2]) + (code,))
        self.facts.add(code + " " + form if form else code)

    def _peek(self):
        return self._tokens.peek()

    def _at(self, *texts):
        kind, text, _ = self._peek()
        return kind not in ("nat", "decimal", "end") and text in texts

    def _fail(self):
        raise _End("E-TG-SYNTAX", self._peek()[2])

    def _expect(self, text):
        if not self._at(text):
            self._fail()
        return self._tokens.take()

    def _number(self):
        """Takes a number: its token and its value."""
        token = self._peek()
        if token[0] != "nat":
            self._fail()
        if len(token[1]) > MAX_DIGITS:
            raise _End("E-TG-NUMBER", token[2])
        return self._tokens.take(), int(token[1])

    def _reserve(self, token):
        """True, with its error, if the word taken as a name is reserved."""
        if token[1] not in RESERVED:
            return False
        self._reserved.add(token[2])
        self._given.append(self._tokens.position(token[2]) + ("E-TG-RESERVED",))
        return True

    # Headers.

    def _file(self):
        while self._peek()[0] == "directive":
            self._header()
        while self._at("loc:", "state:"):
            self._location()
        if self._peek()[0] != "end":
            if self._peek()[0] == "section":
                self.facts.add("section out of order")
            self._fail()

    def _header(self):
        token = self._tokens.take()
        word = token[1]
        if word not in HEADERS:
            self._given.append(self._tokens.position(token[2]) + ("E-TG-DIRECTIVE",))
            self.facts.add("E-TG-DIRECTIVE unsupported")
            while self._peek()[0] not in ("directive", "section", "end"):
                self._tokens.take()
            return
        ignored = True
        if word in self._seen:
            self._hold(token, "E-TG-DIRECTIVE", "twice")
        elif OTHER_SPELLING.get(word) in self._seen:
            self._hold(token, "E-TG-DIRECTIVE", "two spellings")
        else:
            ignored = False
        self._seen.add(word)
        if word != "#sync" and (word != "#clocks" or self._peek()[0] == "nat"):
            count, value = self._number()
            if not ignored:
                self._counts["#locs" if word == "#states" else word] = (count, value)
        if word in ("#clocks", "#sync"):
            self._name_list(self.clocks if word == "#clocks" else self.sync, word, ignored)

    def _name_list(self, table, word, ignored):
        written = set()
        while self._peek()[0] == "word":
            token = self._tokens.take()
            name = token[1]
            if word == "#clocks" and not ignored:
                self._clock_names += 1
            repeated = name in written
            written.add(name)
            if ignored and repeated:
                self.facts.add("repeated directive ignores duplicate names")
            if self._reserve(token):
                if name in STRUCTURAL:
                    self.facts.add(name + " in a name list")
                if repeated:
                    self.facts.add("reserved word suppresses another finding")
            elif not ignored and not table.add(name, self._tokens.position(token[2])):
                self._hold(token, "E-TG-DUP")

    # Locations.

    def _location(self):
        section = self._tokens.take()
        if self._first_section is None:
            self._first_section = section
        token, number = self._number()
        if number in self._numbers:
            self._hold(token, "E-TG-LOC", "twice")
        else:
            self._numbers[number] = token
        location = [str(number), set(), []]
        self.locations.append(location)
        if self._at("prop:"):
            self._tokens.take()
            self._propositions(number, location[1])
        if self._at("invar:"):
            self._tokens.take()
            self._guard(location[2])
        if self._at("trans:"):
            self._tokens.take()
            while self._peek()[0] == "word" or self._at("("):
                self._edge(str(number))

    def _propositions(self, number, props):
        written = set()
        while self._peek()[0] == "word":
            token = self._tokens.take()
            name = token[1]
            if name != "init" and self._reserve(token):
                if name in STRUCTURAL:
                    self.facts.add(name + " in a name list")
                continue
            if name in written:
                self._hold(token, "W-TG-LIST-DUP", "proposition")
            elif name == "init":
                self._marks.append((number, token))
            else:
                props.add(name)
                self.props.add(name, self._tokens.position(token[2]))
            written.add(name)

    # Guards, invariants and edges.

    def _name(self):
        """Takes a name in an invariant or an edge, where the structural words are no names."""
        token = self._peek()
        if token[0] != "word":
            self._fail()
        if token[1] in STRUCTURAL:
            self.facts.add(token[1] + " for a name in an edge")
            self._fail()
        self._tokens.take()
        self._reserve(token)
        return token

    def _clock(self, token):
        if token[1] not in self.clocks:
            self._hold(token, "E-TG-CLOCK-UNDECLARED")

    def _node(self, node):
        self._nodes.append(node)
        return len(self._nodes) - 1

    def _guard(self, bounds=None):
        """Parses a guard and returns its node. With `bounds` it is an invariant: its atoms are
        checked and its upper bounds appended there."""
        # A frame, one for each open parenthesis: the disjunction and the conjunction so far.
        frames = [[None, None]]
        while True:
            while self._at("("):
                self._tokens.take()
                frames.append([None, None])
            node = self._atom(bounds)
            group = False
            while True:
                frame = frames[-1]
                if group and bounds is None:
                    self._regroup(frame, node)
                frame[1] = node if frame[1] is None else self._node(("and", frame[1], node))
                if self._at("and"):
                    self._tokens.take()
                    break
                mixed = self._at("or") or frame[0] is not None
                if mixed and self._nodes[frame[1]][0] == "and" and not (group and frame[1] == node):
                    self.facts.add("guard with or and and" if bounds is None else "invariant with or")
                frame[0] = frame[1] if frame[0] is None else self._node(("or", frame[0], frame[1]))
                frame[1] = None
                if self._at("or"):
                    token = self._tokens.take()
                    if bounds is not None:
                        self._hold(token, "E-TG-INVARIANT", "or")
                    break
                if len(frames) == 1:
                    return frame[0]
                self._expect(")")
                node = frames.pop()[0]
                group = True

    def _regroup(self, frame, node):
        """Notes a parenthesised operand without whose parentheses the tree would differ."""
        operator = self._nodes[node][0]
        if (operator == "or" and (frame[0] is not None or frame[1] is not None or self._at("and"))
                or operator == "and" and frame[1] is not None):
            self.facts.add("guard changed by parentheses")

    def _atom(self, bounds):
        first = self._peek()
        if first[0] == "word" and first[1] in CONSTANTS:
            self._tokens.take()
            constant = CONSTANTS[first[1]]
            if bounds is not None and constant == "false":
                self._hold(first, "E-TG-INVARIANT", "false")
            return self._node((constant,))
        self._name()
        self._clock(first)
        diagonal = self._at("-")
        if diagonal:
            self._tokens.take()
            self._clock(self._name())
        if not self._at(*COMPARISONS):
            self._fail()
        comparison = self._tokens.take()[1]
        start = self._peek()
        value = self._constant()
        lower = comparison in (">", ">=") or comparison == "=" and value not in (None, 0)
        if diagonal:
            self._hold(first, "E-TG-DIAGONAL")
            if value is None or bounds is not None and lower:
                self.facts.add("diagonal suppresses constant or invariant finding")
            return self._node(("diagonal",))
        if value is None:
            self._hold(start, "E-TG-CONST")
        if bounds is None:
            self.facts.add("guard " + comparison)
        elif lower:
            self._hold(first, "E-TG-INVARIANT", "atom")
            if value is None:
                self.facts.add("invariant operator and constant are checked separately")
        elif value is not None:
            if comparison == "=":
                self.facts.add("invariant x = 0")
            bounds.append("%s%s%d" % (first[1], "<" if comparison == "<" else "<=", value))
        return self._node(("%s%s%s" % (first[1], comparison, value),))

    def _constant(self):
        """Takes a constant: its value, or None for a signed or decimal one."""
        if self._peek()[0] == "nat":
            return self._number()[1]
        if self._at("-", "+"):
            self._tokens.take()
            if self._peek()[0] == "nat":
                self._number()
                return None
        if self._peek()[0] != "decimal":
            self._fail()
        self._tokens.take()
        return None

    def _edge(self, source):
        guard = self._guard()
        self._expect("=>")
        events = {}
        joined = []
        while not self._at(";"):
            token = self._name()
            label = token[1]
            if label in RESERVED:
                if label in events:
                    self.facts.add("reserved word suppresses another finding")
            elif label in events:
                self._hold(token, "W-TG-LIST-DUP", "label")
            else:
                self.labels.add(label, self._tokens.position(token[2]))
                if label in self.sync:
                    joined.append(label)
                    if len(joined) == 2:
                        self._hold(token, "E-TG-SYNC-MULTI")
            events[label] = True
        self._expect(";")
        resets = self._reset()
        self._expect(";")
        self._expect("goto")
        token, target = self._number()
        self._gotos.append((token, target))
        self.edges.append([source, guard, set(events), joined[0] if joined else "-", resets, str(target)])

    def _reset(self):
        resets = set()
        if self._at(";"):
            self.facts.add("reset empty")
            return resets
        if self._at("RESET"):
            self._tokens.take()
            self._expect("{")
            separators = set()
            if not self._at("}"):
                self._reset_clock(self._name(), resets)
                while not self._at("}"):
                    comma = self._at(",")
                    if comma:
                        self._tokens.take()
                    separators.add("commas" if comma else "spaces")
                    self._reset_clock(self._name(), resets)
            self._expect("}")
            self.facts.update("RESET with " + separator for separator in separators)
            if not separators:
                self.facts.add("RESET of one" if resets else "RESET of none")
            return resets
        refused = set()
        count = 0
        while True:
            token = self._name()
            count += 1
            self._expect(":=")
            if self._peek()[0] == "word":
                value = None
                self._clock(self._name())
            else:
                signed = self._peek()[0] != "nat"
                value = self._constant()
                if signed:
                    self.facts.add("assignment suppresses constant finding")
            if value == 0:
                if token[1] in refused:
                    self.facts.add("refused assignment does not count as a reset")
                self._reset_clock(token, resets)
            else:
                self._clock(token)
                self._hold(token, "E-TG-ASSIGN")
                if token[1] in resets:
                    self.facts.add("refused assignment does not count as a reset")
                refused.add(token[1])
            if not self._at(","):
                break
            self._tokens.take()
        self.facts.add("assignment" if count == 1 else "assignments")
        return resets

    def _reset_clock(self, token, resets):
        self._clock(token)
        if token[1] in resets:
            self._hold(token, "W-TG-RESET-DUP")
        resets.add(token[1])

    # The checks at the end of a file.

    def _end_checks(self):
        if not self.locations:
            self._hold(self._peek(), "E-TG-EMPTY")
            self.facts.add("empty component suppresses initial-location finding")
        else:
            self._find_initial()
        for token, target in self._gotos:
            if target not in self._numbers:
                self._hold(token, "E-TG-LOC", "goto")
        written = {"#locs": len(self.locations), "#trans": len(self.edges), "#clocks": self._clock_names}
        for word, (token, value) in self._counts.items():
            if value != written[word]:
                self._hold(token, "W-TG-COUNT")
        for label, position in self.sync.first.items():
            if label not in self.labels:
                self._held.append(position + ("W-TG-SYNC-UNUSED",))
                self.facts.add("W-TG-SYNC-UNUSED")

    def _find_initial(self):
        marked = {}
        for number, token in self._marks:
            if number in marked:
                self.facts.add("repeated location counts once as an initial location")
            marked.setdefault(number, token)
        if len(marked) > 1:
            self._hold(list(marked.values())[1], "E-TG-INIT", "many")
        elif marked:
            self.initial = str(next(iter(marked)))
        elif 0 in self._numbers:
            self.initial = "0"
        else:
            self._hold(self._first_section, "E-TG-INIT", "none")

    # The dump.

    def lines(self):
        out = ["file parsed" if self.parsed else "file failed"]
        out += ["diag %d:%d %s" % finding for finding in self.findings]
        if not self.valid:
            return out + ["invalid"]
        out += ["component " + self.name, _list("clocks", self.clocks), _list("channels", self.sync),
                _list("events", self.labels), _list("props", self.props)]
        out += ["location %s %s [%s]" % (text, _set(props), ",".join(bounds))
                for text, props, bounds in self.locations]
        out.append("initial " + self.initial)
        out += ["edge %s %s %s %s %s %s"
                % (source, self._guard_text(guard), _set(events), channel, _set(resets), target)
                for source, guard, events, channel, resets, target in self.edges]
        return out

    def _guard_text(self, root):
        if self._nodes[root] == ("true",):
            return "-"
        text = []
        work = [root]
        while work:
            item = work.pop()
            if isinstance(item, str):
                text.append(item)
                continue
            node = self._nodes[item]
            text.append(node[0])
            if len(node) == 3:
                text.append("(")
                work += [")", node[2], ",", node[1]]
        return "".join(text)


def _list(keyword, items):
    return " ".join([keyword, *map(str, items)])


def _set(names):
    return "{" + ",".join(sorted(names)) + "}"


class Network:
    """The checks across the files of a group, given as (name, bytes), and the network they form.
    `findings` are (index, line, column, code); `accepted` is None if a file was not parsed."""

    def __init__(self, files):
        self.components = [Component(name, data) for name, data in files]
        self.facts = set().union(*(component.facts for component in self.components))
        self.findings = []
        self.accepted = None
        if not all(component.parsed for component in self.components):
            return
        self._names()
        self._clocks()
        self._labels()
        self._clashes()
        self.findings.sort()
        self.accepted = (all(component.valid for component in self.components)
                         and not any(finding[3].startswith("E-") for finding in self.findings))

    def _add(self, index, position, code):
        self.findings.append((index, *position, code))
        self.facts.add(code)

    def _names(self):
        seen = set()
        for index, component in enumerate(self.components):
            if component.name in seen:
                self._add(index, (0, 0), "E-TG-NAME")
                self.facts.add("E-TG-NAME twice")
            seen.add(component.name)

    def _clocks(self):
        declared = set()
        for index, component in enumerate(self.components):
            for clock, position in component.clocks.first.items():
                if clock in declared:
                    self._add(index, position, "E-TG-CLOCK-DUP")
            declared.update(component.clocks)

    def _labels(self):
        declarers = {}
        users = {}
        for index, component in enumerate(self.components):
            for label in component.sync:
                declarers.setdefault(label, []).append(index)
            for label in component.labels:
                users.setdefault(label, []).append(index)
        for label in declarers | users:
            declaring = declarers.get(label, [])
            using = users.get(label, [])
            outside = [index for index in using if index not in declaring]
            if len(declaring) > 2:
                self._add(declaring[2], self.components[declaring[2]].sync.first[label], "E-TG-SYNC-ARITY")
                if outside:
                    self.facts.add("channel arity suppresses mixed-declaration finding")
            elif declaring and outside:
                for index in outside:
                    self._add(index, self.components[index].labels.first[label], "E-TG-SYNC-MIXED")
                if len(declaring) == 1 and len(using) > len(outside):
                    self.facts.add("mixed declaration suppresses missing-partner finding")
            elif len(declaring) == 1 and using:
                self._add(declaring[0], self.components[declaring[0]].sync.first[label], "E-TG-SYNC-ALONE")
            elif not declaring and len(using) > 1:
                self._add(using[1], self.components[using[1]].labels.first[label], "W-TG-LOCAL-SHARED")
            elif len(declaring) == 2 and len(using) == 2:
                self.facts.add("handshake")

    def _clashes(self):
        labels = set().union(*(component.labels for component in self.components))
        seen = set()
        for index, component in enumerate(self.components):
            for name, position in component.props.first.items():
                if name in labels and name not in seen:
                    self._add(index, position, "E-TG-NAME-CLASH")
                seen.add(name)

    def lines(self):
        out = []
        for index, component in enumerate(self.components):
            out += ["file %d" % index, *component.lines()]
        if self.accepted is None:
            return out + ["network skipped"]
        out.append("network accepted" if self.accepted else "network invalid")
        out += ["diag %d %d:%d %s" % finding for finding in self.findings]
        if not self.accepted:
            return out
        numbers = {}
        for kind in ("clocks", "channels", "events", "props"):
            table = numbers[kind] = {}
            for component in self.components:
                for name in component_table(component, kind):
                    table.setdefault(name, len(table))
            out.append(_list(kind, table))
        sent = set()
        for index, component in enumerate(self.components):
            for kind, table in numbers.items():
                local = [table[name] for name in component_table(component, kind)]
                if local != list(range(len(local))):
                    self.facts.add("map that is not the identity")
                out.append(_list("map %d %s" % (index, kind), local))
            out.append(_list("directions %d" % index,
                             ["receive" if channel in sent else "send" for channel in component.sync]))
            sent.update(component.sync)
        return out


def component_table(component, kind):
    """The names of a component of one kind, in the order of its own numbering."""
    return {"clocks": component.clocks, "channels": component.sync, "events": component.labels,
            "props": component.props}[kind]


def dump(name, data):
    """The canonical dump of one file, given by its name, whose last part names the component."""
    return Component(name, data).lines()


def group_dump(files):
    """The canonical dump of a group of files, each given as (name, bytes)."""
    return Network(files).lines()
