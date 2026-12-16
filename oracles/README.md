# Reference oracles

This directory is for independent reference implementations, written in Python 3.13 with the
standard library only, that will cross-check ctphi. They will share no code with the Java
implementation. No oracle exists yet: today the directory holds only a smoke test of the Python
environment.

Run the tests from the repository root with

```
./gradlew diffTest                                  # uses python3 from PATH
./gradlew diffTest -Pctphi.python=/path/to/python3  # uses the given interpreter
```

or directly, from this directory:

```
python3 -I -B -m unittest discover --start-directory tests --top-level-directory .
```

A relative `-Pctphi.python` path is resolved against the repository root. `diffTest` stops with an
error message if the interpreter cannot be found, is not Python 3.13 or later, runs no test (none
found, or all skipped), or exceeds the time limit (`-Pctphi.pythonTimeout=<seconds>`, default 600);
see [docs/BUILDING.md](../docs/BUILDING.md). The Java tests (`./gradlew test`) do not need Python.

Layout:

- `tests/`: the `unittest` test modules. `test_environment.py` checks that the interpreter is recent
  enough and that its `json` module reads large integers exactly.
