# Reference oracles

This directory holds independent reference implementations, written in Python 3.13 with the
standard library only, that cross-check ctphi. They share no code with the Java implementation: they
are written from the definitions, favour plainness over speed, and are run on small inputs generated
from fixed seeds.

Run the tests from the repository root with

```
./gradlew diffTest                                  # uses python3 from PATH
./gradlew diffTest -Pctphi.python=/path/to/python3  # uses the given interpreter
```

or directly, from this directory:

```
python3 -I -B -m unittest discover --start-directory tests --top-level-directory .
```

Run directly, the differential tests are skipped: they need the test-only Java adapter, whose `java`
command and class path `diffTest` passes in the variables `CTPHI_TESTKIT_JAVA` and
`CTPHI_TESTKIT_CLASSPATH`.

A relative `-Pctphi.python` path is resolved against the repository root. `diffTest` stops with an
error message if the interpreter cannot be found, is not Python 3.13 or later, runs no test (none
found, or all skipped), or exceeds the time limit (`-Pctphi.pythonTimeout=<seconds>`, default 600);
see [docs/BUILDING.md](../docs/BUILDING.md). The Java tests (`./gradlew test`) do not need Python.

Layout:

- `diff/`: the reference implementations, the random inputs and the driver of the adapter.
  `divergence.py` computes reachability, strongly connected components and divergent states from
  their definitions; `random_graphs.py` draws discrete timed graphs from fixed seeds;
  `testkit.py` runs the adapter. `input_reader.py` reads `.ctm` and `.ctp` files from the grammar and
  the lexical rules into the canonical dump that the adapter's `readers` command also writes;
  `random_inputs.py` draws such files, with graphs and networks, from fixed seeds. `tg_reader.py`
  reads Kronos component files (`.tg`) from the rules of the supported subset and joins them into a
  network, into the dumps that the adapter's `components` and `networks` commands also write; it
  shares no code with `input_reader.py`. It is a second reading of the same rules, not a check of how
  Kronos itself reads
  such files. Both readers are also compared on the models in `fixtures/kronos`. `random_tg.py` draws
  component files, and groups of them, from fixed seeds. `composed.py` builds the composed graph of a
  network that one of these readers has read, into the dump of the adapter's `composed` command, with
  other algorithms than ctphi: it searches depth-first over tuples of names, tries every pair of edges
  and numbers the finished graph afterwards. `tick_simulator.py` checks the largest clock values of such
  a graph by a search in which the clocks count without end. `random_networks.py` draws small networks,
  as model files and as groups of component files, from fixed seeds. `composed_text.py` writes the model
  file of a composed graph, as `ctphi compose` does, and compares such a file with its graph through
  `input_reader.py`; the adapter's `compose` command runs `ctphi compose`.
  `certificate.py` reads and replays certificate files, written from
  [docs/schema/ctphi-certificate-1.md](../docs/schema/ctphi-certificate-1.md). It writes the path of a
  certificate out as a list of positions, which ctphi never does, and takes at most 10,000 steps. It also
  decides from the definition of a constraint alone whether a run violates it at a position.
  `random_certificates.py` draws graphs, constraints and certificates from fixed seeds; the adapter's
  `certificates` command replays them.
- `distance/`: a reference for `sd`, the distance between the i-th occurrences of two events, on a
  graph (`dtg`), with finite and infinite bounds. `product.py` follows the runs of the graph with a
  pushdown system whose stack counts how far one event leads; `saturation.py` decides what this system
  can reach; `bounded.py` holds the plain searches that both are checked with. The reference uses
  `input_reader.py` and `divergence.py` of `diff/`. `run.py` is its command, see below.
- `schema/`: the checker of the report schema, written from
  [docs/schema/ctphi-report-1.md](../docs/schema/ctphi-report-1.md), whose identifier table it
  reads. It checks both forms of a report and that they carry the same content.
- `tests/`: the `unittest` test modules. `test_environment.py` checks that the interpreter is recent
  enough and that its `json` module reads large integers exactly. `test_divergence_differential.py`
  checks the reference on graphs worked out by hand, then compares it with the adapter's canonical
  JSON on 1000 random graphs. `test_report_schema.py` checks the golden reports in
  `fixtures/reports/` with the schema checker, checks that changed copies of them are rejected, and
  checks 1000 reports that the adapter builds from random valid report models and writes in both
  forms. `test_input_reader_differential.py` and `test_tg_reader_differential.py` check the two readers
  on inputs whose results were worked out by hand, check that the random inputs reach every
  diagnostic code and, for networks in model files, every use of a reserved word and every
  comparison of a guard, and compare the dumps with those of the Java readers. For component files that is
  600 random files, 300 random groups of one to four files, and the inputs worked out by hand; not
  compared are the messages, the order in which diagnostics are found, and the use of memory.
  `test_composed_differential.py` checks the reference of composed graphs on graphs worked out by hand
  and with the search without largest clock values, up to a distance from the start; checks that the
  random networks show every situation of a list; and compares the graphs of ctphi with those of the
  reference, state by state and edge by edge, on the same graphs, the models in `fixtures/kronos`,
  600 random model files and 200 random groups of component files. The reference and ctphi
  follow the same text of the rules, so this does not detect a rule that was misread for both.
  `test_composed_text.py` checks the writer of the reference on the files in `fixtures/composed`, which
  are written by hand; then it runs `ctphi compose` on the same networks as above and compares the bytes of
  the files, the exit codes and the summaries, and what the independent reader reads. Not compared are
  other messages and the use of memory.
  `test_certificate_differential.py` checks the certificate reference on the files in
  `fixtures/certificates`, whose outcomes were worked out by hand; checks on random runs, for every kind of
  witness and all positions, that what it confirms is a violation by the definition, and that every
  violation can be confirmed; and compares the outcomes and messages of ctphi with it on these files, on
  2,000 random certificates, of which every second was changed in one place, and on malformed files. One file
  of `fixtures/certificates` has too many steps for the reference. For a rejected certificate, a condition
  misread for both would be found only by the outcomes worked out by hand.
  `test_replay_command.py` runs `ctphi replay` through the adapter's `replay` command on the runs listed in
  `fixtures/replay/runs.txt`, in both report formats, reads each report with the schema checker, and compares
  exit codes, diagnostics and outcomes with the list, which was worked out by hand.
  The four modules `test_distance_*.py` check the reference for distances alone; it is not compared
  with ctphi yet, so they do not need the adapter. `test_distance_solver.py` compares the solver with a
  search over all configurations up to a sufficient height, on 500 random systems.
  `test_distance_verdict.py` holds verdicts worked out by hand. `test_distance_search.py` compares the
  verdicts on 500 random graphs, and the kinds of violation, with a search for runs that violate the
  definition; a run that is found proves a violation, while finding none proves nothing.
  `test_distance_command.py` runs the command.

## Deciding distances

From this directory,

```
python3 -I -B distance/run.py [--check ID]... MODEL.ctm... PROPERTY.ctp
```

decides the checks of a property file, or those named by `--check`, and writes one line of JSON, for
example

```
{"checks":[{"acceptances":["target-too-late"],"id":"c1","register":"9","verdict":"FAILS"}]}
```

`acceptances` lists every kind of violation that some run shows. If the partner of an event never
comes, the kind is `target-missing` or `source-missing` only if the bound on its side is infinite (the
upper bound for a missing target, the lower bound for a missing source); with a finite bound it is
`target-too-late` or `source-too-late`, or, if the bounds do not allow the event to come first at all,
`source-before-target` or `target-before-source`. `register` is one more than the longest time that
a run is compared with, and longer times are not told apart. That time is the size of a finite bound,
without its sign, or 0: `sd(a, b, -8, -4)` gives 9. A check that is not exactly one `sd` on a `dtg`
has the verdict `UNSUPPORTED` and no other fields.

| Exit code | Meaning |
|---|---|
| 0 | the result was written |
| 2 | wrong arguments, a file that cannot be read, or a faulty input |
| 3 | the memory ran out |
| 4 | the result could not be written |

With 2, 3 and 4 there is one line on standard error, if it can be written, and never a message on
standard output. After any other end, for example when the system stops the process because memory is
short, there is no answer either.

The command is for small graphs and small bounds; it has no limit of its own. If the bounds double, the
memory can grow about fourfold and the time eightfold or a little more; if the number of states doubles
and each keeps its two edges, the time grows about as much. The times and the peak memory below are for
`sd(a, b, 0, N)`, measured with

```
/usr/bin/time -f '%e s, %M KiB' python3 -I -B distance/run.py MODEL.ctm PROPERTY.ctp
```

with Python 3.13.5 on an AMD EPYC 7702, each run alone on one core.

| Graph | N = 100 | N = 200 | N = 400 | N = 1000 |
|---|---|---|---|---|
| 4 states in a ring, `a` in the first and `b` in the third, all edges `[0,inf)` | 0.9 s, 30 MiB | 5.8 s, 83 MiB | 55 s, 308 MiB | |
| 8 states in a ring, `a` and `b` in turn, all edges `[0,inf)` | 1.3 s, 52 MiB | 8.4 s, 162 MiB | 61 s, 618 MiB | stopped after 600 s, with 3.5 GiB |

Edges without an upper bound cost most. With one such edge among four, `q0 -> q1 [4,4]`,
`q1 -> q2 [3,3]`, `q2 -> q3 [0,inf)` and `q3 -> q2 [2,2]`, with `a` in `q1` and `q2` and `b` in `q3`,
N = 1000 took 8.9 s and 577 MiB. On the same graph, N = 10000 reached an address space limit of 8 GiB
(`ulimit -v 8388608`) after 178 s and ended with exit code 3.

For N = 5 on larger graphs, in which of every four states the first has `a` and the second `b`:

| Graph | | | |
|---|---|---|---|
| edges `i -> i+1 [1,1]` and `i -> 7i+3 [0,2]`, modulo the number of states | 100 states: 0.9 s, 30 MiB | 200 states: 5.7 s, 89 MiB | 400 states: 43 s, 429 MiB |
| an edge `[0,2]` from every state to every state | 20 states: 0.4 s, 20 MiB | 40 states: 5.3 s, 38 MiB | 80 states: 119 s, 125 MiB |

On the same machine,

```
python3 -I -B -m unittest discover --start-directory tests --top-level-directory . --pattern 'test_distance_*.py'
```

took 18 s, most of it for the searches, and 240 MiB; the most memory is used by the test that
lets the memory run out at a limit of 256 MiB.
