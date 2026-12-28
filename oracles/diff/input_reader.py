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

"""An independent reader of model and property files (.ctm and .ctp), written from the grammar, the
lexical rules and the static checks of the languages, and the canonical dumps that the Java readers'
test-only dump writer also writes.

Phases. Reading a file is parsing (decode, tokenize, parse; an encoding error, a syntax error or a
number of more than 1000 written digits ends the file, while a reserved word where a name is
required and an `rdtg` declaration are reported and reading goes on) and, when parsing
reaches the end of the file, the per-file static checks (those that need that file only). The
cross-file checks run over a group of files, only when every file was parsed: declaration names
across model files, the model of each check
(`on`), and the names and options of each check against its dtg. Availability and fragment refusals
are not part of this reader.

Per-file dump, `dump(data, suffix)`:
  - `file parsed` or `file failed`;
  - every parsing diagnostic and, if parsed, every diagnostic of the per-file static checks
    (warnings too), as `diag LINE:COLUMN CODE`, sorted by line, column and code (the code as a
    plain string);
  - if parsed, the tree: each dtg with its states, labels and edges (or `invalid NAME` for a
    declaration with an error of its own), each network as below (or `invalid NAME`), each rdtg only
    by its name, and each check with its model, options and formula, keeping the written structure.

Network dump: `network NAME`; for each automaton `locations named` (its locations have names, not
numbers), `component NAME`, the lists `clocks`, `channels`, `events` and `props` of the names that it
uses, in the order of their first use in it (it has no propositions), `location NAME {} [BOUNDS]` for
each location, `initial NAME`, and `edge SOURCE GUARD {EVENTS} CHANNEL {RESETS} TARGET` for each edge;
then the lists `clocks`, `channels`, `events` and `props` of the network, those of the automata in
their order and then the declared names that no automaton uses, and for each automaton the numbers in
them of the names in its own lists, as `map INDEX KIND NUMBERS`. A set is written in code-point order;
`-` means none; the channel is followed by `!` or `?`; a guard is written in prefix form without spaces.

Names of a network. Events, clocks, channels, automata and locations are separate kinds; only a
location may not have the name of an event. The names of a kind differ in the whole network, also the
locations of two automata. A name that is refused as a declaration is still declared.

Cross-file dump, `group_dump(files)`, for model files followed by one property file: `skipped` if
any file failed parsing, otherwise the cross-file diagnostics as `diag INDEX LINE:COLUMN CODE`,
where INDEX is the 0-based position of the file in the list, sorted by index, line, column and code.

Overlaps. A name occurrence that has a reserved-word diagnostic gets no other diagnostic in any
phase, and as a declaration it still counts as declared. The first occurrence of a repeated option
is the effective one for every other rule; a repeated `budget` pair is reported and otherwise
ignored. A check whose `on` does not resolve, or resolves to an unavailable declaration, gets no
other cross-file diagnostic.

Depth. Nothing in the reader recurses on the input: the Boolean formulas of checks and of clauses
are parsed with explicit stacks and their text is written by an explicit traversal, so the nesting
of formulas is limited only by memory. Numbers are compared as digit strings.

Number length. A number, a negative number or a location may have at most 1000 written digits,
leading zeros included (the `-` and the name before the `@` not counted). Where the parser takes
such a token, after the grammar admitted it, a longer one ends the file with E-CTM-NUMBER or
E-CTP-NUMBER at its first character, as a syntax error does. A long number where the grammar
admits none is a syntax error; the body of an unavailable declaration takes no number.

Choices for cases the rules state only through their examples:
  1. A declaration whose name was declared earlier in the same model file is invalid, so a dtg
     declaration of that kind is dumped as invalid, also when its E-CTM-NAME-DUP is not given
     because the name is a reserved word. A name repeated across files is a cross-file diagnostic
     and does not change the per-file tree.
  2. A `budget` that repeats an earlier pair of its check, an equal pair included, gets only the
     repeat (E-CTP-OPTION); it is ignored for every other rule, the cross-file checks included.
  3. The reserved-word overlap concerns the occurrence only. A diagnostic of the same construct at
     another token is still given: an equal `budget` pair of reserved words (at `budget`), a `#`
     atom naming a reserved word (at `#`), `strongsync` with one event (at the keyword).
  4. Only options with an error of their own are excluded as sources of unknown values for
     `kleene`; a member with an error of its own (`strongsync(a,a;0)`) still needs a precheck.
  5. `strongsync`: "fewer than two events" counts the written events; with two or more, every
     occurrence of an event already written earlier in the list gets E-CTP-MEMBER-EVENTS.
  6. A proposition that is also an event gets E-CTM-EVENT-PROP at each of its occurrences in
     `props`, and never E-CTM-DUP. States form a name space of their own, apart from events and
     propositions. In the cross-file checks such a name is an event of the dtg.
  7. (Settled by the rule that a reserved word is never a name.) In the formula of a clause `true`
     and `false` are constants; `fresh` there gets E-CTP-RESERVED and nothing else; any other
     identifier is a proposition name, which the cross-file checks check against the dtg.
  8. When `on` is omitted, the declarations of all model files are counted by distinct name, of
     every kind and whatever the name (a reserved word or an unavailable declaration included).
     E-CTP-ON at a check name that is a reserved word is not given.
  9. The E-CTP-OPTION-CONTEXT of `budget` without `backend lbl` or `backend both` is at the first
     `budget` written in the check, also when that `budget` has an error of its own.
 10. `reaction_local` is a causal member: on a dtg it gets E-CTP-CAUSAL at its keyword.
"""

RESERVED = frozenset({"true", "false", "fresh"})
MAX_DIGITS = 1000
PUNCTUATION = set("{}()[];,:!?#<>")
OPERATORS = ("->", "<=", ">=", "==", "!=", "&&", "||", ":=")
OPTIONS = ("time", "backend", "budget", "kleene", "lms", "reference", "names")
CAUSAL = frozenset({"ec", "reaction", "age", "outsync", "insync", "reaction_local"})
PRECHECKED = frozenset({"strongsync", "repetition0", "sporadic0", "periodic0"})


def _number(digits):
    """The decimal value of a run of digits, without leading zeros."""
    return digits.lstrip("0") or "0"


def _greater(a, b):
    """Whether the integer written a (normalised: no leading zeros, `-` only before a nonzero value)
    is greater than the integer written b, for numbers of any length."""
    negative_a, negative_b = a.startswith("-"), b.startswith("-")
    if negative_a != negative_b:
        return negative_b
    key_a, key_b = (len(a.lstrip("-")), a.lstrip("-")), (len(b.lstrip("-")), b.lstrip("-"))
    return key_a < key_b if negative_a else key_a > key_b


def _id_start(c):
    return c.isascii() and (c.isalpha() or c == "_")


def _id_part(c):
    return c.isascii() and (c.isalnum() or c == "_")


class Stop(Exception):
    """An error that ends the reading of a file, at a position."""

    def __init__(self, code, line, column):
        super().__init__(code)
        self.code = code
        self.line = line
        self.column = column


class Token:
    """A token: its kind (ID, NAT, INT, -inf, LOC, $x, an operator or a punctuation character, or
    EOF), its text and its position. Tokens compare by identity: each is one occurrence. A number,
    a negative number and a location also have the count of their written digits, leading zeros
    included (the `-` and the name before the `@` not counted)."""

    def __init__(self, kind, text, line, column, digits=0):
        self.kind = kind
        self.text = text
        self.line = line
        self.column = column
        self.digits = digits


class Lexer:
    """Reads the tokens of a decoded text one at a time. The text may end at a bad byte, in which
    case reaching its end is an encoding error at that point."""

    def __init__(self, text, bad, suffix):
        self.text = text
        self.bad = bad
        self.suffix = suffix
        self.i = 0
        self.line = 1
        self.column = 1
        # A word before an `@` whose digits run into a letter or `_` is a token of its own; the
        # malformed rest, from the `@`, is the next token.
        self.malformed = False

    def _peek(self, k=0):
        j = self.i + k
        if j < len(self.text):
            return self.text[j]
        if self.bad:
            if k > 0:
                return ""
            raise Stop("E-" + self.suffix + "-ENCODING", *self._position_at(min(j, len(self.text))))
        return ""

    def _position_at(self, j):
        line, column = self.line, self.column
        k = self.i
        while k < j:
            c = self.text[k]
            if c == "\n" or c == "\r" and not (k + 1 < len(self.text) and self.text[k + 1] == "\n"):
                line, column = line + 1, 1
            elif c != "\r":
                column += 1
            k += 1
        return line, column

    def _advance(self, n):
        line, column = self._position_at(self.i + n)
        self.i += n
        self.line, self.column = line, column

    def _error(self):
        raise Stop("E-" + self.suffix + "-SYNTAX", self.line, self.column)

    def next(self):
        """Returns the next token, or raises Stop."""
        if self.malformed:
            self._error()
        while True:
            c = self._peek()
            if c in (" ", "\t", "\n"):
                self._advance(1)
            elif c == "\r":
                if self.i + 1 < len(self.text) and self.text[self.i + 1] == "\n":
                    self._advance(2)
                else:
                    self._advance(1)
            elif c == "/" and self._peek(1) == "/":
                while self._peek() not in ("", "\n", "\r"):
                    self._advance(1)
            else:
                break
        line, column = self.line, self.column
        c = self._peek()
        if c == "":
            return Token("EOF", "", line, column)
        if _id_start(c):
            n = 1
            while _id_part(self._peek(n)):
                n += 1
            if self._peek(n) == "@" and self._peek(n + 1).isascii() and self._peek(n + 1).isdigit():
                m = n + 1
                while self._peek(m).isascii() and self._peek(m).isdigit():
                    m += 1
                if _id_part(self._peek(m)):
                    text = self.text[self.i:self.i + n]
                    self._advance(n)
                    self.malformed = True
                    return Token("ID", text, line, column)
                text = self.text[self.i:self.i + n] + "@" + _number(self.text[self.i + n + 1:self.i + m])
                self._advance(m)
                return Token("LOC", text, line, column, m - n - 1)
            text = self.text[self.i:self.i + n]
            self._advance(n)
            return Token("ID", text, line, column)
        if c.isascii() and c.isdigit():
            n = self._digits(0)
            text = self.text[self.i:self.i + n]
            self._advance(n)
            return Token("NAT", _number(text), line, column, n)
        if c == "-":
            nxt = self._peek(1)
            if nxt == ">":
                self._advance(2)
                return Token("->", "->", line, column)
            if nxt.isascii() and nxt.isdigit():
                n = self._digits(1)
                value = _number(self.text[self.i + 1:self.i + n])
                self._advance(n)
                return Token("INT", value if value == "0" else "-" + value, line, column, n - 1)
            if self._peek(1) == "i" and self._peek(2) == "n" and self._peek(3) == "f" and not _id_part(self._peek(4)):
                self._advance(4)
                return Token("-inf", "-inf", line, column)
            self._error()
        if c == "$":
            if self._peek(1) == "x" and not _id_part(self._peek(2)):
                self._advance(2)
                return Token("$x", "$x", line, column)
            self._error()
        two = c + self._peek(1) if c in "-<>=!&|:" else c
        if two in OPERATORS:
            self._advance(2)
            return Token(two, two, line, column)
        if c in PUNCTUATION:
            self._advance(1)
            return Token(c, c, line, column)
        self._error()

    def _digits(self, start):
        n = start
        while self._peek(n).isascii() and self._peek(n).isdigit():
            n += 1
        if _id_part(self._peek(n)):
            self._error()
        return n


def _decode(data):
    """Returns the text before the first bad byte, whether there is one, after skipping a leading
    byte-order mark."""
    if data.startswith(b"\xef\xbb\xbf"):
        data = data[3:]
    try:
        return data.decode("utf-8"), False
    except UnicodeDecodeError as error:
        return data[:error.start].decode("utf-8"), True


def _text(tree):
    """The dump text of a Boolean formula tree, written without recursion. A tree is a string (an
    atom), ("not", child), or ("and" or "or", left, right)."""
    out = []
    stack = [tree]
    while stack:
        node = stack.pop()
        if isinstance(node, str):
            out.append(node)
        elif node[0] == "not":
            out.append("(not ")
            stack.append(")")
            stack.append(node[1])
        else:
            out.append("(" + node[0] + " ")
            stack.append(")")
            stack.append(node[2])
            stack.append(" ")
            stack.append(node[1])
    return "".join(out)


# ---------- the results of reading ----------

class Declaration:
    """A declaration of a .ctm file: its kind (dtg, network or rdtg), keyword and name tokens and,
    for a dtg, the tokens of its parts."""

    def __init__(self, kind, keyword, name):
        self.kind = kind
        self.keyword = keyword
        self.name = name
        self.events = []
        self.props = []
        self.states = []    # (name token, [label tokens])
        self.edges = []     # (source token, target token, '[' token, lower token, upper token or None for inf)
        self.init = None
        self.valid = True

    def lines(self):
        """The dump lines of the declaration."""
        if self.kind != "dtg":
            return ["unavailable %s %s" % (self.kind, self.name.text)]
        if not self.valid:
            return ["invalid " + self.name.text]
        events = list(dict.fromkeys(token.text for token in self.events))
        props = [text for text in dict.fromkeys(token.text for token in self.props) if text not in events]
        labels = {}
        for state, label in self.states:
            labels.setdefault(state.text, [token.text for token in label])
        lines = ["dtg " + self.name.text, " ".join(["events"] + events), " ".join(["props"] + props)]
        for state, label in labels.items():
            lines.append("state %s {%s}" % (state, " ".join(sorted(set(label)))))
        for state in labels:
            for source, target, _, lower, upper in self.edges:
                if source.text == state:
                    lines.append("edge %s %s %s %s" % (source.text, target.text, lower.text,
                                                       upper.text if upper else "inf"))
        lines.append("init " + self.init.text)
        return lines


class Automaton:
    """An automaton of a network as it is written, all names as tokens: its locations, each with its
    bounds (clock, sign, number); its initial location; and its edges."""

    def __init__(self, name):
        self.name = name
        self.locations = []  # (name token, [(clock token, "<" or "<=", number token)])
        self.init = None
        self.edges = []

    def clock_uses(self):
        """The clock tokens in the order written, those of a repeated location left out."""
        seen = set()
        for location, bounds in self.locations:
            if location.text not in seen:
                yield from (clock for clock, _, _ in bounds)
            seen.add(location.text)
        for edge in self.edges:
            yield from edge.guard_clocks
            yield from edge.resets


class NetworkEdge:
    """An edge of an automaton: the tokens of its locations, its guard as a tree of `_text` with its
    clock tokens, its channel token and sign, and the tokens of its two lists."""

    def __init__(self, source, target):
        self.source = source
        self.target = target
        self.guard = None
        self.guard_clocks = []
        self.channel = None
        self.sign = ""
        self.resets = []
        self.emissions = []


class NetworkText(Declaration):
    """A network declaration as it is written; the inherited `events` are its events."""

    def __init__(self, keyword, name):
        super().__init__("network", keyword, name)
        self.clocks = []
        self.channels = []
        self.automata = []
        self.met = set()    # the situations of the checks that this declaration met, for the tests

    def lines(self):
        if not self.valid:
            return ["invalid " + self.name.text]
        lines = ["network " + self.name.text]
        tables = []
        for automaton in self.automata:
            clocks = _distinct(automaton.clock_uses())
            channels = _distinct(edge.channel for edge in automaton.edges if edge.channel)
            events = _distinct(token for edge in automaton.edges for token in edge.emissions)
            tables.append((clocks, channels, events, []))
            lines += ["locations named", "component " + automaton.name.text]
            lines += _lists(clocks, channels, events)
            kept = {}
            for location, bounds in automaton.locations:
                kept.setdefault(location.text, ",".join(c.text + sign + n.text for c, sign, n in bounds))
            lines += ["location %s {} [%s]" % item for item in kept.items()]
            lines.append("initial " + automaton.init.text)
            for edge in automaton.edges:
                guard = "-" if edge.guard in (None, "true") else _compact(edge.guard)
                lines.append("edge %s %s {%s} %s {%s} %s" % (
                    edge.source.text, guard, ",".join(sorted(_distinct(edge.emissions))),
                    edge.channel.text + edge.sign if edge.channel else "-",
                    ",".join(sorted(_distinct(edge.resets))), edge.target.text))
        declared = (self.clocks, self.channels, self.events, [])
        whole = [list(dict.fromkeys([text for table in tables for text in table[kind]] + _distinct(declared[kind])))
                 for kind in range(4)]
        lines += _lists(*whole[:3])
        for index, table in enumerate(tables):
            for kind, word in enumerate(("clocks", "channels", "events", "props")):
                lines.append(" ".join(["map %d %s" % (index, word)]
                                      + [str(whole[kind].index(text)) for text in table[kind]]))
        return lines


def _distinct(tokens):
    """The texts of tokens, each once, in the order of their first occurrence."""
    return list(dict.fromkeys(token.text for token in tokens))


def _lists(clocks, channels, events):
    return [" ".join(["clocks"] + clocks), " ".join(["channels"] + channels), " ".join(["events"] + events), "props"]


def _compact(tree):
    """The text of a guard, a tree of `_text`, as `not(X)`, `and(X,Y)` and `or(X,Y)`, without recursion."""
    out = []
    stack = [tree]
    while stack:
        node = stack.pop()
        if isinstance(node, str):
            out.append(node)
            continue
        out.append(node[0] + "(")
        stack += [")", node[-1]]
        if len(node) == 3:
            stack += [",", node[1]]
    return "".join(out)


class Option:
    """An option of a check: its word and keyword token; the token of its value (time, backend,
    reference, names); the event tokens and amount of a budget."""

    def __init__(self, word, keyword):
        self.word = word
        self.keyword = keyword
        self.value = None
        self.e = None
        self.f = None
        self.amount = None
        self.faulty = False


class Interval:
    """An interval argument: its first token, its bound tokens (None for an infinite bound, and for
    `empty`) and its dump text."""

    def __init__(self, opening, lower, upper, text):
        self.opening = opening
        self.lower = lower
        self.upper = upper
        self.text = text


class Member:
    """A member or rank item: its word, keyword token and argument values, one per piece of its
    production (a token, a list of tokens, an Interval, or a list of spans)."""

    def __init__(self, word, keyword, values):
        self.word = word
        self.keyword = keyword
        self.values = values


class Atom:
    """A `#` atom of a clause formula: the `#` token, the two compared names (right is None for
    `$x`)."""

    def __init__(self, hash_token, left, right):
        self.hash = hash_token
        self.left = left
        self.right = right


class Clause:
    """A raw clause: its word, the pair (e, f), its formula fields with their `#` atoms, the tree of
    `_text` of each field, and its `within` interval."""

    def __init__(self, word, keyword, e, f):
        self.word = word
        self.keyword = keyword
        self.e = e
        self.f = f
        self.fields = []    # (field name, [Atom])
        self.trees = {}     # field name: tree
        self.within = None


class Check:
    """A check: its name and `on` tokens, options, and everything its formula names."""

    def __init__(self, name):
        self.name = name
        self.on = None
        self.options = []
        self.members = []
        self.clauses = []
        self.events = []        # every name in an event slot, clause pair or `#` atom
        self.propositions = []  # every identifier or location atom of a clause formula
        self.lines = []
        self.effective = {}
        self.budgets = []


class Reading:
    """The result of reading one file: whether it was parsed, its diagnostics of parsing and of the
    per-file static checks as (line, column, code), its tree lines, its declarations or checks, the
    tokens of the reserved words reported in it, and, for the tests, the code of the error that ended
    the file inside a network, or None."""

    def __init__(self, suffix, parsed, diagnostics, lines, items, reserved, ended_network=None):
        self.suffix = suffix
        self.parsed = parsed
        self.diagnostics = diagnostics
        self.lines = lines
        self.items = items
        self.reserved = reserved
        self.ended_network = ended_network


# ---------- parsing ----------

class Parser:
    """A parser of one file, which records the non-ending parsing diagnostics. Only the Boolean
    formulas nest, and they are parsed with explicit stacks."""

    def __init__(self, data, suffix):
        text, bad = _decode(data)
        self.lexer = Lexer(text, bad, suffix)
        self.suffix = suffix
        self.token = None
        self.diagnostics = []
        self.reserved = set()
        self.check = None
        self.atoms = None
        self.in_network = False    # whether a network is being read, up to its closing brace

    def peek(self):
        if self.token is None:
            self.token = self.lexer.next()
        return self.token

    def take(self):
        """Takes the current token where the grammar admits it. A number, negative number or
        location of more than MAX_DIGITS written digits ends the file with the number error."""
        token = self.skip()
        if token.digits > MAX_DIGITS:
            raise Stop("E-" + self.suffix + "-NUMBER", token.line, token.column)
        return token

    def skip(self):
        """Takes the current token without looking at it, as the body of an unavailable
        declaration is read."""
        token = self.peek()
        self.token = None
        return token

    def fail(self):
        token = self.peek()
        raise Stop("E-" + self.suffix + "-SYNTAX", token.line, token.column)

    def expect(self, kind):
        if self.peek().kind != kind:
            self.fail()
        return self.take()

    def keyword(self, word):
        token = self.peek()
        if token.kind != "ID" or token.text != word:
            self.fail()
        return self.take()

    def at(self, word):
        token = self.peek()
        return token.kind == "ID" and token.text == word

    def name(self):
        token = self.expect("ID")
        if token.text in RESERVED:
            self.diagnostics.append((token.line, token.column, "E-%s-RESERVED" % self.suffix))
            self.reserved.add(token)
        return token

    # ---------- .ctm ----------

    def ctm(self):
        declarations = []
        while self.peek().kind != "EOF":
            if self.at("dtg"):
                declarations.append(self.dtg())
            elif self.at("network"):
                declarations.append(self.network())
            elif self.at("rdtg"):
                keyword = self.take()
                self.diagnostics.append((keyword.line, keyword.column, "E-FEATURE-UNAVAILABLE"))
                declaration = Declaration(keyword.text, keyword, self.name())
                self.expect("{")
                depth = 1
                while depth > 0:
                    token = self.skip()
                    if token.kind == "EOF":
                        raise Stop("E-CTM-SYNTAX", token.line, token.column)
                    depth += {"{": 1, "}": -1}.get(token.kind, 0)
                declarations.append(declaration)
            else:
                self.fail()
        return declarations

    def pname(self):
        if self.peek().kind == "LOC":
            return self.take()
        return self.name()

    def dtg(self):
        keyword = self.keyword("dtg")
        declaration = Declaration("dtg", keyword, self.name())
        self.expect("{")
        self.keyword("events")
        if self.peek().kind == "ID":
            declaration.events.append(self.name())
            while self.peek().kind == ",":
                self.take()
                declaration.events.append(self.name())
        self.expect(";")
        if self.at("props"):
            self.take()
            declaration.props.append(self.pname())
            while self.peek().kind == ",":
                self.take()
                declaration.props.append(self.pname())
            self.expect(";")
        self.keyword("state")
        declaration.states.append(self.state())
        while self.at("state"):
            self.take()
            declaration.states.append(self.state())
        while self.at("edge"):
            self.take()
            source = self.name()
            self.expect("->")
            target = self.name()
            bracket = self.expect("[")
            lower = self.expect("NAT")
            self.expect(",")
            if self.at("inf"):
                self.take()
                upper = None
                self.expect(")")
            else:
                upper = self.expect("NAT")
                self.expect("]")
            self.expect(";")
            declaration.edges.append((source, target, bracket, lower, upper))
        self.keyword("init")
        declaration.init = self.name()
        self.expect(";")
        self.expect("}")
        return declaration

    def state(self):
        name = self.name()
        labels = []
        if self.peek().kind == "{":
            self.take()
            if self.peek().kind != "}":
                labels.append(self.pname())
                while self.peek().kind == ",":
                    self.take()
                    labels.append(self.pname())
            self.expect("}")
        self.expect(";")
        return name, labels

    def names(self):
        """One or more names, separated by commas."""
        names = [self.name()]
        while self.peek().kind == ",":
            self.take()
            names.append(self.name())
        return names

    def network(self):
        keyword = self.keyword("network")
        self.in_network = True
        network = NetworkText(keyword, self.name())
        self.expect("{")
        self.keyword("events")
        network.events = [] if self.peek().kind == ";" else self.names()
        self.expect(";")
        self.keyword("clocks")
        network.clocks = [] if self.peek().kind == ";" else self.names()
        self.expect(";")
        if self.at("channels"):
            self.take()
            network.channels = self.names()
            self.expect(";")
        network.automata.append(self.automaton())
        while self.at("automaton"):
            network.automata.append(self.automaton())
        self.expect("}")
        self.in_network = False
        return network

    def automaton(self):
        self.keyword("automaton")
        automaton = Automaton(self.name())
        self.expect("{")
        automaton.locations.append(self.location())
        while self.at("location"):
            automaton.locations.append(self.location())
        self.keyword("init")
        automaton.init = self.name()
        self.expect(";")
        while self.at("edge"):
            automaton.edges.append(self.network_edge())
        self.expect("}")
        return automaton

    def location(self):
        self.keyword("location")
        name = self.name()
        bounds = []
        if self.at("inv"):
            self.take()
            bounds.append(self.upper_bound())
            while self.peek().kind == "&&":
                self.take()
                bounds.append(self.upper_bound())
        self.expect(";")
        return name, bounds

    def upper_bound(self):
        clock = self.name()
        if self.peek().kind not in ("<", "<="):
            self.fail()
        sign = self.take().kind
        return clock, sign, self.expect("NAT")

    def network_edge(self):
        self.keyword("edge")
        source = self.name()
        self.expect("->")
        edge = NetworkEdge(source, self.name())
        if self.at("guard"):
            self.take()
            edge.guard = self.formula(lambda: self.guard_atom(edge.guard_clocks))
        if self.at("sync"):
            self.take()
            edge.channel = self.name()
            if self.peek().kind not in ("!", "?"):
                self.fail()
            edge.sign = self.take().kind
        if self.at("reset"):
            self.take()
            edge.resets = self.names()
        if self.at("emit"):
            self.take()
            self.expect("{")
            edge.emissions = [] if self.peek().kind == "}" else self.names()
            self.expect("}")
        self.expect(";")
        return edge

    def guard_atom(self, clocks):
        """An atom of a guard: a constant, or the comparison of a clock with a number."""
        if self.at("true") or self.at("false"):
            return self.take().text
        clocks.append(self.name())
        sign = self.peek().kind
        if sign not in ("<", "<=", "==", ">=", ">"):
            self.fail()
        self.take()
        return clocks[-1].text + ("=" if sign == "==" else sign) + self.expect("NAT").text

    # ---------- .ctp ----------

    def ctp(self):
        checks = []
        while self.peek().kind != "EOF":
            self.keyword("check")
            check = Check(self.name())
            self.check = check
            head = "check " + check.name.text
            if self.at("on"):
                self.take()
                check.on = self.name()
                head += " on " + check.on.text
            check.lines.append(head)
            while self.peek().kind != "{":
                option, text = self.option()
                check.options.append(option)
                check.lines.append("option " + text)
            self.take()
            formula = _text(self.formula(self.prop))
            self.expect(";")
            self.expect("}")
            check.lines.append("formula " + formula)
            checks.append(check)
        return checks

    def option(self):
        token = self.peek()
        if token.kind != "ID" or token.text not in OPTIONS:
            self.fail()
        option = Option(token.text, self.take())
        word = option.word
        choices = {"time": ("integer", "dense"), "backend": ("obs", "lbl", "both"),
                   "reference": ("nondecreasing", "strict"), "names": ("identity", "raw")}
        if word in choices:
            token = self.peek()
            if token.kind != "ID" or token.text not in choices[word]:
                self.fail()
            option.value = self.take()
            return option, word + " " + option.value.text
        if word == "budget":
            self.expect("(")
            option.e = self.name()
            self.expect(",")
            option.f = self.name()
            self.expect(")")
            option.amount = self.expect("NAT")
            return option, "budget %s %s %s" % (option.e.text, option.f.text, option.amount.text)
        return option, word

    def formula(self, atom):
        """A Boolean formula, `bexpr` with atom = prop, `bool` with atom = boolatom: operands joined
        by `||` (loosest) and `&&`, each under `!` prefixes, a parenthesised formula or an atom; all
        binary operators left-associative. Parsed with an explicit stack of the open parentheses,
        each saving its enclosing state: pending `!` count, the `&&` chain so far and the `||` chain
        so far. Returns the tree of `_text`."""
        frames = []
        nots, conjunction, disjunction = 0, None, None
        while True:
            kind = self.peek().kind
            if kind == "!":
                self.take()
                nots += 1
                continue
            if kind == "(":
                self.take()
                frames.append((nots, conjunction, disjunction))
                nots, conjunction, disjunction = 0, None, None
                continue
            value = atom()
            while True:
                for _ in range(nots):
                    value = ("not", value)
                nots = 0
                conjunction = value if conjunction is None else ("and", conjunction, value)
                if self.peek().kind == "&&":
                    self.take()
                    break
                disjunction = conjunction if disjunction is None else ("or", disjunction, conjunction)
                conjunction = None
                if self.peek().kind == "||":
                    self.take()
                    break
                if not frames:
                    return disjunction
                self.expect(")")
                value = disjunction
                nots, conjunction, disjunction = frames.pop()

    def boolatom(self):
        """An atom of a clause formula: `#e cmp #f`, `#e cmp $x`, a location atom or an identifier."""
        token = self.peek()
        if token.kind == "#":
            hash_token = self.take()
            left = self.name()
            self.check.events.append(left)
            comparison = self.peek()
            if comparison.kind not in ("<", "<=", "==", ">=", ">"):
                self.fail()
            self.take()
            if self.peek().kind == "$x":
                self.take()
                self.atoms.append(Atom(hash_token, left, None))
                return "#%s%s$x" % (left.text, comparison.kind)
            self.expect("#")
            right = self.name()
            self.check.events.append(right)
            self.atoms.append(Atom(hash_token, left, right))
            return "#%s%s#%s" % (left.text, comparison.kind, right.text)
        if token.kind == "ID" and token.text in RESERVED and token.text not in ("true", "false"):
            # Any other reserved word stands where a proposition name is required.
            return self.name().text
        if token.kind in ("LOC", "ID"):
            self.check.propositions.append(token)
            return self.take().text
        self.fail()

    # pieces of members, each returning its dump text and its value

    def ev(self):
        token = self.name()
        self.check.events.append(token)
        return token.text, token

    def nat(self):
        token = self.expect("NAT")
        return token.text, token

    def int_(self):
        token = self.peek()
        if token.kind not in ("NAT", "INT"):
            self.fail()
        token = self.take()
        return token.text, token

    def lbound(self):
        if self.peek().kind == "-inf":
            return self.take().text, None
        return self.int_()

    def ubound(self):
        if self.at("inf"):
            return self.take().text, None
        return self.int_()

    def nat_or_inf(self):
        if self.at("inf"):
            return self.take().text, None
        return self.nat()

    def events(self):
        tokens = [self.ev()[1]]
        while self.peek().kind == ",":
            self.take()
            tokens.append(self.ev()[1])
        return "[" + " ".join(token.text for token in tokens) + "]", tokens

    def nats(self):
        tokens = [self.nat()[1]]
        while self.peek().kind == ",":
            self.take()
            tokens.append(self.nat()[1])
        return "[" + " ".join(token.text for token in tokens) + "]", tokens

    def spans(self):
        spans = [self.span()]
        while self.peek().kind == ",":
            self.take()
            spans.append(self.span())
        return "[" + " ".join(span.text for span in spans) + "]", spans

    def span(self):
        opening = self.expect("(")
        low = self.nat()[1]
        self.expect(",")
        high = self.nat_or_inf()[1]
        self.expect(")")
        return Interval(opening, low, high, "span(%s %s)" % (low.text, high.text if high else "inf"))

    def _closing(self, opening, lower, bound):
        """The rest of an interval after its lower bound: `, inf)`, or `,`, an upper bound read by
        bound, and `]` or `)`."""
        self.expect(",")
        if self.at("inf"):
            self.take()
            self.expect(")")
            return Interval(opening, lower, None, "%s%s,inf)" % (opening.kind, lower.text if lower else "-inf"))
        upper = bound()[1]
        closing = self.peek().kind
        if closing not in ("]", ")"):
            self.fail()
        self.take()
        return Interval(opening, lower, upper, "%s%s,%s%s" % (opening.kind, lower.text if lower else "-inf",
                                                             upper.text, closing))

    def sint(self):
        if self.at("empty"):
            token = self.take()
            interval = Interval(token, None, None, "empty")
            return interval.text, interval
        opening = self.peek()
        if opening.kind == "(":
            self.take()
            lower = self.take() if self.peek().kind == "-inf" else self.int_()[1]
        elif opening.kind == "[":
            self.take()
            lower = self.int_()[1]
        else:
            self.fail()
        if lower.kind == "-inf":
            lower = None
        interval = self._closing(opening, lower, self.int_)
        return interval.text, interval

    def lint(self):
        if self.at("empty"):
            token = self.take()
            interval = Interval(token, None, None, "empty")
            return interval.text, interval
        opening = self.peek()
        if opening.kind not in ("[", "("):
            self.fail()
        self.take()
        lower = self.nat()[1]
        interval = self._closing(opening, lower, self.nat)
        return interval.text, interval

    def oneside(self):
        opening = self.peek()
        if opening.kind == "(":
            self.take()
            lower = self.nat()[1]
            self.expect(",")
            self.keyword("inf")
            self.expect(")")
            interval = Interval(opening, lower, None, "(%s,inf)" % lower.text)
            return interval.text, interval
        self.expect("[")
        lower = self.nat()[1]
        interval = self._closing(opening, lower, self.nat)
        return interval.text, interval

    def rankitem(self):
        token = self.peek()
        word = token.text if token.kind == "ID" else None
        if word not in ("rank", "oblig", "nn", "card"):
            self.fail()
        return self.member(word, self.take())

    def prop(self):
        token = self.peek()
        if token.kind != "ID":
            self.fail()
        word = token.text
        if word not in MEMBERS and word not in ("clauseI", "clauseR", "clauseS"):
            self.fail()
        keyword = self.take()
        if word == "ranks":
            self.expect("{")
            items = [self.rankitem()]
            while self.peek().kind == ";":
                self.take()
                items.append(self.rankitem())
            self.expect("}")
            return "ranks([%s])" % " ".join(items)
        if word.startswith("clause"):
            return self.clause(word, keyword)
        return self.member(word, keyword)

    def member(self, word, keyword):
        self.expect("(")
        texts = []
        values = []
        for piece in MEMBERS[word]:
            if piece in (",", ";", "->", "<="):
                self.expect(piece)
            else:
                text, value = getattr(self, piece)()
                texts.append(text)
                values.append(value)
        self.expect(")")
        self.check.members.append(Member(word, keyword, values))
        return "%s(%s)" % (word, " ".join(texts))

    def bool(self, clause, field):
        self.atoms = []
        tree = self.formula(self.boolatom)
        clause.fields.append((field, self.atoms))
        clause.trees[field] = tree
        return _text(tree)

    def clause(self, word, keyword):
        self.expect("(")
        e = self.ev()[1]
        self.expect(",")
        f = self.ev()[1]
        self.expect(";")
        clause = Clause(word, keyword, e, f)
        parts = [e.text, f.text]
        if word == "clauseI":
            parts.append(self.bool(clause, "formula"))
        else:
            fields = ("trigger", "skip", "left", "within", "target") if word == "clauseR" else (
                "trigger", "skip", "within")
            for index, field in enumerate(fields):
                if index:
                    self.expect(";")
                self.keyword(field)
                if field == "within":
                    text, clause.within = self.lint() if word == "clauseR" else self.oneside()
                    parts.append(text)
                else:
                    parts.append(self.bool(clause, field))
        self.expect(")")
        self.check.clauses.append(clause)
        return "%s(%s)" % (word, " ".join(parts))


_PAIR = ("ev", ",", "ev")
_BOUNDS = ("ev", ",", "ev", ",", "lbound", ",", "ubound")
_REPEAT = ("ev", ",", "nat", ",", "nat_or_inf", ",", "nat")
MEMBERS = {
    "sd": _BOUNDS, "order": _PAIR, "strongsync": ("events", ";", "nat_or_inf"),
    "rank": ("ev", ";", "ev", ",", "ev", ";", "sint"), "oblig": ("ev", "->", "ev", ",", "sint"),
    "nn": ("ev", ",", "ev", ",", "sint"), "card": ("ev", "<=", "ev"), "ranks": (),
    "reaction_idx": _BOUNDS, "age_idx": _BOUNDS, "insync_idx": ("events", ";", "ev", ";", "nat_or_inf"),
    "repeat": _REPEAT, "arbitrary": ("ev", ";", "spans"), "burst": ("ev", ",", "nat", ",", "nat", ",", "nat"),
    "repetition0": _REPEAT, "sporadic0": _REPEAT, "periodic0": ("ev", ",", "nat", ",", "nat"),
    "pattern": ("ev", ",", "nat", ";", "nats", ";", "nat", ",", "nat"), "se": ("ev",), "ec": _PAIR,
    "reaction": _BOUNDS, "age": _BOUNDS, "outsync": ("ev", ";", "events", ";", "nat_or_inf"),
    "insync": ("events", ";", "ev", ";", "nat_or_inf"), "reaction_local": _BOUNDS,
}
_TWO_EVENTS = ("sd", "order", "reaction_idx")
_BOUNDED = ("sd", "reaction_idx", "age_idx", "reaction", "age", "reaction_local")


# ---------- per-file static checks ----------

def _check_ctm(declarations, report):
    """The static checks of a model file: names declared twice in the file, and the rules of each
    dtg."""
    first = set()
    for declaration in declarations:
        name = declaration.name
        if name.text in first:
            # Invalid even when the occurrence has only its reserved-word diagnostic.
            if report(name, "E-CTM-NAME-DUP") and declaration.kind == "network":
                declaration.met.add("E-CTM-NAME-DUP network")
            declaration.valid = False
        first.add(name.text)
        if declaration.kind == "dtg":
            _check_dtg(declaration, report)
        elif declaration.kind == "network":
            _check_network(declaration, report)


def _check_dtg(declaration, report):
    """The static checks of one dtg; a declaration with an error of its own, or with a reserved word
    used where a declared name is needed, is invalid."""
    valid = [True]

    def error(token, code):
        if report(token, code):
            valid[0] = False

    def use(token, declared, code):
        if token.text not in declared:
            if token.text in RESERVED:
                valid[0] = False
            else:
                error(token, code)

    events = set()
    for token in declaration.events:
        if token.text in events:
            error(token, "E-CTM-DUP")
        events.add(token.text)
    props = set()
    for token in declaration.props:
        if token.text in events:
            error(token, "E-CTM-EVENT-PROP")
        elif token.text in props:
            error(token, "E-CTM-DUP")
        props.add(token.text)
    states = set()
    for token, _ in declaration.states:
        if token.text in states:
            error(token, "E-CTM-DUP")
        states.add(token.text)
    vocabulary = events | props
    for _, labels in declaration.states:
        for label in labels:
            use(label, vocabulary, "E-CTM-UNDECLARED")
    for source, target, bracket, lower, upper in declaration.edges:
        use(source, states, "E-CTM-UNDECLARED")
        use(target, states, "E-CTM-UNDECLARED")
        if upper is not None and _greater(lower.text, upper.text):
            error(bracket, "E-CTM-INTERVAL")
    use(declaration.init, states, "E-CTM-UNDECLARED")
    declaration.valid = declaration.valid and valid[0]


def _check_network(network, report):
    """The static checks of one network. `network.met` notes each situation: `CODE WHAT` for a
    diagnostic, and for a reserved word `reserved` and what its occurrence does."""
    def fault(token, code, what):
        network.valid = False
        network.met.add("%s %s" % (code, what) if report(token, code) else "reserved %s" % what)

    def reserved(token, situation):
        if token.text in RESERVED:
            network.met.add("reserved " + situation)
            return True
        return False

    def declare(tokens, what):
        """The names of a list; a repeated name is an error, but for a reserved word is dropped."""
        names = set()
        for token in tokens:
            if token.text not in names:
                reserved(token, "%s declared" % what)
                names.add(token.text)
            elif not reserved(token, "%s repeated" % what):
                fault(token, "E-CTM-DUP", what)
        return names

    def use(tokens, names, what):
        for token in tokens:
            if token.text not in names:
                fault(token, "E-CTM-UNDECLARED", what)

    reserved(network.name, "network declared")
    events = declare(network.events, "event")
    clocks = declare(network.clocks, "clock")
    channels = declare(network.channels, "channel")
    automata = set()
    homes = {}    # for each location, how many automata declare it
    for automaton in network.automata:
        if automaton.name.text in automata:
            fault(automaton.name, "E-CTM-DUP", "automaton")
        else:
            reserved(automaton.name, "automaton declared")
        automata.add(automaton.name.text)
        own = set()
        for location, bounds in automaton.locations:
            text = location.text
            if text in events:
                if text not in own and homes.get(text):
                    network.met.add("event as location of two automata")
                fault(location, "E-CTM-EVENT-LOC", "location as event")
            elif text in own:
                if not reserved(location, "location repeated"):
                    fault(location, "E-CTM-DUP", "location in one automaton")
            elif text in homes:
                fault(location, "E-CTM-DUP", "location in two automata")
                if homes[text] == 2:
                    network.met.add("location in three automata")
            else:
                reserved(location, "location declared")
            if text not in own:
                homes[text] = homes.get(text, 0) + 1
            own.add(text)
            use([clock for clock, _, _ in bounds], clocks, "clock")
        use([automaton.init], own, "location")
        for edge in automaton.edges:
            use([edge.source, edge.target], own, "location")
            use(edge.guard_clocks, clocks, "clock")
            use([edge.channel] if edge.channel else [], channels, "channel")
            use(edge.resets, clocks, "clock")
            use(edge.emissions, events, "event")


def _check_ctp(checks, report):
    """The static checks of a property file: check names, options, members and clauses."""
    names = set()
    for check in checks:
        if check.name.text in names:
            report(check.name, "E-CTP-CHECK-DUP")
        names.add(check.name.text)
        _check_options(check, report)
        for member in check.members:
            _check_member(member, report)
        for clause in check.clauses:
            _check_clause(clause, report)


def _check_options(check, report):
    """Repeated options and budget pairs, and the dependent-option rule, on the effective options."""
    effective = {}
    pairs = set()
    for option in check.options:
        if option.word == "budget":
            pair = frozenset((option.e.text, option.f.text))
            if pair in pairs:
                report(option.keyword, "E-CTP-OPTION")
                continue
            pairs.add(pair)
            check.budgets.append(option)
            if option.e.text == option.f.text:
                report(option.keyword, "E-CTP-OPTION")
                option.faulty = True
            if option.e.text in RESERVED or option.f.text in RESERVED:
                option.faulty = True
        elif option.word in effective:
            report(option.keyword, "E-CTP-OPTION")
        else:
            effective[option.word] = option
    check.effective = effective

    def value(word):
        option = effective.get(word)
        return option.value.text if option and option.value else None

    lbl = value("backend") in ("lbl", "both")
    written = [option for option in check.options if option.word == "budget"]
    if written and not lbl:
        report(written[0].keyword, "E-CTP-OPTION-CONTEXT")
    if "lms" in effective and not lbl:
        report(effective["lms"].keyword, "E-CTP-OPTION-CONTEXT")
    if "kleene" in effective:
        budget_source = lbl and any(not option.faulty for option in check.budgets)
        precheck_source = value("reference") == "strict" and any(
            member.word in PRECHECKED for member in check.members)
        if not budget_source and not precheck_source:
            report(effective["kleene"].keyword, "E-CTP-OPTION-CONTEXT")
    local = [member for member in check.members if member.word == "reaction_local"]
    if value("names") == "raw":
        if not local:
            report(effective["names"].keyword, "E-CTP-OPTION-CONTEXT")
        else:
            for member in check.members:
                if member.word in CAUSAL and member.word != "reaction_local":
                    report(member.keyword, "E-CTP-OPTION-CONTEXT")
    elif local:
        report(local[0].keyword, "E-CTP-OPTION-CONTEXT")


def _empty(interval, report):
    """The warning for an interval written with two bounds, the lower above the upper."""
    if interval.lower is not None and interval.upper is not None and _greater(interval.lower.text, interval.upper.text):
        report(interval.opening, "W-CTP-EMPTY-INTERVAL")


def _check_member(member, report):
    """The rules of one member or rank item that need only its text."""
    word, values = member.word, member.values
    if word in _TWO_EVENTS and values[0].text == values[1].text:
        report(values[1], "E-CTP-MEMBER-EVENTS")
    if word == "strongsync":
        events = values[0]
        if len(events) < 2:
            report(member.keyword, "E-CTP-MEMBER-EVENTS")
        for index, token in enumerate(events):
            if any(earlier.text == token.text for earlier in events[:index]):
                report(token, "E-CTP-MEMBER-EVENTS")
    if word in _BOUNDED:
        lower, upper = values[2], values[3]
        if lower is not None and upper is not None and _greater(lower.text, upper.text):
            report(lower, "W-CTP-EMPTY-INTERVAL")
    if word in ("rank", "oblig", "nn"):
        _empty(values[-1], report)
    if word in ("repeat", "repetition0", "sporadic0"):
        lower, upper, count = values[1], values[2], values[3]
        if word != "sporadic0" and count.text == "0":
            report(count, "E-CTP-REPEAT")
        if upper is not None and _greater(lower.text, upper.text):
            report(lower, "E-CTP-REPEAT")
    if word == "arbitrary":
        for span in values[1]:
            if span.upper is not None and _greater(span.lower.text, span.upper.text):
                report(span.opening, "E-CTP-ARBITRARY")
    if word == "burst" and values[2].text == "0":
        report(values[2], "E-CTP-BURST")


def _check_clause(clause, report):
    """The clause rows: two different events, the atoms of each field, and `within`."""
    e, f = clause.e.text, clause.f.text
    if e == f:
        report(clause.f, "E-CTP-CLAUSE")
    for field, atoms in clause.fields:
        for atom in atoms:
            if field == "target":
                bad = True
            elif field == "left":
                bad = atom.right is not None or atom.left.text != f
            else:
                bad = atom.right is None or (atom.left.text, atom.right.text) not in ((e, f), (f, e))
            if bad:
                report(atom.hash, "E-CTP-ATOM")
    within = clause.within
    if within is None:
        return
    if clause.word == "clauseR":
        _empty(within, report)
    elif within.opening.kind == "[" and within.upper is not None and within.lower.text != "0":
        report(within.opening, "E-CTP-CLAUSE")


# ---------- reading and dumping ----------

def read(data, suffix):
    """Parses a file's bytes and, if they parse, runs the per-file static checks; suffix is 'CTM'
    or 'CTP'."""
    parser = Parser(data, suffix)
    try:
        items = parser.ctm() if suffix == "CTM" else parser.ctp()
    except Stop as stop:
        diagnostics = parser.diagnostics + [(stop.line, stop.column, stop.code)]
        return Reading(suffix, False, diagnostics, [], [], parser.reserved,
                       stop.code if parser.in_network else None)
    diagnostics = list(parser.diagnostics)

    def report(token, code):
        """Records a diagnostic at a token, unless the token is a reported reserved word."""
        if token in parser.reserved:
            return False
        diagnostics.append((token.line, token.column, code))
        return True

    lines = []
    if suffix == "CTM":
        _check_ctm(items, report)
        for declaration in items:
            lines.extend(declaration.lines())
    else:
        _check_ctp(items, report)
        for check in items:
            lines.extend(check.lines)
    return Reading(suffix, True, diagnostics, lines, items, parser.reserved)


def dump(data, suffix):
    """The canonical dump of a file's bytes; suffix is 'CTM' or 'CTP'."""
    reading = read(data, suffix)
    lines = ["file parsed" if reading.parsed else "file failed"]
    lines += ["diag %d:%d %s" % diagnostic for diagnostic in sorted(reading.diagnostics)]
    return lines + reading.lines


def _suffix(name):
    return "CTM" if name.endswith(".ctm") else "CTP"


def group_dump(files):
    """The canonical cross-file dump of a group of files, a list of (name, bytes): the model files
    (.ctm) first, then one property file (.ctp)."""
    readings = [read(data, _suffix(name)) for name, data in files]
    if not all(reading.parsed for reading in readings):
        return ["skipped"]
    diagnostics = []
    models = {}
    for index, reading in enumerate(readings):
        if reading.suffix != "CTM":
            continue
        own = set()
        for declaration in reading.items:
            name = declaration.name
            if name.text in models and name.text not in own and name not in reading.reserved:
                diagnostics.append((index, name.line, name.column, "E-CTM-NAME-DUP"))
            own.add(name.text)
            models.setdefault(name.text, declaration)
    for index, reading in enumerate(readings):
        if reading.suffix != "CTP":
            continue

        def report(token, code, index=index, reserved=reading.reserved):
            if token not in reserved:
                diagnostics.append((index, token.line, token.column, code))

        for check in reading.items:
            model = _resolve(check, models, reading.reserved, report)
            if model is not None and model.kind != "rdtg":
                _check_names(check, model, report)
    return ["diag %d %d:%d %s" % diagnostic for diagnostic in sorted(diagnostics)]


def _resolve(check, models, reserved, report):
    """The declaration a check is on, or None (with E-CTP-ON where it applies)."""
    if check.on is None:
        if len(models) == 1:
            return next(iter(models.values()))
        report(check.name, "E-CTP-ON")
        return None
    if check.on in reserved:
        return None
    if check.on.text in models:
        return models[check.on.text]
    report(check.on, "E-CTP-ON")
    return None


def _check_names(check, model, report):
    """The cross-file checks of a check on a dtg or a network: the effective options that need the
    model, causal members, and for a dtg every name of the check against its events and
    propositions. Dense time is an error on a dtg only."""
    time = check.effective.get("time")
    if time is not None and time.value.text == "dense" and model.kind == "dtg":
        report(time.value, "E-CTP-DENSE")
    if "names" in check.effective:
        report(check.effective["names"].keyword, "E-CTP-OPTION")
    for member in check.members:
        if member.word in CAUSAL:
            report(member.keyword, "E-CTP-CAUSAL")
    if model.kind == "network":
        return
    events = {token.text for token in model.events}
    props = {token.text for token in model.props} - events
    names = list(check.events)
    for option in check.budgets:
        names += [option.e, option.f]
    for token in names:
        if token.text in props:
            report(token, "E-CTP-NOT-EVENT")
        elif token.text not in events:
            report(token, "E-CTP-UNKNOWN-NAME")
    for token in check.propositions:
        if token.text not in ("true", "false") and token.text not in events and token.text not in props:
            report(token, "E-CTP-UNKNOWN-NAME")
