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

"""Random .ctm and .ctp texts, and groups of them, from fixed seeds: mostly well-formed, with
mutations that reach the lexical rules, the syntax and reserved words, and with choices that reach
the static checks of one file (names declared twice or not at all, in graphs and in networks, a
location with the name of an event, intervals, repeated options and
budget pairs, dependent options, the events of members, bounds) and across files (declaration names
shared by several model files, `on` to missing models, names that a model does not declare or
declares as a proposition)."""

import random

NAMES = ("a", "b", "c", "p", "q", "r", "e", "f", "g", "x", "inf", "dtg", "state", "on", "check", "empty", "skip")
EVENTS = ("a", "b", "c", "e", "f", "g")
MEMBERS = ("sd", "order", "strongsync", "rank", "oblig", "nn", "card", "ranks", "reaction_idx", "age_idx",
           "insync_idx", "repeat", "arbitrary", "burst", "repetition0", "sporadic0", "periodic0", "pattern", "se",
           "ec", "reaction", "age", "outsync", "insync", "reaction_local", "clauseI", "clauseR", "clauseS")
NOISE = (" ", "  ", "\t", "\n", "\r\n", "\r", " // note\n", "//\r", "\n\n")
INSERTS = ("{", "}", ";", ",", "(", ")", "[", "]", "->", "&&", "||", "!", "&", "|", "=", "/", "/*", "%", "@",
           "$x", "$y", "3x", "-3x", "-", "-infx", "007", "-0", "true", "false", "fresh", "é", "\u0000",
           "\ufeff", "Left@0", "Left @ 0", "#", "?", "inf", "empty")
BAD_BYTES = (b"\xff", b"\xc0\x80", b"\xed\xa0\x80", b"\xe2\x28\xa1", b"\xf4\x90\x80\x80", b"\xe2\x82", b"\x80")


def _gap(rng):
    return rng.choice(NOISE) if rng.random() < 0.15 else " "


def _join(rng, tokens):
    return "".join(token + _gap(rng) for token in tokens)


#: A number of more than 1000 digits, which ends the file with a number error.
TOO_LONG = "9" * 1001


def _nat(rng):
    if rng.random() < 0.02:
        return TOO_LONG
    return rng.choice(("0", "1", "2", "3", "5", "007", "12345678901234567890123"))


def _comma(items):
    tokens = []
    for index, item in enumerate(items):
        if index:
            tokens.append(",")
        tokens.append(item)
    return tokens


#: Names of a network: one pool for all kinds, so that a name is often of several kinds.
SHARED = ("a", "b", "c", "x", "y", "p", "q")
#: More names, for locations only: the locations of a network must differ from each other and from its events.
LOCATIONS = ("l", "m", "n", "l0", "l1", "l2", "m0", "m1", "m2")


def _network_number(rng):
    return TOO_LONG if rng.random() < 0.002 else rng.choice(("0", "1", "2", "3", "5", "007", "12345678901234567890"))


def _guard(rng, atoms, clock):
    """The tokens of a guard of the given number of atoms, with `!` and parentheses."""
    if atoms == 1:
        if rng.random() < 0.2:
            tokens = [rng.choice(("true", "false"))]
        else:
            tokens = [clock(), rng.choice(("<", "<=", "==", ">=", ">")), _network_number(rng)]
    else:
        left = rng.randint(1, atoms - 1)
        tokens = _guard(rng, left, clock) + [rng.choice(("&&", "||"))] + _guard(rng, atoms - left, clock)
    if rng.random() < 0.25:
        tokens = ["("] + tokens + [")"]
    return ["!"] + tokens if rng.random() < 0.15 else tokens


def _network(rng, name):
    """The tokens of a network of one to three automata. With small probabilities a name is repeated,
    not declared, a reserved word, or a location with the name of an event or of another automaton's
    location."""
    word = rng.choice(("true", "fresh"))

    def names(low, high):
        chosen = rng.sample(SHARED, rng.randint(low, high))
        roll = rng.random()
        if chosen and roll < 0.05:
            chosen[rng.randrange(len(chosen))] = word
        elif chosen and roll < 0.1:
            chosen.append(rng.choice(chosen))
        elif roll < 0.13:
            chosen += [word, word]
        return chosen

    def use(declared, others=()):
        if not declared or rng.random() < 0.01:
            return rng.choice(("z", word) + tuple(others))
        return rng.choice(declared)

    events, clocks, channels = names(0, 3), names(0, 3), names(0, 2)
    tokens = ["network", name, "{", "events"] + _comma(events) + [";", "clocks"] + _comma(clocks) + [";"]
    if channels:
        tokens += ["channels"] + _comma(channels) + [";"]
    free = [text for text in SHARED + LOCATIONS if text not in events]
    rng.shuffle(free)
    common = rng.choice(events + ["s", word]) if rng.random() < 0.08 else None
    automata = []
    used = []
    for _ in range(rng.randint(1, 3)):
        automaton = rng.choice(automata) if automata and rng.random() < 0.03 else rng.choice(("A", "B", "C", "x"))
        if automaton in automata and rng.random() < 0.9:
            automaton += str(len(automata))
        if rng.random() < (0.4 if word in automata else 0.04):
            automaton = word
        automata.append(automaton)
        locations = [free.pop() for _ in range(rng.randint(1, 4))]
        roll = rng.random()
        if roll < 0.03:
            locations.append(rng.choice(locations))
        elif roll < 0.05 and used:
            locations.append(rng.choice(used))
        elif roll < 0.07 and events:
            locations.append(rng.choice(events))
        elif roll < 0.10:
            locations += [word] * rng.randint(1, 2)
        if common:
            locations.append(common)
        tokens += ["automaton", automaton, "{"]
        for location in locations:
            tokens += ["location", location]
            if clocks and rng.random() < 0.4:
                for index in range(rng.randint(1, 3)):
                    tokens += ["&&" if index else "inv", use(clocks), rng.choice(("<", "<=")), _network_number(rng)]
            tokens += [";"]
        tokens += ["init", use(locations, used), ";"]
        for _ in range(rng.randint(0, 5)):
            tokens += ["edge", use(locations, used), "->", use(locations, used)]
            if rng.random() < 0.5:
                tokens += ["guard"]
                if clocks:
                    tokens += _guard(rng, rng.randint(1, 6), lambda: use(clocks))
                else:
                    tokens += [rng.choice(("true", "false"))]
            if channels and rng.random() < 0.6:
                tokens += ["sync", use(channels), rng.choice("!?")]
            if clocks and rng.random() < 0.4:
                tokens += ["reset"] + _comma([use(clocks) for _ in range(rng.randint(1, 3))])
            if rng.random() < 0.5:
                tokens += ["emit", "{"] + _comma([use(events) for _ in range(rng.randint(0, 3))]) + ["}"]
            tokens += [";"]
        tokens += ["}"]
        used += locations
    return tokens + ["}"]


def _declaration(rng, name, events_pool=EVENTS[:3], props_pool=("p", "s", "t")):
    """The tokens of one declaration: a dtg, a network, or sometimes an rdtg (unavailable).
    A dtg may repeat an event, a proposition or a state, declare a proposition that is an event,
    use undeclared names in labels, edges and `init`, or give an edge an empty interval."""
    kind = rng.random()
    if kind < 0.1:
        return ["rdtg", name, "{", "events", "a", ";", "{", "}", "}"]
    if kind < 0.5:
        return _network(rng, name)
    events = rng.sample(events_pool, rng.randint(0, len(events_pool)))
    if events and rng.random() < 0.1:
        events.append(rng.choice(events + ["true"]))
    props = rng.sample(props_pool, rng.randint(0, 2))
    if rng.random() < 0.1:
        props.append(rng.choice(events_pool + ("Left@0", "true")))
    if props and rng.random() < 0.08:
        props.append(rng.choice(props))
    states = ["q%d" % i for i in range(rng.randint(1, 4))]
    if rng.random() < 0.2:
        # A repeated state, whose label must still be checked.
        states.append(rng.choice(states + ["true"]))
    tokens = ["dtg", name, "{", "events"] + _comma(events) + [";"]
    if props:
        tokens += ["props"] + _comma(props) + [";"]
    vocabulary = events + props
    for state in states:
        tokens += ["state", state]
        if rng.random() < 0.6:
            labels = rng.sample(vocabulary, rng.randint(0, len(vocabulary)))
            if rng.random() < 0.15:
                labels.append(rng.choice(("z", "true", "c@0")))
            tokens += ["{"] + _comma(labels) + ["}"]
        tokens += [";"]
    targets = states + ["q9"] if rng.random() < 0.15 else states
    for _ in range(rng.randint(0, 5)):
        lower = rng.choice(("0", "1", "2", "3", "01"))
        upper = rng.choice(("0", "1", "2", "3", "5")) if rng.random() < 0.8 else None
        if upper and rng.random() < 0.03:
            upper = TOO_LONG
        tokens += ["edge", rng.choice(targets), "->", rng.choice(targets), "[", lower, ","]
        tokens += [upper, "]"] if upper else ["inf", ")"]
        tokens += [";"]
    tokens += ["init", rng.choice(targets + ["true"] if rng.random() < 0.05 else targets), ";", "}"]
    return tokens


def ctm_tokens(rng):
    """The tokens of a random model file of zero to three declarations, whose names sometimes
    repeat."""
    tokens = []
    names = []
    for index in range(rng.randint(0, 3)):
        roll = rng.random()
        if names and roll < 0.12:
            name = rng.choice(names)
        elif roll < 0.15:
            name = rng.choice(("true", "inf", "dtg"))
        else:
            name = "M%d" % index
        if name in names and rng.random() < 0.5:
            # A later dtg of the same file with a valid body and a repeated name.
            tokens += ["dtg", name, "{", "events", "a", ";", "state", "q", ";", "init", "q", ";", "}"]
            continue
        names.append(name)
        tokens += _declaration(rng, name)
    return tokens


# ---------- property files ----------

class _Vocabulary:
    """The names a property file draws from: event-like names for event slots, and names for
    proposition atoms."""

    def __init__(self, events=EVENTS, props=("p", "s", "skip", "within"), extra=("p", "z", "true")):
        self.events = events
        self.props = props
        self.extra = extra

    def ev(self, rng):
        return rng.choice(self.extra) if rng.random() < 0.08 else rng.choice(self.events)

    def prop(self, rng):
        return rng.choice(self.props + ("z", "fresh")) if rng.random() < 0.2 else rng.choice(self.props)


def _bound(rng, low):
    if low and rng.random() < 0.1:
        return ["-inf"]
    if not low and rng.random() < 0.1:
        return ["inf"]
    return [rng.choice(("-3", "-0", "0", "1", "2", "4"))]


def _sint(rng):
    if rng.random() < 0.1:
        return ["empty"]
    if rng.random() < 0.2:
        lower = ["(", "-inf"]
    else:
        lower = [rng.choice("[("), rng.choice(("-2", "0", "1", "3"))]
    if rng.random() < 0.2:
        return lower + [",", "inf", ")"]
    return lower + [",", rng.choice(("0", "2", "-1", "5")), rng.choice("])")]


def _state_formula(rng, depth, words, pair):
    """A clause formula; `#` atoms mostly over the clause pair, so that the atom rules are met as
    often as broken."""
    roll = rng.random()
    if depth > 0 and roll < 0.25:
        return _state_formula(rng, depth - 1, words, pair) + [rng.choice(("&&", "||"))] \
            + _state_formula(rng, depth - 1, words, pair)
    if depth > 0 and roll < 0.35:
        return ["!"] + _state_formula(rng, depth - 1, words, pair)
    if depth > 0 and roll < 0.45:
        return ["("] + _state_formula(rng, depth - 1, words, pair) + [")"]
    ev = lambda: rng.choice(pair) if rng.random() < 0.7 else words.ev(rng)
    atom = rng.random()
    if atom < 0.2:
        return [rng.choice(("true", "false"))]
    if atom < 0.35:
        return ["#", ev(), rng.choice(("<", "<=", "==", ">=", ">")), "$x"]
    if atom < 0.5:
        return ["#", ev(), rng.choice(("<", "==", ">")), "#", ev()]
    if atom < 0.6:
        return [rng.choice(("c@0", "c@07", "Left@12"))]
    return [words.prop(rng)]


def _member(rng, words):
    word = rng.choice(MEMBERS)
    ev = lambda: words.ev(rng)
    nat = lambda: [_nat(rng)]
    if word in ("sd", "reaction_idx", "age_idx", "reaction", "age", "reaction_local"):
        e = ev()
        body = [e, ",", e if rng.random() < 0.15 else ev(), ","] + _bound(rng, True) + [","] + _bound(rng, False)
    elif word in ("order", "ec"):
        e = ev()
        body = [e, ",", e if rng.random() < 0.15 else ev()]
    elif word == "strongsync":
        body = _comma([ev() for _ in range(rng.randint(1, 3))]) + [";", rng.choice(("0", "2", "inf"))]
    elif word in ("rank", "oblig", "nn", "card"):
        return _rankitem(rng, word, words)
    elif word == "ranks":
        items = [_rankitem(rng, rng.choice(("rank", "oblig", "nn", "card")), words) for _ in range(rng.randint(1, 3))]
        tokens = ["ranks", "{"]
        for index, item in enumerate(items):
            tokens += ([";"] if index else []) + item
        return tokens + ["}"]
    elif word in ("insync_idx", "insync"):
        body = _comma([ev() for _ in range(rng.randint(1, 3))]) + [";", ev(), ";", rng.choice(("1", "inf"))]
    elif word == "outsync":
        body = [ev(), ";"] + _comma([ev() for _ in range(rng.randint(1, 3))]) + [";", "2"]
    elif word in ("repeat", "repetition0", "sporadic0"):
        body = [ev(), ","] + nat() + [",", rng.choice(("inf", "2", "9")), ","] + nat()
    elif word == "arbitrary":
        spans = [["(", _nat(rng), ",", rng.choice(("inf", "4")), ")"] for _ in range(rng.randint(1, 3))]
        body = [ev(), ";"] + sum(([","] * bool(i) + span for i, span in enumerate(spans)), [])
    elif word == "burst":
        body = [ev(), ","] + nat() + [","] + nat() + [","] + nat()
    elif word == "periodic0":
        body = [ev(), ","] + nat() + [","] + nat()
    elif word == "pattern":
        body = [ev(), ","] + nat() + [";"] + _comma([_nat(rng) for _ in range(rng.randint(1, 3))]) + [";"] \
            + nat() + [","] + nat()
    elif word == "se":
        body = [ev()]
    else:
        e = ev()
        pair = (e, e if rng.random() < 0.1 else ev())
        head = [pair[0], ",", pair[1], ";"]
        if word == "clauseI":
            body = head + _state_formula(rng, 2, words, pair)
        elif word == "clauseR":
            within = rng.choice((["empty"], ["[", "1", ",", "2", ")"], ["(", "0", ",", "inf", ")"],
                                 ["[", "3", ",", "1", "]"], ["(", "5", ",", "3", ")"]))
            body = head + ["trigger"] + _state_formula(rng, 2, words, pair) + [";", "skip"] \
                + _state_formula(rng, 1, words, pair) + [";", "left"] + _state_formula(rng, 1, words, pair) \
                + [";", "within"] + within + [";", "target"] + _state_formula(rng, 1, words, pair)
        else:
            within = rng.choice((["[", "0", ",", "2", ")"], ["[", "1", ",", "2", "]"], ["(", "3", ",", "inf", ")"],
                                 ["[", "0", ",", "inf", ")"], ["[", "2", ",", "inf", ")"], ["[", "1", ",", "3", ")"]))
            body = head + ["trigger"] + _state_formula(rng, 1, words, pair) + [";", "skip"] \
                + _state_formula(rng, 1, words, pair) + [";", "within"] + within
    return [word, "("] + body + [")"]


def _rankitem(rng, word, words):
    ev = lambda: words.ev(rng)
    if word == "rank":
        return ["rank", "(", ev(), ";", ev(), ",", ev(), ";"] + _sint(rng) + [")"]
    if word == "oblig":
        return ["oblig", "(", ev(), "->", ev(), ","] + _sint(rng) + [")"]
    if word == "nn":
        return ["nn", "(", ev(), ",", ev(), ","] + _sint(rng) + [")"]
    return ["card", "(", ev(), "<=", ev(), ")"]


def _formula(rng, depth, words):
    roll = rng.random()
    if depth > 0 and roll < 0.3:
        return _formula(rng, depth - 1, words) + [rng.choice(("&&", "||"))] + _formula(rng, depth - 1, words)
    if depth > 0 and roll < 0.4:
        return ["!"] + _formula(rng, depth - 1, words)
    if depth > 0 and roll < 0.5:
        return ["("] + _formula(rng, depth - 1, words) + [")"]
    return _member(rng, words)


OPTION_CHOICES = (["time", "integer"], ["time", "dense"], ["backend", "obs"], ["backend", "lbl"],
                  ["backend", "both"], ["kleene"], ["lms"], ["reference", "strict"],
                  ["reference", "nondecreasing"], ["names", "raw"], ["names", "identity"])


def _options(rng, words):
    """Zero to three options; budgets with ordered, reversed, equal or unknown pairs, so that
    repeated options and pairs and the dependent-option rule are reached."""
    tokens = []
    for _ in range(rng.choice((0, 0, 1, 1, 2, 3))):
        if rng.random() < 0.3:
            pair = rng.choice((("a", "b"), ("b", "a"), ("a", "a"), ("a", "z"), ("p", "a"), ("true", "b")))
            if rng.random() < 0.3:
                pair = (words.ev(rng), words.ev(rng))
            tokens += ["budget", "(", pair[0], ",", pair[1], ")", rng.choice(("1", "3"))]
        else:
            tokens += rng.choice(OPTION_CHOICES)
    return tokens


def _checks(rng, words, models):
    """The tokens of zero to three checks, on models drawn from models (or with `on` omitted)."""
    tokens = []
    names = []
    for index in range(rng.randint(0, 3)):
        if names and rng.random() < 0.1:
            name = rng.choice(names)
        else:
            name = rng.choice(("C", "D", "K", "inf", "on")) + str(index)
            if rng.random() < 0.03:
                name = "true"
        names.append(name)
        tokens += ["check", name]
        if rng.random() < 0.75:
            tokens += ["on", rng.choice(models)]
        tokens += _options(rng, words)
        tokens += ["{"] + _formula(rng, 2, words) + [";", "}"]
    return tokens


def ctp_tokens(rng):
    """The tokens of a random property file of zero to three checks."""
    return _checks(rng, _Vocabulary(), ("M", "N", "dtg", "true", "fresh"))


def mutate(rng, tokens):
    """Applies zero to two token mutations."""
    tokens = list(tokens)
    for _ in range(rng.choice((0, 0, 1, 1, 2))):
        if not tokens:
            tokens.append(rng.choice(INSERTS))
            continue
        index = rng.randrange(len(tokens))
        action = rng.random()
        if action < 0.3:
            del tokens[index]
        elif action < 0.6:
            tokens.insert(index, rng.choice(INSERTS))
        elif action < 0.8:
            tokens[index] = rng.choice(NAMES + ("true", "false", "fresh"))
        else:
            other = rng.randrange(len(tokens))
            tokens[index], tokens[other] = tokens[other], tokens[index]
    return tokens


def render(rng, tokens):
    """The bytes of a file: the tokens with random spacing and comments, sometimes a byte-order mark,
    a bad byte sequence, or no final line end."""
    text = _join(rng, tokens)
    if rng.random() < 0.5:
        text = text.rstrip(" ")
    data = text.encode("utf-8")
    if rng.random() < 0.1:
        data = b"\xef\xbb\xbf" + data
    if rng.random() < 0.08:
        cut = rng.randint(0, len(data))
        data = data[:cut] + rng.choice(BAD_BYTES) + data[cut:]
    return data


def ctm(seed):
    """A random model file from a seed."""
    rng = random.Random(seed)
    return render(rng, mutate(rng, ctm_tokens(rng)))


def ctp(seed):
    """A random property file from a seed."""
    rng = random.Random(seed)
    return render(rng, mutate(rng, ctp_tokens(rng)))


def _quiet(rng, tokens):
    """The bytes of a file of a group: plain spacing, and only rarely a mutation, so that most
    groups parse successfully and reach the cross-file step."""
    if rng.random() < 0.08:
        tokens = mutate(rng, tokens)
    return _join(rng, tokens).encode("utf-8")


def group(seed):
    """A random group from a seed, as a list of (name, bytes): one to three model files whose
    declaration names are drawn from a small pool (so they are shared within and across files),
    then one property file whose checks name those models, a missing one, or none."""
    rng = random.Random(seed)
    pool = ("M", "N", "K")
    files = []
    declared = []
    for index in range(rng.randint(1, 3)):
        tokens = []
        for _ in range(rng.choice((0, 1, 1, 1, 2, 2))):
            name = rng.choice(pool)
            if rng.random() < 0.03:
                name = "true"
            declared.append(name)
            tokens += _declaration(rng, name, events_pool=("a", "b", "c"), props_pool=("p", "s"))
        files.append(("m%d.ctm" % index, _quiet(rng, tokens)))
    words = _Vocabulary(events=("a", "b", "c", "a", "b"), props=("p", "s", "a"), extra=("p", "s", "z", "true"))
    models = tuple(declared) + ("X", "true") if declared else ("M", "X")
    files.append(("P.ctp", _quiet(rng, _checks(rng, words, models))))
    return files
