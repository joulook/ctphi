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
