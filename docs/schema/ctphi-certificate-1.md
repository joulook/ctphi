# The certificate file, version 1

A certificate shows that a model violates one check. It describes a run of the model and says where on
the run, and how, the constraint of the check is violated. An independent checker replays it: it reads
the model, the property file and the certificate, and answers CONFIRMED or REJECTED with a reason. The
checker uses the definitions of the constraints only, no part of the methods that decide checks.

This page defines the file format `ctphi-certificate-1` (files named `*.ctc`), the errors of a file, and
everything that the checker checks. Certificates exist for graphs (`dtg` declarations) and for checks
whose formula is one event distance `sd` or one raw clause `clauseI`, `clauseR` or `clauseS`.

The command [`ctphi replay`](../REPLAYING.md) reads certificates and replays them. In this build no command
writes them.

## An example

Each block below is a whole file; every line ends with a line feed. The model has one source `a` at time 0
and then waits for ever without a target `b`:

```
dtg model {
  events a, b;
  state q0 {a};
  state q1;
  edge q0 -> q1 [1,1];
  edge q1 -> q1 [1,1];
  init q0;
}
```

The property file has one check, which allows at most 5 time units from the source to the target:

```
check c1 { sd(a, b, 0, 5); }
```

This certificate shows the violation:

```
ctphi-certificate-1
tool 0.1.0
model 4ea5b53b08bc811c3597bbff9352f92b4094fef6199d296abed74435041124ef
property 604990adb581b2de2a515565e73cd90a2e4890428a17c0456723cee9f837ac3c
check c1
job c1.1
witness target-too-late
start q0
node 1 step q0 1 1
node 2 step q1 1 1
node 3 pow 2 5
part 1
part 3
part 2
trigger 0
decided 2
loop 2
end
```

The run takes the first edge of `q0` in 1 time unit (`part 1`), then the first edge of `q1` five times
(`part 3`), then once more (`part 2`), and repeats this last part for ever. The source is at the start of
the run (`trigger 0`). At the end of the second part (`decided 2`) 6 time units have passed and no target
has come, so the target is too late.

## The text

A file has printable ASCII characters and line feeds only. Words are separated by one space. There is no
space at the start or the end of a line, no empty line, no comment and no carriage return. The last line
is `end` with its line feed; nothing follows it.

```
file     ::= 'ctphi-certificate-1' LF  'tool' version LF
             ( 'model' digest LF )+  'property' digest LF
             'check' name LF  'job' job LF  'witness' kind LF  'start' name LF
             node+  part+
             'trigger' index LF  'decided' index LF  'loop' index LF  'end' LF
node     ::= 'node' count 'step' name count number LF
           | 'node' count 'cat' count count LF
           | 'node' count 'pow' count number LF
part     ::= 'part' count LF
name     ::= [A-Za-z_][A-Za-z0-9_]*
job      ::= [A-Za-z0-9_.-]+
version  ::= [A-Za-z0-9_.+-]+
digest   ::= 64 characters of [0-9a-f]
kind     ::= a witness kind of the tables below
number   ::= '0' | [1-9][0-9]*
index    ::= number
count    ::= [1-9][0-9]*
```

- **Header.** `model` gives the SHA-256 digest of all bytes of a model file; there is one line for each
  model file, in the order of the command line. `property` gives that of the property file. The files
  themselves are not named, since they may be moved. `check` is the id of the check.
- **Information.** `tool` is the version of the program that wrote the file, and `job` the name of the
  part of its work that found the violation. Both are information. They are compared with nothing, and a
  confirmed certificate says nothing about them.
- **Nodes** are numbered 1, 2, 3 and so on. A node is a piece of the run:
  - `step` *state* *edge* *duration* is one step from a state. The edge is the number of the edge among
    the edges that leave this state, counted from 1 in the order of the model file; so two edges between
    the same states are told apart.
  - `cat` *first* *second* is the first node followed by the second.
  - `pow` *node* *times* is the node repeated so many times, at least once.

  `cat` and `pow` name earlier nodes only. A node that is never used is allowed, and is checked too.
- **Parts.** The path from the start state is the sequence of the parts, each of which is a node.
- **Positions.** A position is a boundary between parts: 0 is the start of the path, and *i* is the end of
  its *i*-th part. `trigger` is the position at which the constraint is looked at; `decided` is the
  position at which the violation is certain; from position `loop` on, the rest of the path is repeated
  for ever. The positions are in the order trigger, decided, loop, two of them may be equal, and at least
  one part comes after `loop`.

## Limits

A `number` (a duration or the number of repetitions) has at most 1001 digits. A `count` or an `index` is at
most 2147483647. Names, the number of lines and the file have no limit of their own; the memory limit
of the run bounds them. Repetitions nested in each other can need much memory and time, see
[Limits of a run](../LIMITS.md#certificates-with-nested-repetitions).

## Errors of a file

A file that does not have this form is a rejected input, like a syntax error in a model file; it is not a
rejected certificate. A file gives at most one error, with its line and column; a column counts bytes
from 1.

| Code | When | Message |
|---|---|---|
| `E-CTC-VERSION` | the first line names another version | "certificate version *v* is not supported" |
| `E-CTC-SYNTAX` | something else stands where the grammar requires a word, a space or an end | "expected *what*, found *found*" |
| `E-CTC-NUMBER` | a `number` is too long | "a number may have at most 1001 digits; this one has *d*" |
| `E-CTC-NUMBER` | a `count` or `index` is too large, however many digits it has | "this number may be at most 2147483647" |
| `E-CTC-STRUCTURE` | the node numbers have a gap or a repetition | "node numbers count from 1 without gaps" |
| `E-CTC-STRUCTURE` | a node or part names a node that no earlier line declares | "node *n* is not declared before this line" |
| `E-CTC-STRUCTURE` | `pow` with 0 | "a node is repeated at least once" |
| `E-CTC-STRUCTURE` | the positions are out of order, or no part follows `loop` | "the positions must be in the order trigger, decided, loop, and the loop must not be empty" |

The file is read from left to right, and the first place at which the required thing is missing gives the
error. A *word* is a longest run of the bytes 0x21 to 0x7E. A word is judged when it has been read whole:
first its form (`E-CTC-SYNTAX`), then its size (`E-CTC-NUMBER`), then what earlier lines require of it
(`E-CTC-STRUCTURE`). An error is reported at the first character of its word, and the byte after a word is
looked at only when the word is right. The order of the positions is judged when the word of `loop` has
been read: if `trigger` is greater than `decided`, the error is at the word of `decided`, otherwise at the
word of `loop`.

In "expected *what*", a keyword is in apostrophes; where one of several may stand, all are named:

| Place | *what* |
|---|---|
| line 1 | `'ctphi-certificate-1'` |
| the first word after line 1; after `tool`; after a `model` line | `'tool'`; `'model'`; `'model' or 'property'` |
| the first word after `property`; `check`; `job`; `witness`; `start` | `'check'`; `'job'`; `'witness'`; `'start'`; `'node'` |
| the first word after a `node` line; a `part` line | `'node' or 'part'`; `'part' or 'trigger'` |
| the first word after `trigger`; `decided`; `loop` | `'decided'`; `'loop'`; `'end'` |
| after `tool`; after `model` or `property` | `a version`; `a digest of 64 lower-case hexadecimal digits` |
| after `check` or `start`, and the state of a `step`; after `job`; after `witness` | `a name`; `a job name`; `a witness kind` |
| after the number of a node | `'step', 'cat' or 'pow'` |
| a `count`; a `number` or `index` | `a positive number without leading zeros`; `a number without leading zeros` |
| between two words; after the last word of a line; after the last line | `a space`; `end of line`; `end of file` |

A word or a name that a message quotes, the version *v* included, is cut after 32 characters and followed by
`...` if it is longer. "found *found*" is the word in apostrophes;
otherwise `a space`, `end of line`, `end of file`, or another byte, such as `byte 0x0D`.

## Comparison with the other files

The certificate must have been made for exactly the files with which it is replayed. The first difference
is an error of the input; the later ones are not reported.

| Code | When | Message | Place |
|---|---|---|---|
| `E-CTC-INPUTS` | another number of model files | "the certificate is for *n* model files, but *m* are given" | the first `model` line |
| `E-CTC-INPUTS` | the digest of a model file differs | "the certificate was made for another content of this model file: '*path*'" | the digest in the first such line |
| `E-CTC-INPUTS` | the digest of the property file differs | "the certificate was made for another content of the property file" | the digest |
| `E-CTC-CHECK` | the property file has no check with the id | "no check named '*id*' in the property file" | the id |

The order of the model files counts: a certificate made for two files is refused if they are given the
other way round.

## What is checked

The checks are made in this order, and the first that fails gives the reason:

1. The start state is a state of the model, and it is its initial state.
2. The nodes, in their order. A step starts in a state of the model, this state has an edge with this
   number, and the duration lies in the interval of the edge. In `cat`, the second node starts in the
   state in which the first ends. In `pow`, the node ends in the state in which it starts.
3. The parts, in their order. Each starts in the state in which the path has arrived, the first one in the
   start state.
4. The state at the position `loop` is the state at the end of the path.
5. The part of the path from `loop` to its end takes at least 1 time unit.
6. The witness kind belongs to the constraint of the check.
7. The conditions of the witness kind, in the order given below.

The first five make sure that the path, followed by its last section again and again, is a run of the model
from its initial state on which time grows without bound. No part of it is written out, so the numbers of
repetitions may be large.

Below, an event *occurs* at a position if the state there is labelled with it. The occurrences of an event
are numbered along the run from 1, the start state included. An occurrence of one event *matches* the
occurrence of the other event with the same number. The *elapsed time* is the time from the trigger to the
decided position.

### Kinds for an event distance

In `sd(a, b, l, u)`, `a` is the source and `b` the target. The time from a source to the matching target,
negative if the target comes first, must lie between `l` and `u`, and no occurrence may lack its match. The
bounds allow a *time in this order* if a time of 0 or more, from the first of the two occurrences to the
second, gives a distance between `l` and `u`: for a source before its target the times from the greater of
`l` and 0 up to `u`, for a target before its source those from the greater of `-u` and 0 up to `-l`.

| Kind | What it shows | Conditions, in order |
|---|---|---|
| `simultaneous-occurrences` | two matching occurrences come at the same time, which the bounds do not allow | the decided position is the trigger; both events occur there; the two occurrences have the same number; the time 0 is not allowed |
| `source-before-target` | a target comes after its source or never, and the bounds allow no time in this order | the decided position is the trigger; `a` occurs there; the matching `b` is after it or missing; no time is allowed in this order |
| `target-before-source` | the same with source and target exchanged | the same with `a` and `b` exchanged |
| `target-too-early` | a target follows its source too early | `a` occurs at the trigger; the matching `b` is after it or missing; some time is allowed in this order; the matching `b` is at the decided position; the elapsed time is less than every allowed time |
| `target-too-late` | the time allowed after a source is over, and its target has not come before | `a` occurs at the trigger; the matching `b` is after it or missing; some time is allowed in this order; the matching `b` does not come before the decided position; the elapsed time is greater than every allowed time |
| `target-missing` | the target of a source never comes | `a` occurs at the trigger; the matching `b` is after it or missing; some time is allowed in this order; the matching `b` has not come up to and with the decided position; no `b` occurs after the decided position |
| `source-too-early` | a source follows its target too early | as `target-too-early` with `a` and `b` exchanged |
| `source-too-late` | the time allowed after a target is over, and its source has not come before | as `target-too-late` with `a` and `b` exchanged |
| `source-missing` | the source of a target never comes | as `target-missing` with `a` and `b` exchanged |

### Kinds for a clause

A clause is about a pair of events `e` and `f`. In `clauseR`, the occurrence of `f` that is *asked for* has
as its number the count of `e` at the trigger. In `clauseS`, the occurrence of `e` that is *forbidden in the
window* has as its number the count of `f` at the trigger. Where a kind has the condition "the clause is
triggered", the `trigger` formula holds at the trigger position and the `skip` formula does not.

| Kind | Clause | What it shows | Conditions, in order |
|---|---|---|---|
| `condition-violated` | `clauseI` | the formula does not hold | the decided position is the trigger; the formula is false there |
| `no-pending-target` | `clauseR` | the `f` asked for has come before the trigger | the decided position is the trigger; the clause is triggered; the `f` asked for is before the trigger, or it has the number 0 |
| `violation-at-trigger` | `clauseR` | the `f` asked for is at the trigger itself and is not good enough | the decided position is the trigger; the clause is triggered; the `f` asked for is at the trigger; `target` is false there, or the window does not contain 0 |
| `violation-at-trigger` | `clauseS` | the forbidden `e` is at the trigger itself | the decided position is the trigger; the clause is triggered; the `e` with the number is at the trigger; the window contains 0 |
| `left-fails-before-target` | `clauseR` | the `left` condition fails before the `f` asked for | the clause is triggered; the `f` asked for is after the trigger or missing; it has not come up to and with the decided position; `left` is false there |
| `target-condition-fails` | `clauseR` | the `f` asked for comes, but without the `target` condition | the clause is triggered; the `f` asked for is after the trigger or missing; it is at the decided position; `target` is false there |
| `target-outside-window` | `clauseR` | the `f` asked for comes at a time outside the window | the clause is triggered; the `f` asked for is after the trigger or missing; it is at the decided position; the window does not contain the elapsed time |
| `target-never-occurs` | `clauseR` | the `f` asked for never comes | the clause is triggered; the `f` asked for is after the trigger or missing; it has not come up to and with the decided position; no `f` occurs after the decided position |
| `candidate-inside-window` | `clauseS` | the forbidden `e` comes at a time inside the window | the clause is triggered; the `e` with the number is after the trigger or missing; it is at the decided position; the window contains the elapsed time |

In `left`, the count `$x` is the count of `e` at the trigger, and it is compared with the count of `f` at the
decided position.

## Reasons

A rejected certificate has one of these reasons. `<n>` is the number of a node, `<i>` that of a part.

- `the start state is not a state of the model`
- `the start state is not the initial state of the model`
- `node <n>: the source is not a state of the model`
- `node <n>: the source has no edge with this number`
- `node <n>: a step's duration is outside its edge's interval`
- `node <n>: the second node does not start where the first ends`
- `node <n>: the repeated node does not end where it starts`
- `part <i>: it does not start where the path has arrived`
- `the loop does not end where it starts`
- `the loop takes no time`
- `the witness kind does not belong to the constraint of the check`
- `for this witness kind the decided position must be the trigger position`
- `the two events do not both occur at the trigger position`
- `the two occurrences at the trigger position have different numbers`
- `the bounds allow the two occurrences at the same time`
- `the event of the witness does not occur at the trigger position`
- `the matching occurrence is not after the trigger position`
- `the bounds allow the two occurrences in this order`
- `the bounds allow no distance in this order; another witness kind says that`
- `the decided position is not the matching occurrence`
- `the time from the trigger position to the decided position does not violate the bounds`
- `the matching occurrence comes before the decided position is reached`
- `the event still occurs after the decided position`
- `the trigger condition does not hold at the trigger position`
- `the skip condition holds at the trigger position`
- `the condition of the clause holds at the trigger position`
- `a target is present or pending at the trigger position`
- `the matching occurrence is not at the trigger position`
- `the occurrence at the trigger position does not violate the clause`
- `no matching occurrence is pending at the trigger position`
- `the left condition holds at the decided position`
- `the target condition holds at the decided position`

A rejected certificate does not say that the model satisfies the check. It says only that this file does
not show a violation.

## Versions

The first line names the version of the format. Until the first release of ctphi, version 1 may still get
further witness kinds and further kinds of lines. After it, every change of the format gets a new number,
and a file with a number that the checker does not know is refused with `E-CTC-VERSION`.
