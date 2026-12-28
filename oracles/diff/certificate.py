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

"""An independent reader and checker of certificate files, written from docs/schema/ctphi-certificate-1.md.

`read` reads a file or raises the Fault of its first error. `replay` checks the conditions of the page
in their order. It writes the whole path out, position by position, and looks for the occurrences in this
list; so it takes certificates of at most MAX_STEPS steps only, and raises TooLong for a longer one.
`violated` decides from the definition of the constraint alone whether a run violates it at a position,
without the kinds of witnesses. A confirmed certificate must show such a run.
"""

import hashlib
import re

from diff import input_reader

MAX_STEPS = 10_000
MAX_DIGITS = 1001
MAX_COUNT = 2**31 - 1
CONFIRMED = "CONFIRMED"

DISTANCE_KINDS = ("simultaneous-occurrences", "source-before-target", "target-before-source", "target-too-early",
                  "target-too-late", "target-missing", "source-too-early", "source-too-late", "source-missing")
CLAUSE_KINDS = {
    "clauseI": ("condition-violated",),
    "clauseR": ("no-pending-target", "violation-at-trigger", "left-fails-before-target", "target-condition-fails",
                "target-outside-window", "target-never-occurs"),
    "clauseS": ("violation-at-trigger", "candidate-inside-window"),
}
KINDS = frozenset(DISTANCE_KINDS).union(*CLAUSE_KINDS.values())

NAME = ("a name", re.compile(r"[A-Za-z_][A-Za-z0-9_]*"))
JOB = ("a job name", re.compile(r"[A-Za-z0-9_.\-]+"))
VERSION = ("a version", re.compile(r"[A-Za-z0-9_.+\-]+"))
DIGEST = ("a digest of 64 lower-case hexadecimal digits", re.compile(r"[0-9a-f]{64}"))
COUNT = ("a positive number without leading zeros", re.compile(r"[1-9][0-9]*"))
NUMBER = ("a number without leading zeros", re.compile(r"0|[1-9][0-9]*"))


class Fault(Exception):
    """The error of a certificate file, or of a file given with it."""

    def __init__(self, code, line, column, message):
        super().__init__("%d:%d E-CTC-%s %s" % (line, column, code, message))


class TooLong(Exception):
    """The path of a certificate is too long to be written out."""


class Certificate:
    """The content of a certificate file. The nodes are tuples: ("step", state, edge, duration),
    ("cat", first, second) or ("pow", node, times); node n is nodes[n - 1]."""

    def __init__(self):
        self.models = []
        self.property = None
        self.check = None
        self.kind = None
        self.start = None
        self.nodes = []
        self.parts = []
        self.trigger = self.decided = self.loop = None


# ---------- reading ----------

def _cut(word):
    return word if len(word) <= 32 else word[:32] + "..."


class _Reader:
    """Takes the words, spaces and line ends of a file from left to right."""

    def __init__(self, data):
        self.data = data
        self.at = 0
        self.line = 1
        self.line_start = 0
        self.place = None     # line and column of the last word taken

    def fault(self, code, message, place=None):
        line, column = place or self.place
        raise Fault(code, line, column, message)

    def _here(self):
        return self.line, self.at - self.line_start + 1

    def _word(self):
        end = self.at
        while end < len(self.data) and 0x21 <= self.data[end] <= 0x7E:
            end += 1
        return self.data[self.at:end].decode("ascii")

    def _refuse(self, expected):
        word = self._word()
        if word:
            found = "'%s'" % _cut(word)
        elif self.at == len(self.data):
            found = "end of file"
        else:
            byte = self.data[self.at]
            found = {0x20: "a space", 0x0A: "end of line"}.get(byte, "byte 0x%02X" % byte)
        self.fault("SYNTAX", "expected %s, found %s" % (expected, found), self._here())

    def keyword(self, *words):
        """One of some words."""
        quoted = ["'%s'" % word for word in words]
        expected = " or ".join(filter(None, [", ".join(quoted[:-1]), quoted[-1]]))
        return self._take(expected, self._word() in words)

    def word(self, form):
        expected, pattern = form
        return self._take(expected, pattern.fullmatch(self._word()))

    def kind(self):
        return self._take("a witness kind", self._word() in KINDS)

    def _take(self, expected, right):
        if not right:
            self._refuse(expected)
        word = self._word()
        self.place = self._here()
        self.at += len(word)
        return word

    def number(self):
        word = self.word(NUMBER)
        if len(word) > MAX_DIGITS:
            self.fault("NUMBER", "a number may have at most 1001 digits; this one has %d" % len(word))
        return int(word)

    def count(self, form=COUNT):
        word = self.word(form)
        if len(word) > 10 or int(word) > MAX_COUNT:
            self.fault("NUMBER", "this number may be at most 2147483647")
        return int(word)

    def node(self, declared):
        number = self.count()
        if number > declared:
            self.fault("STRUCTURE", "node %d is not declared before this line" % number)
        return number

    def space(self):
        if self.data[self.at:self.at + 1] != b" ":
            self._refuse("a space")
        self.at += 1

    def end_of_line(self):
        if self.data[self.at:self.at + 1] != b"\n":
            self._refuse("end of line")
        self.at += 1
        self.line += 1
        self.line_start = self.at

    def end_of_file(self):
        if self.at != len(self.data):
            self._refuse("end of file")

    def field(self, keyword, take):
        """A whole line of a keyword and one word."""
        self.keyword(keyword)
        return self.rest(take)

    def rest(self, take):
        self.space()
        value = take()
        self.end_of_line()
        return value


def read(data):
    """Returns the Certificate of a file's bytes, or raises Fault."""
    reader = _Reader(data)
    first = reader._word()
    version = re.fullmatch(r"ctphi-certificate-([1-9][0-9]*)", first)
    if version and version.group(1) != "1":
        reader.fault("VERSION", "certificate version %s is not supported" % _cut(version.group(1)), (1, 1))
    reader.keyword("ctphi-certificate-1")
    reader.end_of_line()
    result = Certificate()
    reader.field("tool", lambda: reader.word(VERSION))
    result.models.append(reader.field("model", lambda: reader.word(DIGEST)))
    while reader.keyword("model", "property") == "model":
        result.models.append(reader.rest(lambda: reader.word(DIGEST)))
    result.property = reader.rest(lambda: reader.word(DIGEST))
    result.check = reader.field("check", lambda: reader.word(NAME))
    reader.field("job", lambda: reader.word(JOB))
    result.kind = reader.field("witness", reader.kind)
    result.start = reader.field("start", lambda: reader.word(NAME))
    reader.keyword("node")
    result.nodes.append(reader.rest(lambda: _node(reader, 0)))
    while reader.keyword("node", "part") == "node":
        result.nodes.append(reader.rest(lambda: _node(reader, len(result.nodes))))
    result.parts.append(reader.rest(lambda: reader.node(len(result.nodes))))
    while reader.keyword("part", "trigger") == "part":
        result.parts.append(reader.rest(lambda: reader.node(len(result.nodes))))
    result.trigger = reader.rest(lambda: reader.count(NUMBER))
    result.decided = reader.field("decided", lambda: reader.count(NUMBER))
    decided_line = reader.line - 1

    def loop():
        value = reader.count(NUMBER)
        message = "the positions must be in the order trigger, decided, loop, and the loop must not be empty"
        if result.trigger > result.decided:
            reader.fault("STRUCTURE", message, (decided_line, len("decided ") + 1))
        if result.decided > value or value >= len(result.parts):
            reader.fault("STRUCTURE", message)
        return value

    result.loop = reader.field("loop", loop)
    reader.keyword("end")
    reader.end_of_line()
    reader.end_of_file()
    return result


def _node(reader, declared):
    if reader.count() != declared + 1:
        reader.fault("STRUCTURE", "node numbers count from 1 without gaps")
    reader.space()
    # The three words are listed with a comma, so this is not one of the pairs of `keyword`.
    form = reader._take("'step', 'cat' or 'pow'", reader._word() in ("step", "cat", "pow"))
    reader.space()
    if form == "step":
        state = reader.word(NAME)
        reader.space()
        edge = reader.count()
        reader.space()
        return form, state, edge, reader.number()
    first = reader.node(declared)
    reader.space()
    if form == "cat":
        return form, first, reader.node(declared)
    times = reader.number()
    if times == 0:
        reader.fault("STRUCTURE", "a node is repeated at least once")
    return form, first, times


# ---------- the files given with a certificate ----------

class Graph:
    """A dtg declaration: its events, the labels of its states, the edges that leave each state as
    (target, lower, upper or None), in the order of the file, and its initial state."""

    def __init__(self, declaration):
        self.events = [token.text for token in declaration.events]
        self.labels = {name.text: {token.text for token in labels} for name, labels in declaration.states}
        self.edges = {name: [] for name in self.labels}
        for source, target, _, lower, upper in declaration.edges:
            self.edges[source.text].append((target.text, int(lower.text), int(upper.text) if upper else None))
        self.initial = declaration.init.text


class Constraint:
    """The formula of a check, one event distance or one clause: its word; for a distance the events a and
    b and the bounds lower and upper (None if infinite); for a clause the events e and f, the trees of its
    formulas and its window."""

    def __init__(self, check):
        if len(check.members) + len(check.clauses) != 1:
            raise ValueError("not a single constraint")
        if check.members:
            member = check.members[0]
            if member.word != "sd":
                raise ValueError(member.word)
            self.word = "sd"
            self.a, self.b = member.values[0].text, member.values[1].text
            self.lower, self.upper = (int(token.text) if token else None for token in member.values[2:])
        else:
            clause = check.clauses[0]
            self.word = clause.word
            self.e, self.f = clause.e.text, clause.f.text
            self.trees = clause.trees
            self.window = clause.within

    def kinds(self):
        return DISTANCE_KINDS if self.word == "sd" else CLAUSE_KINDS[self.word]


def look_up(name, models, properties):
    """The graph and the constraint of the check with a name, or None if there is no such check."""
    for check in input_reader.read(properties, "CTP").items:
        if check.name.text == name:
            break
    else:
        return None
    declarations = [item for data in models for item in input_reader.read(data, "CTM").items]
    if check.on:
        declarations = [item for item in declarations if item.name.text == check.on.text]
    declaration, = declarations
    return Graph(declaration), Constraint(check)


def constraint_of(certificate, models, properties):
    """The graph and the constraint for which a certificate is made; models and properties are the bytes of
    the files. Raises Fault if the files are not those of the certificate; it names a model file by its
    number, from 0."""
    if len(certificate.models) != len(models):
        raise Fault("INPUTS", 3, 1, "the certificate is for %d model files, but %d are given"
                    % (len(certificate.models), len(models)))
    for index, (digest, data) in enumerate(zip(certificate.models, models)):
        if hashlib.sha256(data).hexdigest() != digest:
            raise Fault("INPUTS", 3 + index, 7,
                        "the certificate was made for another content of this model file: '%d'" % index)
    line = 3 + len(models)
    if hashlib.sha256(properties).hexdigest() != certificate.property:
        raise Fault("INPUTS", line, 10, "the certificate was made for another content of the property file")
    found = look_up(certificate.check, models, properties)
    if found is None:
        raise Fault("CHECK", line + 1, 7, "no check named '%s' in the property file" % _cut(certificate.check))
    return found


# ---------- runs ----------

class Run:
    """A path from the initial state as a list of positions, each with its labels, its time and the number
    of occurrences of each label up to and with it."""

    def __init__(self, graph, start):
        self.graph = graph
        self.states = [start]
        self.times = [0]
        self.where = {}    # label: the positions at which it occurs, in order
        self._enter(start)

    def _enter(self, state):
        for label in self.graph.labels[state]:
            self.where.setdefault(label, []).append(len(self.states) - 1)

    def step(self, target, duration):
        self.states.append(target)
        self.times.append(self.times[-1] + duration)
        self._enter(target)

    def last(self):
        return len(self.states) - 1

    def holds(self, label, position):
        return label in self.graph.labels[self.states[position]]

    def count(self, label, position):
        return sum(1 for place in self.where.get(label, ()) if place <= position)

    def occurrence(self, label, number):
        """The position of the occurrence with a number, or None if the path has none with it."""
        places = self.where.get(label, ())
        return places[number - 1] if 1 <= number <= len(places) else None

    def elapsed(self, start, end):
        return self.times[end] - self.times[start]


_ATOM = re.compile(r"#(\w+)(<=|>=|==|<|>)(?:#(\w+)|\$x)")
_COMPARE = {
    "<": lambda x, y: x < y, "<=": lambda x, y: x <= y, "==": lambda x, y: x == y,
    ">=": lambda x, y: x >= y, ">": lambda x, y: x > y,
}


def _true(tree, run, position, frozen=None):
    """The value of a formula at a position; frozen is the value of $x."""
    if isinstance(tree, str):
        if tree in ("true", "false"):
            return tree == "true"
        comparison = _ATOM.fullmatch(tree)
        if not comparison:
            return run.holds(tree, position)
        left, sign, right = comparison.groups()
        return _COMPARE[sign](run.count(left, position), run.count(right, position) if right else frozen)
    if tree[0] == "not":
        return not _true(tree[1], run, position, frozen)
    values = (_true(child, run, position, frozen) for child in tree[1:])
    return all(values) if tree[0] == "and" else any(values)


def _inside(time, window):
    """Whether a time lies in the window of a clause."""
    if window.text == "empty":
        return False
    lower = int(window.lower.text)
    if time < lower or time == lower and window.opening.kind == "(":
        return False
    if window.upper is None:
        return True
    upper = int(window.upper.text)
    return time < upper or time == upper and window.text.endswith("]")


# ---------- the conditions ----------

def replay(certificate, graph, constraint):
    """CONFIRMED, or the reason to reject a certificate."""
    if certificate.start not in graph.labels:
        return "the start state is not a state of the model"
    if certificate.start != graph.initial:
        return "the start state is not the initial state of the model"
    ends = []
    lengths = []
    for number, node in enumerate(certificate.nodes, 1):
        fault, start, end, length = _check_node(node, ends, lengths, graph)
        if fault:
            return "node %d: %s" % (number, fault)
        ends.append((start, end))
        lengths.append(length)
    arrived = certificate.start
    for number, part in enumerate(certificate.parts, 1):
        start, end = ends[part - 1]
        if start != arrived:
            return "part %d: it does not start where the path has arrived" % number
        arrived = end
    if sum(lengths[part - 1] for part in certificate.parts) > MAX_STEPS:
        raise TooLong()
    run, boundaries = expand(certificate, graph)
    loop = boundaries[certificate.loop]
    if run.states[loop] != run.states[-1]:
        return "the loop does not end where it starts"
    if run.elapsed(loop, run.last()) < 1:
        return "the loop takes no time"
    return judge(certificate.kind, constraint, run, boundaries[certificate.trigger], boundaries[certificate.decided])


def _check_node(node, ends, lengths, graph):
    """What is wrong with a node, or None; its first and its last state; its number of steps."""
    if node[0] == "step":
        _, state, edge, duration = node
        if state not in graph.edges:
            return "the source is not a state of the model", None, None, None
        if edge > len(graph.edges[state]):
            return "the source has no edge with this number", None, None, None
        target, lower, upper = graph.edges[state][edge - 1]
        if duration < lower or upper is not None and duration > upper:
            return "a step's duration is outside its edge's interval", None, None, None
        return None, state, target, 1
    if node[0] == "cat":
        first, second = ends[node[1] - 1], ends[node[2] - 1]
        if second[0] != first[1]:
            return "the second node does not start where the first ends", None, None, None
        return None, first[0], second[1], lengths[node[1] - 1] + lengths[node[2] - 1]
    start, end = ends[node[1] - 1]
    if start != end:
        return "the repeated node does not end where it starts", None, None, None
    return None, start, end, lengths[node[1] - 1] * node[2]


def expand(certificate, graph):
    """The run that a certificate describes, its loop once, and the position in it of each boundary."""
    run = Run(graph, certificate.start)
    boundaries = [0]
    for part in certificate.parts:
        stack = [part]
        while stack:
            node = certificate.nodes[stack.pop() - 1]
            if node[0] == "step":
                run.step(graph.edges[node[1]][node[2] - 1][0], node[3])
            elif node[0] == "cat":
                stack += [node[2], node[1]]
            else:
                stack += [node[1]] * node[2]
        boundaries.append(run.last())
    return run, boundaries


def judge(kind, constraint, run, trigger, decided):
    """CONFIRMED, or the reason why the marks do not show a violation of the kind."""
    if kind not in constraint.kinds():
        return "the witness kind does not belong to the constraint of the check"
    if constraint.word == "sd":
        reason = _judge_distance(kind, constraint, run, trigger, decided)
    else:
        reason = _judge_clause(kind, constraint, run, trigger, decided)
    return reason or CONFIRMED


ONLY_AT_TRIGGER = "for this witness kind the decided position must be the trigger position"
NOT_THE_MATCH = "the decided position is not the matching occurrence"
TIME_ALLOWED = "the time from the trigger position to the decided position does not violate the bounds"
MATCH_BEFORE = "the matching occurrence comes before the decided position is reached"
OCCURS_LATER = "the event still occurs after the decided position"


def _allowed(constraint, source_first):
    """The least and the greatest time (None if there is none) that the bounds allow from the first to the
    second of two matching occurrences, or None if they allow no time."""
    if source_first:
        low, high = constraint.lower, constraint.upper
    else:
        low = None if constraint.upper is None else -constraint.upper
        high = None if constraint.lower is None else -constraint.lower
    low = 0 if low is None else max(low, 0)
    return None if high is not None and high < low else (low, high)


def _judge_distance(kind, constraint, run, k, w):
    a, b = constraint.a, constraint.b
    if kind == "simultaneous-occurrences":
        if w != k:
            return ONLY_AT_TRIGGER
        if not (run.holds(a, k) and run.holds(b, k)):
            return "the two events do not both occur at the trigger position"
        if run.count(a, k) != run.count(b, k):
            return "the two occurrences at the trigger position have different numbers"
        allowed = _allowed(constraint, True)
        return "the bounds allow the two occurrences at the same time" if allowed and allowed[0] == 0 else None
    source_first = kind in ("source-before-target", "target-too-early", "target-too-late", "target-missing")
    x, y = (a, b) if source_first else (b, a)
    allowed = _allowed(constraint, source_first)
    order_only = kind.endswith(("-before-target", "-before-source"))
    if order_only and w != k:
        return ONLY_AT_TRIGGER
    if not run.holds(x, k):
        return "the event of the witness does not occur at the trigger position"
    match = run.occurrence(y, run.count(x, k))
    if match is not None and match <= k:
        return "the matching occurrence is not after the trigger position"
    if order_only:
        return "the bounds allow the two occurrences in this order" if allowed else None
    if not allowed:
        return "the bounds allow no distance in this order; another witness kind says that"
    elapsed = run.elapsed(k, w)
    if kind.endswith("-early"):
        if match != w:
            return NOT_THE_MATCH
        return None if elapsed < allowed[0] else TIME_ALLOWED
    if kind.endswith("-late"):
        if match is not None and match < w:
            return MATCH_BEFORE
        return None if allowed[1] is not None and elapsed > allowed[1] else TIME_ALLOWED
    return _never(y, match, run, w)


def _never(event, match, run, w):
    if match is not None and match <= w:
        return MATCH_BEFORE
    return OCCURS_LATER if any(run.holds(event, m) for m in range(w + 1, run.last() + 1)) else None


def _judge_clause(kind, constraint, run, k, w):
    trees = constraint.trees
    if kind in ("condition-violated", "no-pending-target", "violation-at-trigger") and w != k:
        return ONLY_AT_TRIGGER
    if kind == "condition-violated":
        return "the condition of the clause holds at the trigger position" if _true(trees["formula"], run, k) else None
    if not _true(trees["trigger"], run, k):
        return "the trigger condition does not hold at the trigger position"
    if _true(trees["skip"], run, k):
        return "the skip condition holds at the trigger position"
    # The number of the occurrence that the clause speaks of is the count of the other event.
    counted, searched = (constraint.e, constraint.f) if constraint.word == "clauseR" else (constraint.f, constraint.e)
    number = run.count(counted, k)
    match = run.occurrence(searched, number)
    if kind == "no-pending-target":
        if number == 0 or match is not None and match < k:
            return None
        return "a target is present or pending at the trigger position"
    if kind == "violation-at-trigger":
        if match != k:
            return "the matching occurrence is not at the trigger position"
        inside = _inside(0, constraint.window)
        wrong = inside if constraint.word == "clauseS" else not inside or not _true(trees["target"], run, k)
        return None if wrong else "the occurrence at the trigger position does not violate the clause"
    if number == 0 or match is not None and match <= k:
        return "no matching occurrence is pending at the trigger position"
    if kind == "left-fails-before-target":
        if match is not None and match <= w:
            return MATCH_BEFORE
        return "the left condition holds at the decided position" if _true(trees["left"], run, w, number) else None
    if kind == "target-never-occurs":
        return _never(searched, match, run, w)
    if match != w:
        return NOT_THE_MATCH
    if kind == "target-condition-fails":
        return "the target condition holds at the decided position" if _true(trees["target"], run, w) else None
    inside = _inside(run.elapsed(k, w), constraint.window)
    return None if inside == (kind == "candidate-inside-window") else TIME_ALLOWED


# ---------- the constraint on the run itself ----------

def violated(constraint, run, trigger, loop):
    """Whether the run, with its positions after `loop` repeated for ever, violates the constraint at the
    position `trigger`. Extends the run as far as this needs."""
    first, last = loop + 1, run.last()
    period = [(run.states[m], run.times[m] - run.times[m - 1]) for m in range(first, last + 1)]

    def at(position):
        """Makes the run long enough to have the position."""
        while run.last() < position:
            run.step(*period[(run.last() - last) % len(period)])
        return position

    def again(event):
        """Whether the event occurs infinitely often."""
        return any(event in run.graph.labels[state] for state, _ in period)

    if constraint.word == "sd":
        results = [_distance_violated(constraint, run, trigger, own, other, at, again)
                   for own, other in ((constraint.a, constraint.b), (constraint.b, constraint.a))
                   if run.holds(own, trigger)]
        return any(results)
    if constraint.word == "clauseI":
        return not _true(constraint.trees["formula"], run, trigger)
    if not _true(constraint.trees["trigger"], run, trigger) or _true(constraint.trees["skip"], run, trigger):
        return False
    until = constraint.word == "clauseR"
    frozen = run.count(constraint.e if until else constraint.f, trigger)
    searched = constraint.f if until else constraint.e
    seen = run.count(searched, trigger - 1)
    position = trigger
    while True:
        at(position)
        here = run.holds(searched, position)
        seen += here
        if seen > frozen or position > last and not again(searched):
            return until
        if here and seen == frozen and _inside(run.elapsed(trigger, position), constraint.window):
            if not until:
                return True
            if _true(constraint.trees["target"], run, position):
                return False
        if until and not _true(constraint.trees["left"], run, position, frozen):
            return True
        position += 1


def _distance_violated(constraint, run, trigger, own, other, at, again):
    number = run.count(own, trigger)
    while run.occurrence(other, number) is None:
        if not again(other):
            return True
        at(run.last() + 1)
    source, target = trigger, run.occurrence(other, number)
    if own == constraint.b:
        source, target = target, source
    distance = run.elapsed(source, target)
    return (constraint.lower is not None and distance < constraint.lower
            or constraint.upper is not None and distance > constraint.upper)


# ---------- files ----------

def outcome(models, properties, data):
    """What replaying a certificate gives, from the bytes of the files: `diag` and the error, CONFIRMED, or
    the reason."""
    try:
        certificate = read(data)
        graph, constraint = constraint_of(certificate, models, properties)
    except Fault as fault:
        return "diag %s" % fault
    return replay(certificate, graph, constraint)


def shows_violation(models, properties, data):
    """Whether the run of a certificate violates the constraint at its trigger position."""
    certificate = read(data)
    graph, constraint = constraint_of(certificate, models, properties)
    run, boundaries = expand(certificate, graph)
    return violated(constraint, run, boundaries[certificate.trigger], boundaries[certificate.loop])
