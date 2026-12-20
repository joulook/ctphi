# Limits of a run

ctphi bounds the resources of a run and the inputs it reads. This page lists the limits that a
user should know about, with what happens when one is reached. They concern the commands that read
model and property files; in this build those commands are not implemented yet (see the status in
the [README](../README.md)), so the page describes how the reading of inputs behaves within them.

## Memory: leave room between `--max-memory` and the Java heap

`--max-memory SIZE` bounds the memory that ctphi accounts for: the structures it builds from its
inputs and for its checks. It does not bound what the Java virtual machine needs besides, in
particular the work space of the garbage collector. The Java heap must therefore be larger than
the limit, with room to spare. Set the heap through `JAVA_OPTS`, for example:

```
JAVA_OPTS=-Xmx4g ctphi check model.ctm properties.ctp --max-memory 3G --output report.json
```

When the limit is reached, the run ends with exit code 3 and a report. With a limit close to the
heap size, this is not guaranteed under every garbage collector: the heap may run out first; the
run then ends abnormally, usually with an internal error (exit code 6), and no report is
guaranteed. No fixed margin is promised: more room between the limit and the heap size reduces
this risk but does not exclude it.

## Length of an input argument

A model or property argument whose text, as given on the command line, is longer than 4096
UTF-16 units (in Java terms, the `String.length()` of the argument) is not read. The limit applies
to the argument as given, not to the path it resolves to: an argument longer than 4096 units is
refused even if it names a readable file, for example through redundant separators such as
`dir////model.ctm`.

Such an argument gives the error `E-IO-READ` with the message
`cannot read the file: not a valid path`, and the whole argument as the diagnostic's file. The
report lists that input without a digest; the other inputs are still read; the inputs are
rejected and the run ends with exit code 4, unless a failure with a higher exit code also occurs.

## Names in messages

A diagnostic's message quotes a name from an input (a model, declaration, check, event,
proposition, state or label element, or a `--check` id) with at most 32 code points: a longer name
is shown as its first 32 code points followed by `...`. For a name read from an input file, the
position of the diagnostic identifies the name in the file. A `--check` id has no position in a
file: it is the id given on the command line. Numbers and paths in messages are written whole.
