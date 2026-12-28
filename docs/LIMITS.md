# Limits of a run

ctphi bounds the resources of a run and the inputs it reads. This page lists the limits that a
user should know about, with what happens when one is reached. They concern every command that reads
model files. In this build that is `compose`; `check` and `replay` are not implemented yet (see the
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
input before, and, for `check` and `replay`, a report; `compose` then writes no model file. With a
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

No command replays certificates in this build. This section describes the checker as a library, with the
limits that a program gives to it. The [format](schema/ctphi-certificate-1.md) is described on its own page.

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
covers these numbers and stops such a replay, in the way that the first section describes; without a limit, the
Java heap can run out. A program that replays certificates of others should give one.

These are the measured cases, with 8 cores and 28 GB of heap, each in a Java virtual machine of its own, and for its
first replay there; later ones were up to three and a half times as fast. *Accounted* is what the certificate keeps
after reading, and *peak* what its replay needs besides at its largest moment. Where two times are given, the
first is that under the parallel collector and the second that under G1.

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

## Length of an input argument

A model or property argument whose text, as given on the command line, is longer than 4096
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
