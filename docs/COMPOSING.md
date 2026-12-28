# Composing a network: `ctphi compose`

`ctphi compose` reads a network of timed automata, builds its composed graph and writes it as a `dtg` in a
model file. The states of this graph combine the locations of all automata with the values of all clocks.

```
ctphi compose [options] <model-file>... --output <file.ctm>
```

The model files are all `.ctm` files (see [MODEL-FILES.md](MODEL-FILES.md)), or all component files `.tg`,
which form one network together (see [KRONOS-INPUT.md](KRONOS-INPUT.md)).

Independent edges of different components are taken one after the other, never together. This is ctphi's own
composition; it is not claimed to be the product that Kronos builds, see
[Several files, one network](KRONOS-INPUT.md#several-files-one-network).

## Example

The file `lamp.ctm`:

```
// A lamp that goes out one or two time units after the button was pressed.
network Lamp {
  events press, dark;
  clocks x;
  channels on;

  automaton Button {
    location Ready;
    location Pressed;
    init Ready;
    edge Ready -> Pressed sync on! emit {press};
  }

  automaton Light {
    location Off;
    location On inv x <= 2;
    init Off;
    edge Off -> On sync on? reset x;
    edge On -> Off guard x >= 1 emit {dark};
  }
}
```

```
$ ctphi compose lamp.ctm --output lamp-graph.ctm
ctphi: wrote 'lamp-graph.ctm': network 'Lamp' composed, 11 states, 16 edges, constraints closed
```

The file written begins with comments: the source files, two notes on what a check of this graph can tell,
and how to read the rest. Then comes the graph, here shortened:

```
dtg Lamp {
  events press, dark;
  props Ready, Pressed, Off, On;
  state q0 {Ready, Off}; // x=0
  state q1 {Ready, Off}; // x=1
  state q2 {press, Pressed, On}; // x=0
  ...
  state q5 {Ready, Off}; // x>2
  ...
  edge q0 -> q1 [1,1];
  edge q0 -> q2 [0,0]; // Button:1+Light:1
  ...
  edge q4 -> q7 [0,0]; // Light:2
  ...
  init q0;
}
```

## How to read the file

- **States** are numbered from `q0`, the initial state. The braces hold the events of the step that led to
  the state, the location of each automaton, and for component files the propositions of the locations.
  Two states may differ only in their events or clock values.
- **Clock values** stand in the comment after a state. `x=2` is the value 2. `x>2` is any value above 2,
  the largest constant that the network compares `x` with: such values are not told apart. A clock
  that nothing compares has only the values `x=0` and `x>0`.
- **An edge with `[1,1]`** lets one time unit pass. **An edge with `[0,0]`** is a step of the network, and its
  comment says which edges of the automata it comes from. `Light:2` is the second edge of the automaton
  `Light`, counted from 1 in the order of the source. `Button:1+Light:1` is a handshake; the sending edge
  comes first. If several steps lead from one state to the same state, they are one edge, and commas
  separate them in the comment.
- **Names.** Events and propositions that no state has are declared too. The order of the names depends on the
  input:
  - For the network of a `.ctm` file, the events and the clocks stand in the order in which the automata first
    use them; those that no automaton uses follow in the order of their declaration. The propositions are the
    locations, in the order of their declaration.
  - For component files, the events stand in the order in which they first appear on an edge. The clocks stand
    file by file in the order of the `#clocks` lines, whether they are used or not. The propositions begin with
    the locations of all components, file by file; the names after `prop:` follow in the order in which they
    first appear. Location 1 of the component `A` is `A@1`.

The comments are for the reader; ctphi ignores them when it reads the file. The same inputs, in the same order
and with the same names, give the same model, byte for byte. The one part of the file that can differ is the
comment that names the source files: if a file name is not ASCII, this comment depends on how the system decodes
file names. Another order of component files changes the order of names and automata and the numbers of states.

If the invariant of an initial location does not hold at the start, the graph has one state without label
and no edge, and `compose` says so in a second line.

## Options

| Option | Meaning |
|---|---|
| `--output FILE` | the file to write, required; its name ends in `.ctm` |
| `--model ID` | which network of the `.ctm` files to compose; needed if they declare several |
| `--model-name ID` | the name of the `dtg` written; without it the name of the network, or `system` for component files |
| `--max-states N`, `--max-memory SIZE`, `--timeout DURATION` | limits of the run, see [LIMITS.md](LIMITS.md) |
| `--warnings-as-errors` | a warning rejects the inputs |

**There is no limit unless you give one.** A small network can have a very large graph. Every declared clock is
part of a state, so a clock that nothing compares can enlarge the graph without changing its labels or
durations: leave such a clock out.

**File names must be valid in the encoding of the locale.** If the locale cannot decode the name of an input, the
run is refused; under the locale `C`, this holds for every name that is not ASCII. If the name given with `--output`
is not valid, the file may be written under another name.

## Messages and exit codes

`compose` writes nothing to standard output. Diagnostics of the inputs, the summary and the reason of a failure
go to standard error. In the summary, `constraints closed` means that no guard and no invariant has a
strict comparison (`<`, `>`) or a negation.

| Exit code | Meaning | File at `--output` |
|---|---|---|
| 0 | the graph was written, perhaps with warnings | the new file |
| 3 | a limit was reached | none |
| 4 | an input was rejected | none |
| 5 | usage error | unchanged |
| 6 | internal error, output failure, or an input this build does not implement | usually none, see below |

If a limit is reached after an error was found in an input, the code is that of the error.

With exit code 6 there can still be a file at `--output`. If the run could not begin to write its output, an earlier
file is still there. If the system reports a failure of the final move although the move took effect, the
complete new file is there, although the message says that no model was written.

All files are read and checked whole, also the declarations that are not composed. If the `.ctm` files declare no
network, or several without `--model`, or none with the name given, the error is `E-MODEL-SELECT`.

## What happens to the output file

- **An earlier file at `--output` is removed at the start of the run.** This is the same for every command that
  writes a file. A run that then fails or reaches a limit leaves neither the old file nor a new one.
  After a usage error, or if the run cannot begin to write its output, the earlier file stays.
- The graph is written to a temporary file in the same directory, which is moved to `--output` when it is
  complete. A partial file never stands there.
- **Ctrl-C** ends the process at once, without a message and without cleaning up, as if it were killed. Usually
  the earlier file is then gone and there is no new one, and the temporary file
  `.<name>.ctphi-<pid>-<random>.tmp` may stay in the directory. It can be large; delete it.
- It is not promised that a file just written survives a crash of the system.
- An input is never overwritten: `--output` may not be one of the inputs, also not through a link.

## Using the file

The file is a model file like any other. Reading it can need several times the memory that the composition
needed, see [LIMITS.md](LIMITS.md#reading-a-composed-graph-back). A check on it is a check on a graph with whole
time units: it gets no verdict for dense time, even where the network would.
