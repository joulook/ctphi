# Replaying certificates: `ctphi replay`

A certificate is a file that shows how a model violates one check. `ctphi replay` reads the model, the
property file and the certificates, follows each certificate step by step, and says whether it shows a
violation.

```
ctphi replay [options] <model-file>... <property-file.ctp> <certificate.ctc>...
```

This build has no command that writes certificates. They can be written by hand or by another program; the page
[The certificate file](schema/ctphi-certificate-1.md) defines the format and everything that is checked.

## Example

The files are in `fixtures/replay/server/`. The file `server.ctm`:

```
// A server that answers each request after 3 to 8 time units.
dtg Server {
  events request, answer;
  state idle;
  state busy {request};
  state done {answer};
  edge idle -> busy [1, inf);
  edge busy -> done [3, 8];
  edge done -> busy [1, inf);
  init idle;
}
```

The file `server.ctp`:

```
check fast { sd(request, answer, 0, 5); }
check slow { sd(request, answer, 0, 10); }
```

The certificate `fast.ctc` is for the check `fast`. After its header it describes a run in which an answer takes
8 time units:

```
start idle
node 1 step idle 1 1
node 2 step busy 1 8
node 3 step done 1 1
node 4 cat 3 2
part 1
part 2
part 4
trigger 1
decided 2
loop 2
end
```

In the certificate `in-time.ctc`, the only difference is that the answer takes 5 time units (`step busy 1 5`), which the
check allows:

```
$ ctphi replay server.ctm server.ctp fast.ctc in-time.ctc
CTPHI-REPORT ctphi-report-1 replay
tool:       ctphi "0.1.0-SNAPSHOT"
input:      "server.ctm" ctm ec7c867f5e1ba2befaf63b5925c54e95f9afa50e2e485a3d42651eedbe8925ec
input:      "server.ctp" ctp 56570a061fc7e4c9ab08bd9f056e3b57e67ea11a71592d3c06f630fd42ff998f
input:      "fast.ctc" ctc 52a2bafc3e1948c3e8dfb7d9b161d395d1e6b355412905ba9e6d2b6dd2564b51
input:      "in-time.ctc" ctc a3eac281ae3c110111d66f7b816cfc7e4b66989fab31756f0301744a7b976bba
inputs:     accepted
stop:       none
model:      dtg "Server", states 3, edges 3
CTPHI-REPLAY "fast.ctc" 52a2bafc3e1948c3e8dfb7d9b161d395d1e6b355412905ba9e6d2b6dd2564b51 check "fast" job "fast.1"
  outcome:    CONFIRMED
CTPHI-REPLAY "in-time.ctc" a3eac281ae3c110111d66f7b816cfc7e4b66989fab31756f0301744a7b976bba check "fast" job "fast.1"
  outcome:    REJECTED ("the time from the trigger position to the decided position does not violate the bounds")
status: interrupted=no exit=1
END ctphi-report-1
```

The run ends with exit code 1, since one certificate is rejected. The [report](schema/ctphi-report-1.md) lists all
input files with their digests, then one record for each certificate that was replayed. With `--format json` it is a
JSON document with the same content.

## What the outcomes mean

- **CONFIRMED**: the certificate describes a run of this model that violates this check. So the check does not
  hold on the model. This does not depend on the program that wrote the certificate.
- **REJECTED**, with a reason: this file does not show a violation. It does *not* mean that the check holds.
- **LIMIT**: the replay reached a limit, so there is no outcome.

A report says nothing about checks for which no certificate was replayed. In the example, nothing is known about
the check `slow`, and exit code 0 would not mean that it holds.

## Which files belong together

A certificate records the digests of the model files and of the property file for which it was made. Give exactly
these files, the same byte for byte, and the model files in the same order; their names may differ. A changed
comment is a change. With other files the certificate gives the error `E-CTC-INPUTS`, and nothing is replayed.

Certificates can be replayed for checks on graphs (`dtg` declarations) whose formula is one event distance `sd` or
one raw clause. A certificate for another kind of check, or for one with an option that this build does not implement,
such as `backend lbl`, gives `E-FEATURE-UNAVAILABLE`.

The certificates that are replayed in one run must be for checks on the same graph. For several graphs, start one
run for each and choose the checks with `--check`; otherwise the error is `E-CTC-MODELS`.

## Choosing checks

`--check ID` replays only the certificates for this check; it can be given several times. The other certificates
are still read and compared with the model and property files, so an error in one of them rejects the inputs. If they
have no error, they are among the input files of the report, but they get no record and no message.

If no given certificate is for a selected check, the error is `E-CTC-NONE`: a run that replays nothing never ends
with exit code 0.

## Certificates of others: give a memory limit

A small certificate can ask for a lot of memory, see
[Certificates with nested repetitions](LIMITS.md#certificates-with-nested-repetitions). For certificates that you did
not make yourself, give `--max-memory` with a value well below the size of the Java heap:

```
JAVA_OPTS=-Xmx4g ctphi replay model.ctm property.ctp *.ctc --max-memory 2G
```

A replay that reaches this limit gets a record with LIMIT, and the certificates after it are still replayed.
Without the option the Java heap can run out. Then the whole run ends with an internal error (exit code 6), and
there is **no report, not even for the other certificates**.

The heap must be larger than the limit, since the limit covers only the memory that ctphi accounts for, see
[Limits of a run](LIMITS.md#memory-leave-room-between---max-memory-and-the-java-heap). With very many files, part of
what the heap needs is not accounted for at all.

An example, with this model and this check:

```
dtg model { events a, b; state q0 {a}; state q1 {a, b}; edge q0 -> q1 [1,1]; edge q1 -> q1 [1,1]; init q0; }
```

```
check c1 { clauseI(a, b; #a <= #b); }
```

Both events of the check occur in the repeated state `q1`, so that the checker needs three long numbers for each
node: a duration and two counts. A large certificate for this check, of the kind `condition-violated`, has these lines
after `start q0`. Each `9...9` is a number of 1001 digits, and the nodes 253 to 9252 are all alike:

```
node 1 step q0 1 1
node 2 step q1 1 1
node 3 pow 2 9...9
node 4 pow 3 9...9
  (and so on, each node the repetition of the one before)
node 252 pow 251 9...9
node 253 cat 252 2
  (and so on)
node 9252 cat 252 2
part 1
part 252
part 2
trigger 0
decided 0
loop 2
end
```

The file has 434 KB. It was given between two small certificates, in single runs with a heap of 1 GiB (`-Xmx1g`) and
the default collector. Without a memory limit the heap ran out, with exit code 6 and no report. With
`--max-memory 512M` the large certificate got LIMIT, the two others were confirmed, and the exit code was 3.

If the limit is reached while the files are read, the run ends, and the report has no records. `--timeout` always
ends the whole run: of the certificates, one may be listed as started, and those after it as not started.

## Options

| Option | Meaning |
|---|---|
| `--check ID` | replay only the certificates for this check; repeatable |
| `--format text\|json` | the form of the report; `text` is the default |
| `--output FILE` | write the report to this file instead of standard output |
| `--model-name ID` | the name of the network that component files (`.tg`) form; for other models it has no effect |
| `--max-states N`, `--max-memory SIZE`, `--timeout DURATION` | limits of the run, see [LIMITS.md](LIMITS.md); every state of the graphs in the model files counts as a state |
| `--warnings-as-errors` | a warning rejects the inputs |

**An earlier file at `--output` is removed at the start of the run**, as for every command that writes a file. A run
without a report then leaves no file there. After a usage error, or if the run cannot begin to write its output, the
earlier file stays.

**Ctrl-C** ends the process at once, without a report. With `--output`, the earlier file is then usually gone, and a
temporary file `.<name>.ctphi-<pid>-<random>.tmp` may stay in the directory; delete it.

## Exit codes

| Exit code | Meaning | Report |
|---|---|---|
| 0 | every certificate that was replayed is confirmed | yes |
| 1 | some certificate is rejected, and no limit was reached | yes |
| 3 | a limit was reached | yes |
| 4 | an input was rejected: unreadable, with an error, or not made for the other files; or no certificate is for a selected check; or `--check` names a check that the property file does not have; or the checks are on different graphs | yes, without records |
| 5 | usage error | no |
| 6 | the inputs contain something that this build does not implement | yes, without records |
| 6 | internal error, or the report could not be written | no complete report |

If a limit is reached after an error was found in an input, the code is that of the error.
