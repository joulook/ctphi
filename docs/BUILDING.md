# Building ctphi

## Requirements

- A JDK 17. Gradle uses a JDK 17 that it finds on the machine, for example the one in `JAVA_HOME`,
  and never downloads one. If yours is elsewhere, name it:
  `./gradlew -Porg.gradle.java.installations.paths=/path/to/jdk-17 check`, or put that property in
  `~/.gradle/gradle.properties`.
- Python 3.13 or later, for `diffTest` only.

Pinned versions: Gradle 8.4, through the wrapper, which checks a downloaded distribution against
`distributionSha256Sum`; JUnit Jupiter 5.13.4 and JUnit Platform Launcher 1.13.4, for the tests
only. The build uses only Gradle's core plugins.

## Tasks

```
./gradlew check        # compile, test and run the checks below
./gradlew installDist  # install the command to build/install/ctphi/bin/ctphi
./gradlew diffTest     # run the Python tests in oracles/
```

- `test` and `check` do not need Python.
- `diffTest` runs the Python tests in `oracles/`: a smoke test of the Python environment, and
  differential tests that compare the library with independent Python reference implementations
  on inputs generated from fixed seeds. The differential tests run a test-only Java adapter from
  the test classes of `ctphi-cli`, so `diffTest` compiles them first. It uses `python3` from
  `PATH`, or the interpreter given with `-Pctphi.python` (a relative path is resolved against the
  repository root). It fails with a message if the interpreter is missing or is not Python 3.13
  or later, if no test ran (none found, or all skipped), or if the interpreter check or the test
  run takes longer than the time limit. The limit applies to each of the two
  separately; it is 600 seconds by default and can be set with `-Pctphi.pythonTimeout=<seconds>`
  (1 to 86400). When the limit is reached, the waiting is interrupted or the JVM of the build shuts
  down, the build makes a best-effort attempt to kill the interpreter and the processes it has
  started that are visible at that moment. Processes that have detached themselves or been
  reparented, and processes left running after the interpreter exits normally, may remain.
  The full output is kept in `build/tmp/diffTest/`; only its end is shown.
- What `diffTest` adds to `check`: the checks of the report schema in `oracles/` (the golden
  reports and their rejected variants, reports that the Java writers produce from random
  report models, and the reports of `ctphi replay` on the runs of `fixtures/replay/`), and the
  differential tests of the graph algorithms, of the readers of `.ctm`, `.ctp` and `.tg` files, of
  the composed graphs of networks, of the files that `ctphi compose` writes from them, byte for
  byte, and of the certificate checker: its outcomes and messages. They compare the Java code with
  second implementations written in Python from the same rules. It also runs the tests of a Python
  reference for the distance of two events, which is not compared with the Java code yet.
  The tests that need the Java adapter (the random reports, the runs of `ctphi replay` and the
  differential tests) run only under `diffTest`; run directly with `python3 -m unittest`, they are
  skipped.
- Seven tests of `ctphi-cli` take away a permission from a temporary directory or file and are
  skipped, through a JUnit assumption, when the file system lets the user act anyway, as it does
  for root: `CommandStartTest.uninspectableInputIsNoFailureAtTheStart`,
  `CommandStartTest.uninspectableOutputIsAFailureAtTheStart`,
  `CommandStartTest.uninspectableCertificateGivenTwiceIsAUsageError`,
  `ComposeCommandTest.anOutputThatCannotBeInspected`,
  `ComposePipelineTest.theDirectoryOfTheOutput`,
  `ReportPipelineTest.readOnlyOutputDirectoryPublishesNothing` and
  `ReportPipelineTest.uninspectableInputIsRejectedInTheReport`. Run the tests as a user other
  than root for all of them to run.

## What `check` verifies

Besides compiling with `--release 17`, all lint warnings as errors (except those about missing
class path entries) and sources read as UTF-8, and running the tests:

- every documentation comment of the main code, down to package-private members, through the
  compiler's doclint, and the Javadoc of every module that declares types;
- every compiled package has a `package-info.java` in its source directory. Only the existence of
  that file is checked: a missing or empty package description is not detected;
- the module declarations: each module requires only the modules it is allowed to, uses and
  provides no services, is not open and opens no package, exports at most its `api` package, and
  holds only packages under its own name. There is one exception to the exports: the syntax module
  also exports its small package `syntax.internal.accounting` (the readers' estimates, their
  growing list and the cut of names in messages) to the command-line module alone, whose read step
  accounts its lists and quotes names the same way.
  Java exports whole packages, so that package holds nothing else; each module comes from the
  project of the same name.
  These rules concern module declarations;
- the main sources of every module do not name the parts of the Java library that find code by a name
  at run time: reflection, method handles, class loaders and services. Without this, the certificate
  checker could reach a checking back end that its module does not require. The check looks for the
  names in the source text, outside comments and literals. It stops accidents, not intent;
- the runtime class path of every module holds only modules of this build;
- the installed command: its `lib` directory holds exactly the ctphi module jars, and
  `ctphi --version` runs on the module path and prints the version.

All Java code, including the build's own code in `buildSrc`, is compiled by the toolchain's `javac`
command in a separate process: compiled in process, a source that is not valid UTF-8 is reported
but still compiles, with the bad bytes replaced; the `javac` command fails. When `javac` stops on a
syntax error, Gradle reports "exit code 4" and may leave a `javac.<time>.args` file next to the
module's build script; it is ignored by git and can be deleted.

The jars and the distribution archives are reproducible: they do not depend on file times, file
system order or the umask. The installed tree under `build/install` is not covered by this; its
file modes follow the umask.

## Building without network access

The build needs nothing beyond the Gradle distribution and the JUnit artifacts.

- `--offline` makes Gradle resolve dependencies from its cache only, for example
  `./gradlew --offline check installDist`.
- `--offline` does not cover the wrapper's own download of Gradle. The wrapper looks for an unpacked
  distribution in `$GRADLE_USER_HOME/wrapper/dists/gradle-8.4-bin/<hash>/` and uses it without
  network access when it is there with its marker file `gradle-8.4-bin.zip.ok`. To prepare an
  offline machine, run the wrapper once on a connected machine and copy that directory, or run an
  installed Gradle 8.4 directly (`gradle --offline check`). The wrapper checks the checksum only
  when it downloads; an unpacked distribution is used as it is.
- To build from a shared dependency cache without writing to it, point `GRADLE_RO_DEP_CACHE` at
  that cache's `caches` directory and `GRADLE_USER_HOME` at a writable directory of your own.

## Layout

The modules `ctphi-core`, `ctphi-syntax`, `ctphi-graph`, `ctphi-frontend`, `ctphi-replay` and
`ctphi-cli` contain code; the other modules are still empty. The table gives the role of each. Each
`ctphi-<name>` directory is a Java module named `io.github.joulook.ctphi.<name>`.

| Directory | Role |
|---|---|
| `ctphi-core` | exact arithmetic, model types, the declarations of model files, the syntax tree of properties, graph storage, diagnostics, resource budgets |
| `ctphi-syntax` | readers and static checks for `.ctm`, `.ctp` and `.tg` files |
| `ctphi-frontend` | the composed graph of a network of timed automata, and the writer of its model file |
| `ctphi-compile` | the property compiler |
| `ctphi-graph` | reachability, strongly connected components, divergence |
| `ctphi-obs`, `ctphi-lbl` | the observer and labeling back ends |
| `ctphi-span`, `ctphi-causal` | fixed-span and causal-color checks |
| `ctphi-combine` | the verdict combiner |
| `ctphi-evidence` | certificates and explanations |
| `ctphi-replay` | the reader of certificate files ([format](schema/ctphi-certificate-1.md)) and the independent certificate checker, which [`ctphi replay`](REPLAYING.md) uses; it declares no dependency on the back ends |
| `ctphi-cli` | the `ctphi` command |
| `oracles` | the Python reference implementations and the differential tests |
| `buildSrc` | the build's own task types |
