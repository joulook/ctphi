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
