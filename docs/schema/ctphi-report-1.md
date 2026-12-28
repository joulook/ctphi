# Report schema `ctphi-report-1`

This document defines the reports that `ctphi check` and [`ctphi replay`](../REPLAYING.md) write, in
their text form (`--format text`, the default) and their JSON form (`--format json`). Both forms carry the same
content. The schema checker in `oracles/schema/` implements the rules below, independently of the
Java writers, and the golden reports in `fixtures/reports/` are checked by it.

## Contents

1. Principles
2. Publication and completeness
3. The JSON form
4. The text form
5. Which records a report lists
6. Exit codes and status fields
7. Identifiers
8. Vocabulary
9. Principles, checker rules and fixtures
10. Versioning

## 1. Principles

- **P1. No verdict for an unfinished check.** A report never states a verdict (HOLDS, FAILS,
  UNKNOWN, a dense-time verdict, or a replay outcome CONFIRMED or REJECTED) for a check or a
  certificate whose evaluation did not complete. LIMIT and INTERRUPTED are operational statuses,
  never verdicts, and are written in a form that cannot be read as one.
- **P2. Completeness is decidable from the output.** A report file is complete because it is
  published atomically. A report on standard output is complete only if it ends with its
  end-of-report marker and parses as a whole.
- **P3. Nothing the run did not obtain.** A report never states a model fact, file hash, clause
  value, verdict or confirmation that the run did not obtain. Such a field is `null`, or absent
  where this document says so. Every input is identified by its path and its hash, or `null`.
- **P4. Coverage, for `check`.** Once the inputs are accepted, every selected check appears exactly
  once, in property-file order. While they are not, the report lists no check.
- **P5. Text and JSON carry the same content.** Section 4 gives the correspondence.
- **P6. `replay` reports are a different kind.** They give one outcome per certificate, CONFIRMED,
  or REJECTED with a reason, and never state HOLDS, FAILS or UNKNOWN.
- **P7. Every verdict states its basis.** A completed check states its semantics, its basis
  identifiers (none only for an UNKNOWN without clause values, which claims nothing; a HOLDS or
  FAILS reached although some values were unknown lists `decided-for-all-unknown-values`), its caveats, every clause value with its certificate and the independent checker's
  outcome, and its evidence status: certified, not certified, or not applicable.

## 2. Publication and completeness

- With `--output FILE`, the report is written to a temporary file in the same directory, named
  `.<name>.ctphi-<pid>-<random>.tmp`, where `<name>` is the first 32 characters (code points) of
  the name of `FILE` (all of it if shorter), so that the temporary name stays short, and
  `<random>` is 16 random hexadecimal digits; it is created only if no file of that name exists;
  if one does, new digits are drawn, for at most 8 names. When the run starts, the temporary file
  is created first, and then an existing `FILE` is removed. The file is forced to storage, closed
  and moved onto `FILE` in one atomic step. What each failure leaves:
  - the file system reports that the temporary file cannot be created: nothing is created, and an
    existing `FILE` is unchanged;
  - the creation fails otherwise, by an internal error that may strike after the file was created:
    the file of the candidate name is deleted, and an existing `FILE` is unchanged;
  - an existing `FILE` cannot be removed: it stays, and the temporary file is deleted;
  - writing, forcing, closing or moving fails: the temporary file is closed and deleted, each
    once; an earlier `FILE` was already removed, so neither an old report nor a new one remains.

  In each case no report is published; standard error says so, then names each cleanup step that
  failed, whatever the failure: a temporary file that could not be closed, and one that could not
  be deleted and was left, under a name that never equals the name of `FILE`. Every path in such
  a message is written whole, never shortened.
- Without `--output`, the report goes to standard output. If writing fails, the receiver holds a
  prefix of the report, which is no report, or, if only the final write or flush failed, possibly
  the complete report; standard error says which of the two cases it is ("no complete report was
  delivered", or "delivery of the report could not be confirmed").
- In both cases the exit code is then 6.
- A complete report ends with its status fields and its end-of-report marker: in JSON the members
  `interrupted`, `exit` and `end` and the closing brace, in text the lines
  `status: interrupted=<yes|no> exit=<code|none>` and `END ctphi-report-1`. A document cut
  anywhere before its end is not a report.

## 3. The JSON form

One JSON document (RFC 8259) in printable ASCII (U+0020 to U+007E) and line feeds between tokens.

Strings are written in one canonical spelling: in double quotes; the quote and the backslash as
`\"` and `\\`; U+0008, U+0009, U+000A, U+000C and U+000D as `\b`, `\t`, `\n`, `\f` and `\r`;
every other character below U+0020, U+007F and every character above it as `\u` followed by four
lower-case hexadecimal digits, one escape per UTF-16 unit, so that a character beyond the Basic
Multilingual Plane is a surrogate pair; every other character as itself. A surrogate without its
partner, which a path or a text from the inputs may contain, is written as its own escape and
kept as it is: nothing is replaced. A reader must accept every spelling of a string that RFC 8259
allows within printable ASCII, such as `\/`, upper-case hexadecimal digits, or an escaped
printable character, and must keep lone surrogates. Counts are JSON numbers, in the same ranges in
both forms: states, edges and measurements from 0 to 9223372036854775807 (2^63 - 1), and lines
and columns of diagnostics from 1 to 2147483647 (2^31 - 1). Values that come from input constants or from arithmetic on them (lag bounds, budgets) are JSON
strings of decimal digits, so that no reader rounds them. The members appear in the order given.

### Top level

| Member | Value |
|---|---|
| `schema` | `"ctphi-report-1"` |
| `tool` | `{"name": "ctphi", "version": <string>}` |
| `command` | `"check"` or `"replay"` |
| `inputs` | array of input objects, one per input file, in command-line order |
| `diagnostics` | array of diagnostic objects |
| `inputsAccepted` | `true` once every input was completely read and statically checked without rejection: then no diagnostic is an error and every input has its `sha256`; otherwise `false`, and there is an error diagnostic or a `stop` |
| `model` | model object, or `null` |
| `stop` | `{"status": "LIMIT"\|"INTERRUPTED", "limit": "states"\|"memory"\|"time"\|null}` exactly when a resource limit or an interrupt ended the running phase outside every check or replay: while the inputs were read or checked, while the model was built, at the start of a check or replay, between two or after the last (section 5); `limit` is the kind, `null` exactly for INTERRUPTED; otherwise `null` |
| `checks` | (`check` only) array of check records |
| `certificates` | (`replay` only) array of certificate records |
| `interrupted` | `true` or `false` |
| `exit` | the exit code, a number, or `null` exactly when `interrupted` is `true` |
| `end` | `"ctphi-report-1"` |

A `check` report has `checks` and no `certificates`; a `replay` report has `certificates` and no
`checks`.

### Inputs

Each element of `inputs` is
`{"path": <string>, "kind": "tg"|"ctm"|"ctp"|"ctc", "sha256": <string>|null}`. The inputs are those
of the command, in order: one or more model files, all `tg` or all `ctm`; then one property file,
`ctp`; then, for `replay`, one or more certificates, `ctc`, and for `check` none. No two inputs
have one path: one file given as two inputs, whatever their kinds, is refused at the start. The path is as
given on the command line, and not empty. `sha256` is 64 lower-case hexadecimal digits when the run read the
complete bytes of the file, and `null` otherwise: the file was not read, or not completely, because
the run was interrupted or limited first, it could not be read, or it was skipped after another
input was rejected. It is never the string `"null"`.

### Diagnostics

`{"severity": "error"|"warning", "code": <string>, "file": <string>|null, "line": <number>|null,
"column": <number>|null, "message": <string>}`. The code is `E` or `W` followed by one or more
groups of a hyphen and upper-case letters or digits, for example `W-TG-COUNT`. Lines and columns
count from 1, up to 2^31 - 1; a line is given only with a file, a column only with a line. A
message quotes a name taken from an input with at most 32 code points: a longer name is cut after
its first 32 code points, never inside a character, and followed by `...` (inside the quotes when
the message quotes the name). Numeric values and paths in a message are written whole. Other text
quoted from an input is cut in the same way as a name. This includes the unexpected token of a syntax
error, also if it is a number, and a numeric spelling that a component file may not use, such as `-3`
or `2.5`.

Three codes have a fixed meaning; other codes may appear.

| Code | Meaning |
|---|---|
| `E-IO-READ` | an input file could not be read completely |
| `E-CHECK-UNKNOWN` | a `--check` id names no check of the property file |
| `E-FEATURE-UNAVAILABLE` | an input needs a model kind or feature that this build does not implement |

An error with the code `E-FEATURE-UNAVAILABLE` gives exit code 6; an error with any other code is a
rejected input, exit code 4 (section 6). Every cause of exit code 4 is written as an error
diagnostic, so that the exit code follows from the report: an input that cannot be read
(`E-IO-READ`); a `--check` id that names no check (`E-CHECK-UNKNOWN`); a syntax or static error; a
formula outside the supported fragments; under `--warnings-as-errors`, each warning, which is then
written with the severity `error`; and, for `replay`, a given certificate, selected or not, that is
malformed, whose recorded digests do not match its inputs, or that names no check of the property
file; no given certificate for a selected check; and certificates to replay for checks on different
models.

### Model

`null`, or, when the model was completely built:
`{"name": <string>, "kind": "dtg"|"network"|"rdtg", "states": <number>, "edges": <number>,
"closed": true|false|null, "invalidInit": true|false, "components": [<string>, ...]}`.
For a network, `states` and `edges` are those of its composed graph, `closed` says whether the
network is closed, and `components` lists its components, at least one; for the other kinds
`closed` is `null` and `components` is empty. `invalidInit` is `true` when no initial state is
valid.

A `null` model means one of: the inputs were not accepted; or a stop came after acceptance but
before the model was completely built. A report with accepted inputs and a `null` model has a
`stop`.

### Check records

Each record has one of three forms.

**Completed** (a verdict was reached):

| Member | Value |
|---|---|
| `id` | the check id |
| `evaluated` | `true` |
| `complete` | `true` |
| `status` | `"HOLDS"`, `"FAILS"` or `"UNKNOWN"` |
| `semantics` | `"integer"`, `"tick"`, `"identity"` or `"raw"` |
| `property` | the property as written in the property file |
| `compiled` | `{"jobs": [{"job": <string>, "description": <string>}, ...], "pairs": [{"events": [<string>, <string>], "lagBound": <digits>|"infinite", "budget": <digits>|null, "budgetSufficient": true|false|null}, ...]}`; each job id appears once; `budgetSufficient` is `null` exactly when `budget` is |
| `dense` | `{"status": "HOLDS"|"FAILS"|"NONE"|"NOT_REQUESTED", "text": <string>|null, "basis": [<identifier>, ...]}`; `NOT_REQUESTED` when dense time was not asked for; `NONE` when it was but no dense verdict follows, with `text` stating the result actually obtained; `text` is `null` otherwise; `basis` is non-empty exactly for `HOLDS` and `FAILS`, and holds dense-basis identifiers, each once |
| `unknownReason` | `null` unless `status` is `"UNKNOWN"`; then a non-empty array of every reason that contributed an unknown value, in this order: `{"reason": "budget", "pairs": [[<string>, <string>], ...], "clauses": [<string>, ...]}`, present exactly when some clause has the value `"?"`, naming exactly those clauses in order and, each once, at least one compiled pair whose budget was not sufficient; then `{"reason": "distinct-event-timestamps-required", "events": [<string>, ...]}`, present exactly when some precheck failed, naming exactly the failed events in the order of the prechecks |
| `limit` | `null` |
| `basis` | array of basis identifiers, each once: what the values obtained for the check rest on. A member of the property whose precheck failed contributes none. The array is empty only when `status` is `"UNKNOWN"` and `clauses` is empty, so that no value was obtained. A `"HOLDS"` or `"FAILS"` with a clause of value `"?"` or a failed precheck lists `decided-for-all-unknown-values`, also when it has no clause; no other record lists it |
| `pending` | the pending identifiers among `basis`, then `dense.basis`, then the clauses' `evidence`, each once, in order of first appearance |
| `caveats` | array of `{"id": <caveat identifier>, "events": [<string>, ...]}`, each identifier once; `events` is non-empty exactly for `distinct-event-timestamps-required`, each event once |
| `prechecks` | array of `{"job": <string>, "event": <string>, "result": "passed"|"failed"}`, the distinct-timestamp prechecks of the check, `[]` when it has none; each names a job of `compiled` that no clause and no other precheck names, and an event that no other precheck names. A check with prechecks has no `dense` status `"HOLDS"`, and neither `basis` nor `dense.basis` lists `dense-closed-network-exact`; a decided `"FAILS"` may have a dense `"FAILS"` on another basis |
| `clauses` | array of `{"job": <string>, "value": "true"|"false"|"?", "decides": true|false, "certificate": <string>|null, "checker": "CONFIRMED"|null, "evidence": [<identifier>, ...]}`; only a `"false"` clause has a certificate, every deciding `"false"` clause has one; `checker` is `"CONFIRMED"` exactly when `certificate` is not `null`, and so is `evidence` non-empty, with each identifier once; `job` is a job of `compiled`, and no two clauses name the same job. A member of the property whose precheck failed has no clause: its own jobs are not run |
| `certified` | `null` unless `status` is `"FAILS"`; then `true` if some clause is `"false"` and decides the verdict (its certificate was confirmed by the independent checker), `false` (not certified) if no false clause decides it |
| `stats` | object of measurements: names of a lower-case letter followed by letters and digits, values numbers from 0 to 2^63 - 1 |

**Started but incomplete** (the evaluation began, no verdict was reached): exactly `id`,
`evaluated: true`, `complete: false`, `status` (`"LIMIT"` or `"INTERRUPTED"`), `limit`
(`"states"`, `"memory"` or `"time"` for LIMIT, `null` for INTERRUPTED), `semantics`, `caveats` and
`stats`, in that order. It lists no prechecks; its caveats may include
`distinct-event-timestamps-required` with the events to be prechecked.

**Not evaluated** (selected, but its evaluation never started): exactly `id`, `evaluated: false`,
`status` (`"LIMIT"` or `"INTERRUPTED"`) and `limit`, in that order.

A check whose start-of-check poll of the time limit and interrupt flag raised has not started.
When the model is `null`, every record is not evaluated. A started record with the limit `states`
or `memory` was stopped inside its own evaluation, and the run went on. A started record with
`time` or INTERRUPTED ended the run inside its evaluation: then `stop` is `null`, and every record
after it is not evaluated, with that record's `status` and `limit`. Otherwise the not-evaluated
records were kept from starting by the run's stop: each has the `status` and `limit` of `stop`,
and every record after the first of them is not evaluated.

If a `.tg` file is among the inputs, every completed and every started record lists the caveat
`tg-not-kronos-product`. A completed record whose basis lists `pattern-formal-reading` also lists
it as a caveat. A completed record lists the caveat `distinct-event-timestamps-required` exactly
when it has prechecks, and its `events` are then exactly the prechecked events, in the order of
`prechecks`. A precheck is decided exactly, so its result is `passed` or `failed`; it never decides
the verdict by itself and has no certificate. A member whose precheck failed takes the value `?` in
the combination. If the combination is still decided, the verdict is HOLDS or FAILS as decided,
with its certificates as usual, the failed precheck is shown, and there is no unknown reason; if
it is not, the verdict is UNKNOWN and the reasons include the failed events. On a model with
`invalidInit: true`, the basis of every completed record lists
`invalid-initialisation-convention`.

### Certificate records (`replay`)

`file` (the path of a `.ctc` input, as given on the command line), `sha256` (that input's
digest), `check` (the check id the certificate records), `job`, `outcome`; `file`, `check` and
`job` are non-empty strings. `job` is what the certificate states about its origin; it is given for
information and compared with nothing. The digests of the model and property files that a certificate
records are not repeated here: they are those of `inputs`, because a certificate that records others
is an input error, and the report then has no record. Then:

- `"outcome": "CONFIRMED"`: no further member;
- `"outcome": "REJECTED"`: `reason`, a string;
- `"outcome": "LIMIT"` or `"INTERRUPTED"`: `started` (`true` or `false`) and `limit` (the kind for
  LIMIT, `null` for INTERRUPTED).

When the model is `null`, every record has `started: false`. A started record with the limit
`states` or `memory` was stopped inside its own replay, and the run went on. A started record with
`time` or INTERRUPTED ended the run inside its replay: then `stop` is `null`, and every record
after it has `started: false` and that record's outcome and `limit`. Otherwise the records with
`started: false` were kept from starting by the run's stop: each has the `status` and `limit` of
`stop` as its outcome and `limit`, and every record after the first of them has `started: false`.

## 4. The text form

The text form is a sequence of lines in ASCII, each ending with a line feed. Every value that comes
from the inputs or the run (paths, names, ids, messages, descriptions, the tool version) is written
as a JSON string literal, in the canonical spelling of section 3, so that each line splits into
its fields without ambiguity; a reader accepts the same spellings as for the JSON form. Identifiers, codes, digests, numbers and keywords are written bare.

### Lines, in order

```
CTPHI-REPORT ctphi-report-1 <check|replay>
tool:       ctphi "<version>"
input:      "<path>" <kind> <sha256|none>                 one per input
diagnostic: <error|warning> <code> <location> "<message>"   one per diagnostic
inputs:     <accepted|not accepted>
stop:       <none|LIMIT (<states|memory|time>)|INTERRUPTED>
model:      <model>
<records>
status: interrupted=<yes|no> exit=<code|none>
END ctphi-report-1
```

`<location>` is `-` when the diagnostic names no file, otherwise `"<file>"`, `"<file>":<line>` or
`"<file>":<line>:<column>`.

`<model>` is `none (not built)` for a `null` model; otherwise
`<dtg|rdtg> "<name>", states <n>, edges <m>[, INVALID_INIT]`, and for a network
`network "<name>", components "<a>" "<b>" ..., composed graph: states <n>, edges <m>[, INVALID_INIT], closed: <yes|no>`.

### Check blocks

A completed check:

```
CTPHI-CHECK "<id>" on "<model name>"
  semantics:  <integer | tick (raw clauseS on network) | identity names | raw names>
  property:   "<property>"; reading: system-level Boolean combination
  compiled:   job "<job>" "<description>"                                   one per job
  compiled:   pair "<e>" "<f>", lag bound <digits|infinite>, budget <none | <digits>, budget sufficient: <yes|no>>
  verdict:    <HOLDS|FAILS|UNKNOWN>
  dense:      <HOLDS|FAILS> (<dense basis>)  |  no dense verdict: "<text>"  only when dense time was asked for
  basis:      <none | <identifier>[ (pending)], ...>
  caveats:    none  |  one line per caveat:  caveat:     <identifier>[ "<event>"[ <passed|failed>] ...]: "<description>"
  precheck:   "<job>" "<event>" <passed|failed>                             one per precheck
  unknown-reason: <reason>[; <reason>]                                       only for UNKNOWN
  evidence:   <certified | not certified | not applicable>
  explanation: clause "<job>" <true|false|?>[, decides], <uncertified | certificate "<file>", confirmed by the independent checker, evidence <identifier>[ (pending)], ...>
  stats:      <none | name=value, ...>
```

On the caveat line of `distinct-event-timestamps-required` in a completed block, each event is
followed by the result of its precheck. A `<reason>` is
`budget pairs ("<e>" "<f>") ... clauses "<job>" ...` or
`distinct-event-timestamps-required "<event>" ...`.

A started but incomplete check:

```
CTPHI-CHECK "<id>" on "<model name>"
  semantics:  ...
  status:     <LIMIT (<states|memory|time)>|INTERRUPTED>, started, no verdict
  caveats:    ...   (as above)
  stats:      ...
```

A check that was not evaluated:

```
CTPHI-CHECK "<id>" not evaluated
  status:     <LIMIT (<states|memory|time)>|INTERRUPTED>
```

No operational status is written on a `verdict:` line.

### Replay blocks

```
CTPHI-REPLAY "<file>" <sha256> check "<id>" job "<job>"
  outcome:    CONFIRMED
  outcome:    REJECTED ("<reason>")
  status:     <LIMIT (<kind>)|INTERRUPTED>, <started|not started>
```

with exactly one of the three second lines.

### Correspondence with JSON

| JSON | Text |
|---|---|
| `tool.version` | `tool:` line |
| `inputs` | `input:` lines; `none` for a `null` hash |
| `diagnostics` | `diagnostic:` lines; `null` file, line and column are omitted as above |
| `inputsAccepted` | `inputs:` line |
| `model` | `model:` line; `closed: null` and empty `components` are omitted |
| `semantics` | `semantics:` line: `integer`, `tick (raw clauseS on network)`, `identity names`, `raw names` |
| `compiled` | `compiled:` lines, jobs first |
| `status` of a completed record | `verdict:` line |
| `dense` | `dense:` line; no line for `NOT_REQUESTED` |
| `basis`, `pending` | `basis:` line, `none` for an empty basis; an identifier is marked `(pending)` exactly when it is pending, and `pending` is recomputed from the marks of the `basis:`, `dense:` and `explanation:` lines |
| `caveats` | `caveats:    none` or `caveat:` lines; the description is that of the identifier in section 7 |
| `prechecks` | `precheck:` lines, and the results on the caveat line |
| `unknownReason` | `unknown-reason:` line; `null` when there is none |
| `certified` | `evidence:` line: `true` certified, `false` not certified, `null` not applicable |
| `clauses` | `explanation:` lines; `checker: "CONFIRMED"` is the words "confirmed by the independent checker" |
| `stats` | `stats:` line, in the same order |
| `limit`, `status` of other records | `status:` lines |
| `stop` | `stop:` line; `none` for `null` |
| `interrupted`, `exit`, `end` | `status:` and `END` lines |

## 5. Which records a report lists

For a `check` report:

- `inputsAccepted: false`: no record. This covers an interrupt or limit before the inputs were
  completely read and checked, any rejected input, and a `--check` id that names no check of the
  property file.
- `inputsAccepted: true`: the record ids are exactly the selected checks (all checks of the
  property file, or those named by `--check`), in property-file order, each once:
  - no check selected: no record;
  - a resource limit before the model was built: every check not evaluated, LIMIT with its kind;
  - an interrupt before the model was built: every check not evaluated, INTERRUPTED;
  - an interrupt with a built model: completed checks keep their records, the check in progress is
    started but incomplete, INTERRUPTED, and the rest are not evaluated, INTERRUPTED;
  - a time limit with a built model: the same, with LIMIT (time);
  - a states or memory limit within one check: that check is started but incomplete, LIMIT with
    the kind, and the later checks run;
  - a resource limit of any kind or an interrupt with a built model, between two checks or after
    the last: completed checks keep their records, and the rest are not evaluated, with the
    status of the stop.

`stop` is stated exactly when a resource limit or an interrupt ended the run outside every check:
while the inputs were read or checked, while the model was built, at the start of a check, between
two or after the last. A time limit or an interrupt inside a check is stated by that check's
started record instead, and a states or memory limit within one check or replay ends only that one.

For a `replay` report, once `inputsAccepted` is `true`, the records are the given certificates
whose recorded check is selected, each once, in command-line order: each record names a `.ctc`
input with that input's digest, and a later record names a later input. Several certificates of one
check give several records with that check id. A selected check with no certificate is not
mentioned, and neither is a given certificate whose check is not selected, except among the inputs.
There is at least one record: a run in which no given certificate is for a selected check has an
input error (section 3, Diagnostics).

## 6. Exit codes and status fields

The status fields are written last, from one snapshot of the interrupt flag taken when the report
is committed. If `stop` or a record has the status INTERRUPTED, the flag was set, so `interrupted`
is true. If `interrupted` is true, `exit` is `null` (`none` in text): the process status is then
that of the signal. Otherwise `exit` is the largest applicable code, computed from the report
alone:

| Code | Contributed by |
|---|---|
| 0 | a completed check that holds; a confirmed certificate; a run with nothing else to report |
| 1 | a completed check that fails; a rejected certificate |
| 2 | a completed check that is UNKNOWN, or whose dense line says there is no dense verdict |
| 3 | a record with the status LIMIT; a `stop` with the status LIMIT |
| 4 | an error diagnostic whose code is not `E-FEATURE-UNAVAILABLE`: a rejected input (the report then has `inputsAccepted: false`) |
| 6 | an error diagnostic with the code `E-FEATURE-UNAVAILABLE`: a model kind or feature that this build does not implement (likewise) |

Every cause of exit code 4 is written as an error diagnostic, so that the code follows from the
report. Section 3, Diagnostics, lists the causes, among them a warning under `--warnings-as-errors`
and, for `replay`, a given certificate that is malformed or does not match its inputs. Exit code 5
(usage) and exit code 6 for an internal error or an output failure come with no report.

## 7. Identifiers

Each basis, dense basis, evidence and caveat entry of a report is one of these identifiers. A
pending identifier is printed with the mark `(pending)` in text and listed under `pending` in JSON;
a pending evidence identifier does not make the verdict pending. The places column says where a
report of this version may name the identifier; one with no place is defined for messages and other
outputs only.

| Identifier | Pending | Places | Description |
|---|---|---|---|
| `dtg-input-exact` | no | basis | For the supported checks, a finite discrete timed graph given as input is checked with its own semantics, with events on edges converted to zero-duration steps. |
| `network-model` | no | none | ctphi's networks: diagonal-free timed automata with natural-number constants, resets to 0, upper-bound invariants, one initial location per component, binary handshakes and shared clocks. |
| `network-integer-exact` | no | basis | On a network, integer-time verdicts for event-distance constraints and simple clauses are computed exactly on its discrete timed graph. |
| `network-member-integer-exact` | yes | basis | On a network with a valid initial state, the class members the tool supports are checked exactly on its discrete timed graph; for StrongSync and the zero-jitter members under `reference strict` only, such a member's value is unknown when two distinct occurrences of one of its events can share a timestamp on a divergent run. |
| `network-tick-semantics` | no | basis | A `clauseS` written directly in the property (raw, not generated from a member) on a network is decided in the tick semantics only, not in the integer or event-trace semantics. |
| `composed-graph-no-dense-verdict` | no | none | A graph written by `compose` is checked as a graph, so it gets no dense-time verdict even where its source network would. |
| `invalid-initialisation-convention` | no | basis | When no initial state is valid the model has no run; event-trace properties and simple clauses then hold, by the stated convention. |
| `dense-closed-network-exact` | no | basis, dense basis | On a closed network, the integer verdict of an event-distance constraint, or of a conjunction of them, is also the dense-time verdict. |
| `dense-boolean-combination` | yes | basis, dense basis | On a closed network, a Boolean combination, at system level, of event-distance verdicts has the same verdict in dense time as in integer time. |
| `integer-fails-is-dense-fails` | yes | basis, dense basis | On a network with a valid initial state, if a combination built with only conjunction and disjunction from supported event-trace members and simple clauses (not raw `clauseS` in tick semantics) fails in integer time, it also fails in dense time. |
| `sd-observer-exact` | no | basis | Event-distance constraints are decided exactly by a one-counter observer and weighted grammar queries. |
| `sd-conjunction` | no | basis | A conjunction of event-distance constraints holds exactly when each of them holds. |
| `simple-clause-observer-exact` | no | basis | `clauseI` and `clauseR`, and Boolean combinations of them, are decided exactly by the observer. |
| `one-sided-s-clause-observer-exact` | no | basis | A `clauseS` whose window is one-sided is decided exactly by the observer. |
| `observer-counterexample-certificate` | yes | evidence | For a clause or event-distance constraint found false by the observer, including the exact labelling route, which runs the observer to obtain its evidence, the tool builds a counterexample run in compressed form. |
| `compressed-certificate-checking` | yes | evidence | The independent checker confirms a compressed counterexample run, including its repeated segments, without expanding it. |
| `lag-bounded-labelling-exact` | no | basis | For `clauseI` and `clauseR`, labelling with the exact lag bound of each event pair decides the clause exactly; when no finite bound exists the observer decides it. |
| `budgeted-labelling-three-valued` | yes | basis | For `clauseI` and `clauseR` with a user budget below the exact lag bound, labelling gives true, false or unknown, and unknown is never reported as true or false. |
| `budgeted-labelling-certificate` | yes | evidence | For a clause found false under a user budget, the counterexample is a path of the bounded-lag witness graph, projected to the model, closed by a divergent tail and written in compressed form. |
| `network-certificate-replay` | no | evidence | A counterexample on the composed graph of a network is replayed on the network with exact clock values; checking one iteration of its loop shows that the loop can be repeated forever. |
| `kleene-combination` | no | basis | With `kleene`, or above the limit on unknown clause values, the Boolean combination is evaluated in three-valued logic; it may give unknown where an exhaustive evaluation would decide. |
| `decided-for-all-unknown-values` | no | basis | Some parts of the property have unknown values, and the verdict is the same for every value those parts could take. |
| `all-runs-labelling-probe` | no | none | All-runs labelling that relies on a cited external result; reported as a probe. |
| `rank-obligation-rewriting` | no | basis | Conjunctions of rank obligations within the supported fragment (no three-stream conjuncts) are rewritten into equivalent `clauseI`, `clauseR` and `clauseS` clauses, which are then decided. |
| `order-as-clause` | no | basis | Order(a,b) is checked as an equivalent clause. |
| `strong-sync-as-clause` | no | basis | StrongSync is checked as an equivalent clause; under `reference strict` this needs distinct timestamps for distinct occurrences. |
| `one-sided-obligation-as-clause` | no | basis | A one-sided obligation `oblig(e->f,J)` is checked as an equivalent clause. |
| `reaction-as-clause` | no | basis | Reaction with its index form is checked as one equivalent clause. |
| `cardinality-as-obligation` | no | basis | A cardinality constraint is checked as a one-sided obligation over all times. |
| `insync-index-cardinalities` | no | basis | InSync with unbounded tolerance or one stream reduces to cardinality constraints. |
| `distinct-event-timestamps-required` | no | caveat | For StrongSync and the zero-jitter members under `reference strict`, distinct occurrences of each of their events must have distinct timestamps; the tool checks this first, once per event; where the check fails, each member that needs it has an unknown value, and the property is unknown unless the rest of it decides the answer. No other check has this condition. Parameter: the event. |
| `fixed-span-repeated-squaring` | no | basis | Repeat, Arbitrary and Burst are decided exactly by repeated squaring over min-plus and max-plus matrices. |
| `fixed-span-certificate` | yes | evidence | For a fixed-span constraint found false, the counterexample run is given in compressed form, for the independent checker to confirm. |
| `zero-jitter-members` | no | basis | Zero-jitter Repetition, Sporadic and Periodic are checked as equivalent fixed-span constraints; under `reference strict` this needs distinct timestamps for distinct occurrences. |
| `pattern-formal-reading` | no | basis, caveat | Pattern is decided in its formal reading as a repetition, which is vacuous in the reference; the intended reading is open. |
| `causal-fixed-k` | no | basis | On register graphs in the global mode, with a fixed number of registers, the supported causal checks (EC alone or with Reaction, Age, OutSync or InSync) are decided exactly in identity semantics. |
| `causal-certificate` | yes | evidence | For a causal clause found false, the counterexample is an abstract run with a recipe for concrete register values, which the independent checker realises and confirms. |
| `causal-identity-via-global` | no | basis | In pool mode with at least 2k values, and in local mode, causal checks in identity semantics are decided through the global mode (k registers). |
| `raw-name-reaction` | no | basis | Name-local Reaction on raw register names is decided in local mode, or in pool mode with at least 2k+1 values (k registers). |
| `incarnation-reaction-probe` | no | none | Incarnation-aware Reaction, decided by a pseudo-polynomial procedure; reported as a probe. |
| `rd-logic-probe` | no | none | The general logic on register graphs, decided by a pseudo-polynomial procedure; reported as a probe. |
| `tg-not-kronos-product` | no | caveat | A `.tg` input is read as a network of the network model, not as Kronos's product composition. |

## 8. Vocabulary

| Name | Meaning |
|---|---|
| the independent checker | the separate component that confirms a certificate without trusting the code that produced it; JSON member `checker` |
| composed graph | the discrete timed graph of a network, whose states and edges the `model:` line reports |
| lag bound | the bound on the lag between the occurrences of an event pair, `lagBound` |
| budget | the input keyword `budget`: the bound on lags that budgeted labelling uses |
| budget sufficient | whether the budget is at least the lag bound of the pair, `budgetSufficient` |
| distinct-timestamp precheck | the check behind `distinct-event-timestamps-required` |
| bounded-lag graph, bounded-lag witness graph | the graphs that budgeted labelling builds |
| divergent states | the states from which time can grow without bound |
| `clauseI`, `clauseR`, `clauseS` | the clause kinds of the property language |

## 9. Principles, checker rules and fixtures

The checker is `oracles/schema/report_schema.py`; its tests are
`oracles/tests/test_report_schema.py`. Each fixture is a pair `fixtures/reports/<name>.json` and
`<name>.txt`, listed with its selection in `fixtures/reports/manifest.json`. The tests also derive
rejected variants from the fixtures, named below by what they change, and check both forms of
reports that the Java writers produce from randomly generated valid report models.

| Principle | Checker rules | Fixtures (accepted) | Rejected variants |
|---|---|---|---|
| P1 | started and not-evaluated records have exactly their members, with status LIMIT or INTERRUPTED; no `verdict:` line outside a completed block; operational certificate records have no reason; a started record with `time` or INTERRUPTED comes with no `stop`, and the records after it did not start and have its status and limit; otherwise records that did not start have the status and limit of `stop`; only records that did not start follow either ending; a started record lists no prechecks | `check-time-limit-in-second-check`, `check-interrupted-in-second-check`, `check-record-variants`, `check-limit-*-in-model`, `check-states-limit-between-checks`, `check-time-limit-between-checks`, `check-time-limit-after-last-check`, `check-interrupted-after-last-check`, `replay-states-limit-between-replays`, `replay-limit-in-model` | a verdict, clause or certificate added to a not-evaluated or started record; an operational status written as a verdict; a completed record after a stopped one; a started record after a not-evaluated one; a record that did not start whose status differs from the ending; a missing `stop`; a `stop` added to a run that ended inside a check; prechecks on a started record |
| P2 | JSON parses as a whole and ends with `end` and the closing brace; text ends with the `status:` and `END` lines; `exit` is `null` exactly when `interrupted` is true; every line of the text form is read to its end | every fixture | the document cut one byte before the marker; the JSON cut after the marker's value; text after `caveats:    none` |
| P3 | the inputs are those of the command, in order, and each path is not empty; the paths of all inputs are distinct; `sha256` is 64 lower-case hex digits or `null`; accepted inputs have every `sha256` and no error diagnostic; inputs that are not accepted have an error diagnostic or a `stop`; the model object has every member; a `null` model has only not-evaluated records or unstarted certificates, and with accepted inputs a `stop`; no model and no record while `inputsAccepted` is false | `check-interrupted-at-entry`, `check-unreadable-model`, `check-interrupted-while-reading`, `check-time-limit-while-reading`, `check-escaped-text` | the string `"null"` for a hash or model; a fabricated model object added to a report whose inputs were not accepted; a model while `inputsAccepted` is false; an error diagnostic or a `null` hash with accepted inputs; no input, or an empty path; inputs of the wrong kinds or order for the command, including a `check` header changed to `replay`; two certificate inputs with one path; two model inputs with one path |
| P4 | `check` record ids equal the selection when `inputsAccepted` is true, and there are no records otherwise | `check-unknown-check-id`, `check-no-checks-selected`, every `check` fixture | a record dropped, repeated or reordered; records although `inputsAccepted` is false |
| P5 | both forms are read into one canonical content and compared | every fixture pair; the generated reports | a text whose content differs from its JSON |
| P6 | a `replay` report has `certificates` and no `checks`; outcomes are CONFIRMED, REJECTED with a reason, or operational; no HOLDS, FAILS or UNKNOWN as a status, outcome or verdict line (file names and other strings may contain these words); coverage is the given certificate list; accepted inputs have at least one record; each record names a later `.ctc` input than the record before it, with its digest, and a non-empty file, check and job | `replay-all-confirmed`, `replay-one-rejected`, `replay-unselected-check-not-mentioned`, `replay-interrupted-before-acceptance`, `replay-states-limit-between-replays`, `replay-limit-in-model` | a `checks` member; a HOLDS or FAILS outcome or verdict line; a replay that starts after a stopped one; accepted inputs without a record; a record naming no input, or with another digest; two records with one file name exchanged; an empty file, check or job |
| P7 | completed records state semantics, a basis of basis identifiers, empty only for an UNKNOWN without clauses, `decided-for-all-unknown-values` exactly on a decided record with a clause of value ? or a failed precheck, `pending` as defined, caveats of caveat identifiers, `certified` as defined, `checker` with each certificate; the mandatory caveats and the basis on an invalid initial state; identifiers are allowed in their place; the basis, the dense basis, each clause's evidence and the caveat identifiers have no repeats; compiled jobs, the jobs of clauses and prechecks, and the events of a caveat have no repeats; the caveat `distinct-event-timestamps-required` exactly with prechecks, listing their events; no dense HOLDS and no `dense-closed-network-exact` with prechecks; the reasons of an UNKNOWN are every contributing reason, budget first, each with exactly its clauses, pairs or failed events | `check-record-variants`, `check-fails-only`, `check-fails-and-unknown`, `check-network-invalid-init`, `check-pattern-caveat`, `check-distinct-timestamps-unknown`, `check-failed-precheck-decided`, `check-decided-with-no-obtained-value`, `check-unknown-for-two-reasons` | an unknown or misplaced identifier; a missing pending mark; a FAILS whose `certified` disagrees with its clauses; a missing mandatory caveat; a precheck caveat without prechecks, or prechecks without it, or with other or reordered events; a precheck on a clause's job or on no compiled job, or with a third value; a reason dropped, reordered or naming other clauses, pairs or events; a reason on a decided verdict; a decided record made UNKNOWN without reasons; a repeated identifier, caveat, caveat event or job; a dense HOLDS or `dense-closed-network-exact` on a check with prechecks; an empty basis on a decided record; `decided-for-all-unknown-values` missing from a decided record with a clause of value ? or a failed precheck, or listed on any other record |
| Exit codes | `exit` is the largest applicable code of section 6, computed from the report | every fixture | a changed exit code; 6 for a rejected input without `E-FEATURE-UNAVAILABLE`, 4 for one with it; 3 with neither a LIMIT record nor a LIMIT `stop` |
| Encoding | printable ASCII only; every string literal valid with the escapes of section 3, read in every spelling RFC 8259 allows | `check-escaped-text` | a raw non-ASCII byte or control character |
| Numbers | counts in the ranges of section 3, in both forms; a measurement name read whole, also when it begins with `none` | `check-holds-only`, `check-feature-refused` | a model size or measurement of 2^63, a diagnostic line or column of 2^31 |

## 10. Versioning

The schema id names this document and its checker. From the first release of ctphi on, any change
to the rules or to the identifiers of section 7 that this version's checker would reject gets a new
id, `ctphi-report-2`, with its own document and checker.

Before the first release, version 1 may be restricted without a new id, since no released producer
can have written a report that a restriction refuses. The restrictions made so far:

- The paths of all inputs of a report are pairwise distinct (section 3, `inputs`); earlier drafts
  required this of the certificates only.
- A name taken from an input and quoted in a diagnostic's message (a model, component, declaration,
  automaton, check, clock, channel, event, label, proposition, location, state or label element, or a
  `--check` id) has at most 32 code points; a longer name is written as its first 32 code points
  followed by `...` (section 3, Diagnostics). Earlier drafts quoted names whole.
- A `replay` report with accepted inputs has at least one record (section 5). Earlier drafts allowed
  none.
