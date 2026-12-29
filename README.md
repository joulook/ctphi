# ctphi

ctphi is a model checker for colored timed properties of discrete timed graphs and of networks of
timed automata. It is written in Java 17 and has no runtime dependencies.

> **Status: early development.** `ctphi compose` works: it writes the composed graph of a network
> of timed automata as a model file, see [docs/COMPOSING.md](docs/COMPOSING.md). `ctphi replay` works
> for graphs: it says of a certificate whether it shows that a check is violated, see
> [docs/REPLAYING.md](docs/REPLAYING.md). The command `check`, which will decide checks and write
> certificates, is recognised but not implemented yet; it exits with code 6 and the message "not
> implemented in this build".

A network is given as a model file (`.ctm`, see [docs/MODEL-FILES.md](docs/MODEL-FILES.md)) or as
component files (`.tg`, see [docs/KRONOS-INPUT.md](docs/KRONOS-INPUT.md)).

## Example

```
$ ./gradlew installDist
$ build/install/ctphi/bin/ctphi compose fixtures/networks/cycle.ctm --output cycle-graph.ctm
ctphi: wrote 'cycle-graph.ctm': network 'Cycle' composed, 14 states, 14 edges, constraints closed
$ build/install/ctphi/bin/ctphi --help
```

## Building and running

You need a JDK 17. Python 3.13 or later is needed only for the Python tests.

```
./gradlew check        # compile and run all checks
./gradlew installDist  # install the command to build/install/ctphi/bin/ctphi
```

See [docs/BUILDING.md](docs/BUILDING.md) for the other tasks, the checks, building without network
access, and the layout of the modules, and [docs/LIMITS.md](docs/LIMITS.md) for the limits on
memory, states, time and inputs.

## Exit codes

| Code | Meaning |
|---|---|
| 0 | every selected check holds, the model was composed, or every certificate was confirmed |
| 1 | some check fails, or some certificate is rejected |
| 2 | some check has no verdict in the requested semantics |
| 3 | a resource limit (states, memory or time) ended a check or the run |
| 4 | an input was rejected: unreadable, ill-formed, or not supported |
| 5 | usage error in the command line |
| 6 | internal error, output failure, or a request this build does not implement |

When several codes apply, ctphi exits with the largest. These are the codes of a run that
completes. If the JVM cannot start, is stopped by a signal, or fails while exiting (for example when
it runs out of memory for class metadata), the status is chosen by the JVM and may be 1 even
without a report; the verdict is the one in the report.

## License

ctphi is licensed under the [Apache License, Version 2.0](LICENSE).
