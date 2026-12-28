# Component files (`.tg`)

ctphi reads networks of timed automata from component files in a subset of the input language of
Kronos, as its paper describes it: S. Yovine, "Kronos: a verification tool for real-time systems",
International Journal on Software Tools for Technology Transfer 1 (1997), pages 123 to 133. This page
gives the subset, what is refused, and the diagnostics. `ctphi compose` builds the graph of such a
network and writes it as a model file, see [COMPOSING.md](COMPOSING.md). The command that will check
properties is not implemented yet (see the status in the [README](../README.md)).

## One file, one automaton

Each file describes one timed automaton, a *component*, named by the file: `Gate.tg` is the component
`Gate`. The name must be an identifier: a letter or underscore, then letters, digits and underscores.

```
#locs 2
#trans 2
#clocks 1 x
#sync open
loc: 0
  prop: Closed
  invar: TRUE
  trans:
    x >= 2 => open ; RESET{ x } ; goto 1
loc: 1
  prop: Open
  invar: x <= 5
  trans:
    x = 5 => close ; ; goto 0
```

This component needs a partner, another file that lists `open` in its `#sync`: given alone it is refused
(see below).

- **Headers** come first, in any order, each at most once. `#clocks` declares the clocks and `#sync`
  the labels on which the component synchronises. Every header may be left out. `#locs` (or `#states`,
  another spelling of it) and `#trans` must be followed by a count; after `#clocks` the count is optional.
  The counts are only compared with the file.
- **Locations** begin with `loc:` or `state:` and a number. Then come, in this order and each at most
  once, `prop:` with the propositions of the location, `invar:` with its invariant, and `trans:` with
  its edges. The initial location is the one whose `prop:` list contains `init`, or else location 0.
- **An edge** is a guard, `=>`, any number of labels, `;`, the resets, `;`, `goto` and a location. The
  resets are empty, `RESET{ x y }` (commas are allowed), or `x := 0, y := 0`.
- **Guards** combine `TRUE`, `FALSE` and comparisons `x < 3`, `<=`, `=`, `>=`, `>` with `and`, `or` and
  parentheses; `and` binds more tightly than `or`. The constant stands on the right.
- **Invariants** are conjunctions of `x < 3`, `x <= 3`, `x = 0` and `TRUE`.
- **Comments** are written `/* ... */` and do not nest. White space and line ends only separate tokens.
  A section name is written with its colon and no space between: `loc:`, not `loc :`.
- **Numbers** are natural numbers in digits, of at most 1000 digits.
- `RESET`, `goto`, `and`, `or`, `TRUE`, `true`, `FALSE`, `false`, `init` and `fresh` name no clock,
  label or proposition.

## Several files, one network

The files of a run form one network, in the order in which they are given. Each step of the network is
an edge of one component alone, or a handshake of two edges of two components on a label that both list
in `#sync`. An edge emits all its labels as events; a handshake emits those of both edges, at one
moment, and the common label once. Independent edges interleave. Names are case-sensitive; a product
file written by another tool may spell labels differently.

This is ctphi's own composition. It is not claimed to be the product that Kronos builds, which also
lets independent edges move together. That difference is not refused: a file with independent edges is
accepted, and every result is about the network described here. These uses of names are refused:

- A label that three or more components list in `#sync`: broadcast is not supported.
- A label that one component lists in `#sync` and uses, and that no other lists: its edges have no
  partner. That a component lists a label and has it on no edge is itself only a warning, but the
  label still counts as listed in the other checks named here.
- A label that one or two components list in `#sync` and that another uses without listing it.
- A clock name that two components declare. A clock belongs to one component; rename one.
- A name that is a proposition of a location and a label on an edge, anywhere in the network.

## What is refused, and what to write instead

| Written | Instead |
|---|---|
| `x - y < 3` | no equivalent: guards compare one clock with a number |
| `x < +3` | `x < 3` |
| `x < 2.5` | whole numbers: multiply every constant of all components, and every time bound of the property file, by one common factor |
| `x := 3`, `x := y` | only resets to 0: `x := 0` |
| `3 < x` | `x > 3` |
| `x == 3` | `x = 3` |
| an invariant with `or`, `>`, `>=`, or `x = 3` | upper bounds joined by `and`; put lower bounds in the guards |
| `// text` | `/* text */` |
| a label that only one component lists in `#sync`, and uses | list it in the partner's `#sync`, or remove it from `#sync` |
| a product file that Kronos generated | the component files it was made from |

A file is refused as a generated product if it contains one of three markers, also if it was written by
hand: the exact text `vector state` inside a comment; or, outside comments, the word `L` directly
followed by a `:` that no `=` follows, or the token `=C>`. If the marker is the one in a comment,
reword the comment; the other two are not part of the subset. A label or a clock named `L` is allowed,
also in `L:=0`.

## Diagnostics

A code that begins with `E` is an error: the inputs are rejected. One that begins with `W` is a warning.
The first four codes end the reading of their file; the other findings of that file are then not
reported, apart from reserved words, unsupported directives and the component's name.

| Code | Meaning |
|---|---|
| `E-TG-ENCODING` | the file is not valid UTF-8 |
| `E-TG-SYNTAX` | the text is outside the subset |
| `E-TG-NUMBER` | a number has more than 1000 digits |
| `E-TG-PRODUCT` | the file contains a generated-product marker |
| `E-TG-RESERVED` | a reserved word is used as a name |
| `E-TG-NAME` | a component's name is no identifier, or two files have the same name |
| `E-TG-DIRECTIVE` | a `#` directive is not supported, or is given twice |
| `E-TG-DUP` | a name is listed twice in `#clocks` or `#sync` |
| `E-TG-DIAGONAL` | a constraint compares the difference of two clocks |
| `E-TG-CONST` | a constant is signed or decimal |
| `E-TG-ASSIGN` | an edge assigns something else than 0 to a clock |
| `E-TG-INVARIANT` | an invariant is not a conjunction of upper bounds |
| `E-TG-CLOCK-UNDECLARED` | a clock is not in the `#clocks` of its file |
| `E-TG-LOC` | a location is defined twice, or an edge leads to one that is not defined |
| `E-TG-EMPTY` | the file has no location |
| `E-TG-INIT` | there is no initial location, or more than one |
| `E-TG-SYNC-MULTI` | an edge has two or more labels of `#sync` |
| `E-TG-CLOCK-DUP` | two components declare the same clock |
| `E-TG-SYNC-ARITY` | three or more components list a label in `#sync` |
| `E-TG-SYNC-MIXED` | a component uses a label that only others list in `#sync` |
| `E-TG-SYNC-ALONE` | only one component lists a label in `#sync`, and uses it |
| `E-TG-NAME-CLASH` | a name is both a proposition and a label |
| `W-TG-COUNT` | a count in a header differs from the file |
| `W-TG-SYNC-UNUSED` | a label of `#sync` is on no edge of the component |
| `W-TG-RESET-DUP` | an edge resets a clock twice |
| `W-TG-LIST-DUP` | a label is written twice on an edge, or a proposition twice at a location |
| `W-TG-LOCAL-SHARED` | several components use a label that none lists in `#sync`; it is one event |

The checks across files, from `E-TG-CLOCK-DUP` to `E-TG-NAME-CLASH`, the repeated component name and
`W-TG-LOCAL-SHARED` run only if every component file could be read to its end.
