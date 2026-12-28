# Model files (`.ctm`)

A model file holds any number of declarations, of three kinds:

| Declaration | What it declares |
|---|---|
| `dtg` | a discrete timed graph, see [Graphs](#graphs) |
| `network` | a network of timed automata with shared clocks and handshakes, described in the rest of this page |
| `rdtg` | a register graph; **not read in this build** |

An `rdtg` is refused with `E-FEATURE-UNAVAILABLE` at its first word. Its body is skipped up to the closing
brace, and the declarations after it are read.

The same kind of network can be given as component files of Kronos, see
[KRONOS-INPUT.md](KRONOS-INPUT.md); the last section lists the differences. `ctphi compose` turns a network
into a graph and writes it as a `dtg`, see [COMPOSING.md](COMPOSING.md). The command that will check
properties is not implemented yet (see the status in the [README](../README.md)).

## Graphs

```
// A door that a sensor opens.
dtg Door {
  events open, close;
  props lit;
  state shut;
  state opened {open, lit};
  state closing {close};
  edge shut -> opened [1, inf);
  edge opened -> closing [2, 5];
  edge closing -> shut [0, 0];
  init shut;
}
```

The parts come in this order. The list after `events` may be empty; `props` is left out if there are no
further propositions; there is at least one state. The braces after a state, which may be left out, list the
events and propositions that hold in it. The interval of an edge gives its possible durations, natural
numbers, with `inf)` for no upper bound.

A name may not be both an event and a proposition (`E-CTM-EVENT-PROP`), and the lower bound of an interval
may not be above the upper bound (`E-CTM-INTERVAL`). The names after `events` and `props` and the names of
the states each differ; a name written twice in the braces adds nothing. Every name that is used is
declared, as in a network.

## An example of a network

```
// A gate and its controller.
network Crossing {
  events lower, down, raise;
  clocks x, y;
  channels close;

  automaton Controller {
    location Idle;
    location Busy inv x <= 2;
    init Idle;
    edge Idle -> Busy sync close! reset x emit {lower};
    edge Busy -> Idle guard x >= 1 emit {raise};
  }

  automaton Gate {
    location Up;
    location Moving inv y <= 5;
    init Up;
    edge Up -> Moving sync close? reset y;
    edge Moving -> Up guard y > 0 && !(y == 3) emit {down};
  }
}
```

## The grammar of a network

`?` means at most once, `*` any number of times, `+` at least once.

```
network   ::= 'network' NAME '{' 'events' names? ';' 'clocks' names? ';' ('channels' names ';')? automaton+ '}'
names     ::= NAME (',' NAME)*
automaton ::= 'automaton' NAME '{' location+ 'init' NAME ';' edge* '}'
location  ::= 'location' NAME ('inv' bound ('&&' bound)*)? ';'
bound     ::= NAME ('<' | '<=') NUMBER
edge      ::= 'edge' NAME '->' NAME ('guard' guard)? ('sync' NAME ('!' | '?'))? ('reset' names)?
              ('emit' '{' names? '}')? ';'
guard     ::= guard '||' guard | guard '&&' guard | '!' guard | '(' guard ')' | 'true' | 'false'
            | NAME ('<' | '<=' | '==' | '>=' | '>') NUMBER
```

- A `NAME` is a letter or underscore, then letters, digits and underscores. The words of the grammar, such
  as `clocks` or `edge`, may be used as names. `true`, `false` and `fresh` are reserved and may not.
- A `NUMBER` is a natural number of at most 1000 digits. It is kept exactly.
- `!` binds more tightly than `&&`, and `&&` more tightly than `||`.
- A comment begins with `//` and goes to the end of the line.
- The words `events` and `clocks` are required even if their list is empty: `clocks ;`. The part `channels`
  is left out if there is none.
- The parts of an edge come in the order `guard`, `sync`, `reset`, `emit`.

## What it means

- **Clocks** belong to the network: two automata that name the clock `x` read and reset the same clock.
- **A location** may have an invariant, a conjunction of upper bounds. Without `inv` it is true.
- **An edge** without `guard` may always be taken, as far as its guard is concerned. `reset` sets clocks to
  0. `emit` gives the events of the edge. Both are sets: a name written twice adds nothing.
- **An edge without `sync`** is a step of its automaton alone. An edge with `sync c!` moves only together
  with an edge `sync c?` of another automaton. The step emits the events of both edges at one moment.
  If more than two automata use a channel, each pair of a sending and a receiving edge of two of them is a
  possible step.
- A channel that is used on one side only is accepted without a diagnostic; its edges can never be taken.

## Names

The names of events, clocks, channels, automata and locations are separate kinds, so that a clock and an
event may have the same name. There are two restrictions:

- A location may not have the name of an event, since a property names both in the same places.
- The names of a kind differ in the whole network. This includes locations: two automata may not both
  have a location `Idle`. Rename one of them, for example to `IdleGate`.

The name of the network differs from the names of all other declarations of the run, of any kind.

The order in which events and clocks are declared has no meaning. In the graph that `ctphi compose` writes,
the propositions and clocks of a network may stand in another order: the events and the clocks in the
order in which the automata first use them, with those that no automaton uses at the end, and the locations
in the order of their declaration.

## What is refused, and what to write instead

| Written | Instead |
|---|---|
| `x - y < 3` | no equivalent: a guard compares one clock with a number |
| `3 < x` | `x > 3` |
| `x = 3` | `x == 3` |
| `x != 3` | `!(x == 3)` |
| `x < 2.5` | whole numbers: multiply every constant of the network, and every time bound of the property file, by one common factor |
| `inv true` | leave `inv` out |
| `inv x >= 1` | only upper bounds are allowed; put lower bounds in the guards |
| `emit a` | `emit {a}` |
| `edge l -> m [1,2]` | an interval belongs to an edge of a `dtg`; use a clock and a guard |
| `channels ;` | leave `channels` out |

## Diagnostics

All are errors: the inputs are rejected. The first three end the reading of their file; its other findings
are then not reported, apart from reserved words and the refusal of an `rdtg` that stand before the error.

| Code | Meaning |
|---|---|
| `E-CTM-ENCODING` | the file is not valid UTF-8 |
| `E-CTM-SYNTAX` | the text is outside the grammar |
| `E-CTM-NUMBER` | a number has more than 1000 digits |
| `E-CTM-RESERVED` | `true`, `false` or `fresh` is used as a name |
| `E-CTM-DUP` | an event, clock, channel, automaton or location is declared twice in the network |
| `E-CTM-EVENT-LOC` | a location has the name of an event |
| `E-CTM-UNDECLARED` | an event, clock or channel is not declared in the network, or a location not in its automaton |
| `E-CTM-NAME-DUP` | another declaration has the name of the network |

A name that is refused where it is declared still counts as declared, so that its uses are not reported too.

## Checks on a network

A check of a property file names a network with `on`, like any other model. `time dense` is allowed on a
network. A causal member such as `ec` or `reaction` needs an `rdtg` and gives `E-CTP-CAUSAL`; the option
`names` also needs one and gives `E-CTP-OPTION`. Since this build does not read an `rdtg`, neither can be used
yet. The events and locations that a check names are not yet
compared with those of the network, so that a misspelt name is not reported in this build.

## Differences to component files

| | `network` in a `.ctm` file | component files (`.tg`) |
|---|---|---|
| Clocks | shared by all automata | belong to one component |
| Handshake | `sync c!` with `sync c?` | a label that two components list in `#sync` |
| Label or channel without a partner | accepted, never taken | refused if it is used |
| More than two partners | every pair of a sender and a receiver | refused |
| Events of an edge | the list after `emit`; a channel is no event | all labels of the edge, the common one included |
| Locations | names, different in the whole network | numbers in each component, with propositions |
| Negation in a guard | `!` | none |
| Comments | `// ...` to the end of the line | `/* ... */` |
