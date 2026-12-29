# Limits of a run

ctphi bounds the resources of a run and the inputs it reads. This page lists the limits that a
user should know about, with what happens when one is reached. They concern every command that reads
model files. In this build these are `compose` and `replay`; `check` is not implemented yet (see the
status in the [README](../README.md)). A limit on states, memory or time applies only if it is given:
there is no default.

## Memory: leave room between `--max-memory` and the Java heap

`--max-memory SIZE` bounds the memory that ctphi accounts for: the structures it builds from its
inputs and for its checks. It does not bound what the Java virtual machine needs besides, in
particular the work space of the garbage collector. The Java heap must therefore be larger than
the limit, with room to spare. Set the heap through `JAVA_OPTS`, for example:

```
JAVA_OPTS=-Xmx4g ctphi compose network.ctm --max-memory 3G --output graph.ctm
```

When the limit is reached, the run ends with exit code 3, or with the code of an error found in an
input before, and, for `check` and `replay`, a report; `compose` then writes no model file. There is one
exception: if a single certificate reaches the memory limit while it is replayed, only its replay ends, and
`replay` goes on with the next one, see
[Certificates with nested repetitions](#certificates-with-nested-repetitions); the exit code is still 3. With a
limit close to the heap size, this is not guaranteed under every garbage collector: the heap may
run out first; the run then ends abnormally, usually with an internal error (exit code 6), and no report is
guaranteed. No fixed margin is promised: more room between the limit and the heap size reduces
this risk but does not exclude it.

Very large arrays need more room under G1, usually the default collector of the JVM. G1 stores
such an array in heap regions of its own and rounds its size up to whole regions; ctphi accounts
only for the array itself. An input that makes very large arrays, for example a component with
more than a hundred thousand edges, can therefore keep noticeably more heap than ctphi accounts:
about 1.8 times as much in the worst case measured, where the heap ran out well before the limit
was reached, and about 2 times on heaps too large for compressed references. For such inputs, give
the heap about twice the memory limit, and clearly more than twice on heaps too large for compressed
references, or choose another collector, for example with
`JAVA_OPTS="-XX:+UseParallelGC -Xmx4g"`; under the parallel collector the measured runs of that
case ended at the limit. As above, no margin is guaranteed.

With very many input files, part of what the heap needs is not accounted for: before ctphi reads anything, it
compares the input files with each other to find one that is given twice, and this needs memory for each file.
Neither the memory limit nor the time limit applies to this step, so no limit helps if the heap is too small for it.
In single runs, `replay` was given 100,000 small certificates. With a heap of 64 MiB the heap ran out, with exit code 6
and no report, for `--max-memory 32M`, `16M` and even `1K`. With 128 MiB and `--max-memory 64M`, and with 256 MiB and
`128M`, the run ended at the limit, with exit code 3 and a report without records. The three
collectors tried (the default one, the serial and the parallel) gave the same results. With 4 GiB and no limit all
certificates were confirmed. That the comparison of the input files is what fails with 64 MiB was read from the code
and from the error messages of these runs; the content of the heap was not examined.

When ctphi composes the graph of a network, the memory limit applies to the largest amount accounted
for at any moment of the composition, not to the size of the finished graph. This peak includes the
tables that ctphi makes of the network itself. The result of a composition is the finished graph with the
tables that say where its states and edges come from. On graphs much larger than their network, the peak
was up to about 2.6 times the accounted size of the result in the cases measured. If the network is large
and its graph small, it can be any multiple of that size.

The advice above holds for compositions too: for a network whose graph has more than about 30,000
edges, or fewer if its states have long labels, give the heap about twice the memory limit, and clearly
more than twice on heaps too large for compressed references, or choose another collector. The arrays
that collect the edges double their length whenever they are full. With heap regions of 1 MiB, the
smallest that G1 uses, they are very large from the 32,769th edge on. While they grow, the old and the
new arrays exist together, and when the graph is finished, its own arrays usually exist beside them.

The heap that a composition needs at its peak was not measured. What was measured is the heap that the
result keeps after a garbage collection: under G1 about 1.6 times its accounted size in the worst case,
and about 1.9 times for the graph without the other tables; under the parallel collector never noticeably
more than the accounted size. Do not take these numbers as the factor for the heap of a composition; the
advice above asks for more on purpose.

## Reading a composed graph back

A file that `ctphi compose` wrote under a memory limit may need a limit several times as large to be read. In
the cases measured, the peak of the accounted memory while reading was up to about 6 times the accounted
size of the result of the composition for large graphs; small files can need a little more. For a graph with a
million states and as many edges, the peak was 235 MB for reading and 74 MB for composing and writing. For ten
million states and edges it was 2.6 GB and 0.92 GB, and the file has 696 MB.

## Size of the written file

The memory limit does not bound the size of the file that `ctphi compose` writes, since the names of locations and
clocks are written again for every state. In one case measured, with names of 1,000 characters and a clock compared
with 100,000, the accounted size of the result was 4.4 MB and the file had 206 MB.

## States of a composed graph

The limit `--max-states` is for all graphs of a run together: the graphs in the model files, all of them, and
the graph that `compose` builds. Two model files with 2 states each need a limit of 4.

Every state of a composed graph counts towards `--max-states` as soon as it is found, so the limit also
ends the composition of a graph that would be far larger. A small network can have such a graph: the
states combine the locations of all automata with the values of all clocks, and each clock counts up to
one more than the largest constant compared with it. One clock compared with 10,000,000 already gives
more than ten million states.

## Time of a composition

The time of a composition does not depend on the size of the graph alone. The work can grow with the
product of the number of steps offered and the size of the guards, even if the graph has only one or two
states. In the slowest case measured, one automaton has N edges that send on a channel, and another
automaton has one edge that receives on it, with a guard of N comparisons. The graph has two states. On
the machine used for the measurement, its composition took 42 seconds for N = 40,000, and 168 seconds for
N = 80,000, a model file of 2.2 MB.

A time limit (`--timeout`) stops such a composition. `--max-states` does not, since there are hardly any
states to count.

On very large graphs, a time limit can take effect a few seconds late: ctphi does not check for it while it
enlarges a very large array or while the garbage collector halts the program. The longest time between two
checks was about 1 second for a graph with 33 million edges, and 2.2 seconds for one with 96 million.

## Certificates with nested repetitions

This section is about the memory and the time that [`ctphi replay`](REPLAYING.md) needs. The
[format](schema/ctphi-certificate-1.md) of certificates is described on its own page.

The checker never writes the path of a certificate out, so a number of repetitions costs almost nothing, however
large it is. But a node may repeat a node that repeats another one, and so on. Each such level can make the
duration and the two counts up to 1001 digits longer, and the checker computes them exactly. Every further node
that uses a node with such long numbers, even in a short line such as `node 502 cat 501 2`, gets three numbers
of that length of its own. In the worst case the memory therefore grows with the square of the size of the file:
in the three cases with 125, 250 and 500 repetitions below, twice the file needed four times the memory. The time
of a replay grows with the size of the numbers that it makes, and so with the square of the size of the file at
most.

So a small file can ask for much of both. Among the measured cases, a file of 1.0 MB with 1,600 nested repetitions
and 23,000 lines that use the outermost one needs 14.2 GB for its replay, and another file of 1.0 MB, in which 33,000
parts of the path are the outermost of 700 repetitions, takes 17 s. Other files may cost more. A memory limit
covers these numbers and stops such a replay; the other certificates of the run are still replayed. Without a limit
the Java heap can run out, and then there is no report at all. So give `--max-memory` for certificates that you did not
make yourself, with room below the heap size as the first section describes; see
[Replaying certificates](REPLAYING.md#certificates-of-others-give-a-memory-limit).

These are the measured cases, of the checker alone without the command, with 8 cores and 28 GB of heap, each in a
Java virtual machine of its own, and for its first replay there; later ones were up to three and a half times as
fast. *Accounted* is what the certificate keeps after reading, and *peak* what its replay needs besides at its
largest moment. Where two times are given, the first is that under the parallel collector and the second that under
G1.

| Certificate | Input of the program | File | Reading | Accounted | Replay | Peak |
|---|---|---|---|---|---|---|
| 100,000 steps, each its own part | `steps-100000` | 3.4 MB | 0.1 s | 9.7 MB | 0.08 s | 3.2 MB |
| 1,000,000 steps, each its own part | `steps-1000000` | 36 MB | 0.5 / 0.6 s | 90 MB | 0.4 / 0.3 s | 32 MB |
| 10,000 sequences, each twice the one before | `doubles-10000` | 0.24 MB | 0.02 s | 0.21 MB | 0.02 / 0.03 s | 21 MB |
| 100 nested repetitions, each with a number of 1001 digits | `powers-100-1001` | 0.10 MB | 0.03 s | 0.06 MB | 0.3 / 0.4 s | 6.6 MB |
| 300 of them | `powers-300-1001` | 0.31 MB | 0.04 / 0.03 s | 0.18 MB | 2.3 / 2.6 s | 57 MB |
| 1,000 of them | `powers-1000-1001` | 1.0 MB | 0.06 s | 0.58 MB | 11 s | 627 MB |
| 2,500 of them | `powers-2500-1001` | 2.6 MB | 0.1 s | 1.5 MB | 58 / 56 s | 3.9 GB |
| 125 of them, and 4,500 lines that use the outermost one | `copies-125-1001-4500` | 0.22 MB | 0.03 s | 0.18 MB | 0.8 / 1.0 s | 0.71 GB |
| 250 of them, and 9,000 such lines | `copies-250-1001-9000` | 0.43 MB | 0.04 s | 0.36 MB | 3.2 / 3.3 s | 2.8 GB |
| 500 of them, and 18,000 such lines | `copies-500-1001-18000` | 0.88 MB | 0.05 s | 0.71 MB | 8.3 s | 11.4 GB |
| 1,600 repetitions with numbers of 300 digits, and 23,000 such lines | `copies-1600-300-23000` | 1.0 MB | 0.04 / 0.05 s | 0.78 MB | 9.9 / 8.8 s | 14.2 GB |
| 700 repetitions with numbers of 1001 digits, and 33,000 parts that are the outermost one | `parts-700-1001-33000` | 1.0 MB | 0.06 s | 0.68 MB | 17 / 16 s | 308 MB |

The program is `CertificateMeasurement` in the test sources of `ctphi-cli`; it was run as
`java -Xmx28g -XX:+UseParallelGC -cp ... io.github.joulook.ctphi.testkit.CertificateMeasurement INPUT`, and with
`-XX:+UseG1GC`. A memory limit of half the peak stopped the replay in every case.

A time limit can take effect late, by as much as the longest time in which the checker does not check for it. That
is mostly the length of a garbage collection, which halts the program and can take more than a second. For
`copies-500-1001-18000`, 60 time limits were spread over the time of a replay
(`-Dctphi.deadlines=60`); the later ones were not reached, because the replays with a limit were faster than the one
that gave this time, with 2 cores about twice as fast:

| Collector | Cores | Limits reached | Latest stop after its limit | Longest time without a check |
|---|---|---|---|---|
| parallel | 8 | 48 of 60 | 1.0 s | 1.1 s |
| parallel | 2 | 29 of 60 | 1.1 s | 1.3 s |
| G1 | 8 | 47 of 60 | 0.6 s | 0.7 s |
| G1 | 2 | 28 of 60 | 0.3 s | 0.6 s |

These are the values of single runs, not bounds: another run with the parallel collector and 8 cores had 1.3 s without
a check. How late a stop is depends on whether its limit falls into a long collection. A long multiplication is not
the reason, since the checker makes it in pieces and can check the limits between them.

One kind of work is not counted by its size: when a formula compares two counts, the comparison counts as one step,
however long the counts are. About a thousand comparisons can pass between two checks, so with very long counts a
formula with many comparisons can delay a stop further. None of the inputs above has such a formula, and this
delay was not measured.

After a garbage collection, the heap that a certificate kept was never more than its accounted size, except under
G1 with a heap of 8 GB, where it was 1.2 times that size for 1,000,000 steps.

## Time of a replay with many certificates

Some parts of the work of `ctphi replay` grow with a product, however small the certificates are. These two were
measured:

- **Certificates times checks.** For each certificate, the checks of the property file are searched from the first one
  on until the one that the certificate names. A check that stands early is found at once.
- **Certificates times states.** Each replay goes once through all states of the graph.

The work also grows with the number of certificates times the size of the formula of the check, and times the number
of model files. This was not measured.

These are single runs of the whole command, with 8 cores, 16 GB of heap and the parallel collector. Each certificate
has 18 lines, and all were confirmed unless a time limit was given:

| Certificates | Checks in the property file | States of the graph | Time |
|---|---|---|---|
| 10,000, for the first check | 100,000 | 2 | 1.8 s |
| 5,000, for the last check | 100,000 | 2 | 21 s |
| 10,000, for the last check | 50,000 | 2 | 13 s |
| 10,000, for the last check | 100,000 | 2 | 39 s |
| 1 | 1 | 1,000,000 | 1.7 s |
| 500 | 1 | 1,000,000 | 7.5 s |
| 1,000 | 1 | 500,000 | 8.6 s |
| 1,000 | 1 | 1,000,000 | 14 s |

A time limit ends both measured cases: with `--timeout 5`, the run with 10,000 certificates for the last of 100,000
checks and the one with 1,000 certificates and 1,000,000 states each took between 5.2 and 5.3 s, the start of the Java
virtual machine included.

## Pipes as input files

A time limit does not end the wait for a named pipe that no program writes to: the operating system does not let ctphi
open the file until a writer comes, and ctphi cannot check its limits before that. This holds for every command
that reads files. For example, after `mkfifo pipe.ctm`, the command
`ctphi compose pipe.ctm --output graph.ctm --timeout 1` waits until it is stopped from outside. Give regular files.

## File names that are not UTF-8

On Linux a file name can hold any bytes. With a UTF-8 locale, the Java virtual machine replaces the bytes that are not
valid UTF-8 before ctphi sees the argument, and two consequences are known, for every command:

- Two different files can look the same. With `LC_ALL=C.UTF-8`, the files named by the single byte `0xFF` or `0xFE` and
  then `.ctm` are refused as one file given twice, with exit code 5.
- An output can get another name. With `LC_ALL=C.UTF-8`, a report for `--output $'\xff'` is written to a file named
  by the replacement character U+FFFD, with the exit code of a run without a problem.

Use names that are valid in the locale.

## Length of an input argument

A model, property or certificate argument whose text, as given on the command line, is longer than 4096
UTF-16 units (in Java terms, the `String.length()` of the argument) is not read. The limit applies
to the argument as given, not to the path it resolves to: an argument longer than 4096 units is
refused even if it names a readable file, for example through redundant separators such as
`dir////model.ctm`.

Such an argument gives the error `E-IO-READ` with the message
`cannot read the file: not a valid path`, and the whole argument as the diagnostic's file. A
report lists that input without a digest; the other inputs are still read; the inputs are
rejected and the run ends with exit code 4, unless a failure with a higher exit code also occurs.

## Names in messages

A diagnostic's message quotes a name from an input (a model, component, declaration, automaton, check,
clock, channel, event, label, proposition, location, state or label element, or a `--check` id) with at
most 32 code points: a longer name is shown as its first 32 code points followed by `...`. For a name
read from an input file, the position of the diagnostic identifies the name in the file. A `--check` id
has no position in a file: it is the id given on the command line.

Numeric values and paths in messages are written whole. Other text that a message quotes from an
input is shortened in the same way as a name. This includes the unexpected token of a syntax error,
also if it is a number, and a numeric spelling that a component file may not use, such as `-3` or
`2.5`.
