# Copyright 2026 The ctphi Authors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""Decides the checks of a property file that are one member sd on a dtg.

    python3 -I -B oracles/distance/run.py [--check ID]... MODEL.ctm... PROPERTY.ctp

Writes one line, a JSON object with sorted keys and without spaces: "checks" lists the checks in the
order of the property file, all of them or those named by --check. Each has "id" and "verdict"; for
HOLDS and FAILS also "acceptances", every kind of violation that can be reached, sorted, and
"register", the number at which times are cut off, as a string. The verdict is UNSUPPORTED for a
check whose formula is not exactly one member sd, or whose model is not a dtg. The options of a check do
not change the answer, which is the exact one.

The exit code is 0 only if the result was written. Otherwise a line on standard error says why, if it
can be written; it never goes to standard output, which then holds no complete result. The codes are
2  wrong arguments, a file that cannot be read, or an input that the reader finds faulty; a
   declaration that ctphi does not support yet is no fault
3  the memory ran out, as far as Python is told: the system may also end the process by a signal
4  the result could not be written

The size of the computation grows with the bounds, and nothing limits it: use small numbers.
"""

import json
import math
import os
import sys
from pathlib import Path

if __name__ == "__main__":
    # -I keeps the directory of this file off the search path; the packages are one level up.
    sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from diff.divergence import INF, Graph
from distance.product import verdict

USAGE = "usage: run.py [--check ID]... MODEL.ctm... PROPERTY.ctp"


class Refused(Exception):
    """Wrong arguments or a faulty input, with the line for standard error."""


def _arguments(words):
    """The ids after --check, and the paths of the model files and the property file."""
    selected, paths = [], []
    rest = iter(words)
    for word in rest:
        if word == "--check":
            name = next(rest, None)
            if name is None:
                raise Refused(USAGE)
            if name in selected:
                raise Refused("--check %s is given twice" % ascii(name))
            selected.append(name)
        elif word.startswith("-"):
            raise Refused(USAGE)
        else:
            paths.append(word)
    if len(paths) < 2 or not paths[-1].endswith(".ctp") or not all(path.endswith(".ctm") for path in paths[:-1]):
        raise Refused(USAGE)
    return selected, paths


def _questions(files):
    """The checks of the files, a list of (path, bytes) with the property file last, in order:
    (id, None) for an unsupported one, otherwise (id, (graph, a, b, l, u, initial state)).

    This function alone uses the reader and knows what it returns."""
    from diff import input_reader

    readings = [input_reader.read(data, "CTM" if path.endswith(".ctm") else "CTP") for path, data in files]
    faults = [(index, line, column, code) for index, reading in enumerate(readings)
              for line, column, code in reading.diagnostics]
    if all(reading.parsed for reading in readings):
        for text in input_reader.group_dump(files):
            _, index, position, code = text.split(" ")
            faults.append((int(index), *map(int, position.split(":")), code))
    for index, line, column, code in sorted(faults):
        if code.startswith("E-") and code != "E-FEATURE-UNAVAILABLE":
            raise Refused("%s:%d:%d: %s" % (ascii(files[index][0]), line, column, code))

    models = {model.name.text: model for reading in readings[:-1] for model in reading.items}
    questions = []
    for check in readings[-1].items:
        model = models[check.on.text] if check.on else next(iter(models.values()))
        question = None
        # The dump of a formula that is one member begins with its word, any other with a parenthesis.
        if model.kind == "dtg" and check.lines[-1].startswith("formula sd("):
            a, b, l, u = check.members[0].values
            question = _graph(model) + (a.text, b.text, -math.inf if l is None else int(l.text),
                                        math.inf if u is None else int(u.text))
        questions.append((check.name.text, question))
    return questions


def _graph(model):
    """The graph of a dtg declaration and the number of its initial state."""
    number = {name.text: index for index, (name, _) in enumerate(model.states)}
    edges = [(number[source.text], number[target.text], int(lower.text), INF if upper is None else int(upper.text))
             for source, target, _, lower, upper in model.edges]
    return Graph([{name.text for name in label} for _, label in model.states], edges), number[model.init.text]


def _answer(name, question):
    if question is None:
        return {"id": name, "verdict": "UNSUPPORTED"}
    graph, initial, a, b, l, u = question
    result = verdict(graph, a, b, l, u, initial)
    return {"acceptances": result.acceptances, "id": name, "register": str(result.register),
            "verdict": result.verdict}


def answers(words):
    """The result for the arguments, or Refused."""
    selected, paths = _arguments(words)
    files = []
    for path in paths:
        try:
            files.append((path, Path(path).read_bytes()))
        except (OSError, ValueError) as error:
            raise Refused("%s cannot be read: %s" % (ascii(path), type(error).__name__)) from error
    questions = _questions(files)
    known = [name for name, _ in questions]
    for name in selected:
        if name not in known:
            raise Refused("there is no check %s" % ascii(name))
    return {"checks": [_answer(name, question) for name, question in questions if not selected or name in selected]}


def _written(stream, line):
    """Writes the line and says whether that worked. A stream is None if it was closed at the start."""
    if stream is None:
        return False
    try:
        stream.write(line + "\n")
        stream.flush()
    except OSError:
        # Python writes the rest of the buffer when it ends; without this it would fail again there
        # and change the exit code.
        os.dup2(os.open(os.devnull, os.O_WRONLY), stream.fileno())
        return False
    return True


def main(words):
    line = None
    try:
        line = json.dumps(answers(words), sort_keys=True, separators=(",", ":"))
    except Refused as refused:
        _written(sys.stderr, str(refused))
        return 2
    except MemoryError:
        pass    # the message comes after this handler, when what the error refers to is released
    if line is None:
        _written(sys.stderr, "out of memory: the graph or the bounds are too large")
        return 3
    if not _written(sys.stdout, line):
        _written(sys.stderr, "the result could not be written")
        return 4
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
