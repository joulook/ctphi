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

"""The command that decides the distance checks of a property file."""

import contextlib
import io
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

from distance import run

PULSES = """dtg pulses {
  events a, b;
  state q4;
  state q0 {a};
  state q1 {a};
  state q2 {b};
  state q3 {b};
  edge q0 -> q1 [1,1];
  edge q1 -> q2 [7,7];
  edge q2 -> q3 [2,2];
  edge q3 -> q4 [1,1];
  edge q4 -> q4 [1,1];
  init q0;
}
"""
WAITING = """dtg waiting {
  events a, b, c;
  props p;
  state s {a, p};
  state t {c};
  edge s -> t [0,inf);
  edge t -> t [1,1];
  init s;
}
"""
NETWORK = """network lamp {
  events a, b;
  clocks;
  automaton one {
    location l;
    init l;
  }
}
"""
LATE = '{"checks":[{"acceptances":["target-too-late"],"id":"c1","register":"9","verdict":"FAILS"}]}\n'
NO_MEMORY = "out of memory: the graph or the bounds are too large\n"
NOT_WRITTEN = "the result could not be written\n"


class Files(unittest.TestCase):

    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.directory = Path(directory.name)

    def write(self, name, text):
        path = self.directory / name
        path.write_bytes(text if isinstance(text, bytes) else text.encode())
        return str(path)

    def ended(self, expected, words, stdout=subprocess.PIPE, stderr=subprocess.PIPE, **options):
        """Runs the command as a program and compares its exit code and what its streams got."""
        done = subprocess.run([sys.executable, "-I", "-B", run.__file__, *words], cwd=self.directory,
                              stdout=stdout, stderr=stderr, text=True, timeout=60, **options)
        self.assertEqual(expected, (done.returncode, done.stdout, done.stderr))


class CommandTest(Files):

    def run_main(self, *words):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = run.main(list(words))
        return code, out.getvalue(), err.getvalue()

    def answered(self, expected, *words):
        self.assertEqual((0, expected, ""), self.run_main(*words))

    def refused(self, part, *words):
        code, out, err = self.run_main(*words)
        self.assertEqual((2, ""), (code, out))
        self.assertRegex(err, r"\A[^\n]+\n\Z")
        self.assertIn(part, err)

    def test_as_a_program_from_another_directory(self):
        model = self.write("m.ctm", PULSES)
        properties = self.write("p.ctp", "check c1 { sd(a, b, 4, 8); }")
        self.ended((0, LATE, ""), [model, properties])
        self.ended((2, "", run.USAGE + "\n"), [])

    def test_order_selection_and_infinite_bounds(self):
        models = [self.write("m.ctm", PULSES), self.write("w.ctm", WAITING)]
        properties = self.write("p.ctp", """
            check z on waiting { sd(a, b, 0, inf); }
            check y on waiting { sd(a, b, -inf, inf); }
            check x on pulses { sd(a, b, -1, 9); }
            check w on waiting { sd(b, a, -2, 0); }
            check v on waiting { sd(b, a, -inf, 0); }""")
        z = '{"acceptances":["target-missing"],"id":"z","register":"1","verdict":"FAILS"}'
        y = z.replace('"z"', '"y"')
        x = '{"acceptances":[],"id":"x","register":"10","verdict":"HOLDS"}'
        w = '{"acceptances":["source-too-late"],"id":"w","register":"3","verdict":"FAILS"}'
        v = '{"acceptances":["source-missing"],"id":"v","register":"1","verdict":"FAILS"}'
        self.answered('{"checks":[%s,%s,%s,%s,%s]}\n' % (z, y, x, w, v), *models, properties)
        self.answered('{"checks":[%s,%s]}\n' % (z, x), "--check", "x", "--check", "z", *models, properties)
        self.answered('{"checks":[%s]}\n' % y, *models, properties, "--check", "y")

    def test_unsupported_checks(self):
        models = [self.write("m.ctm", PULSES), self.write("n.ctm", NETWORK), self.write("r.ctm", "rdtg r { }")]
        formulas = ["on pulses { !sd(a, b, 0, 1); }", "on pulses { sd(a, b, 0, 1) && sd(a, b, 0, 2); }",
                    "on pulses { order(a, b); }", "on pulses { clauseI(a, b; true); }",
                    "on pulses { ranks { nn(a, b, [0, 1]) }; }",
                    "on lamp { sd(a, b, 0, 1); }", "on r { sd(a, b, 0, 1); }"]
        text = "".join("check c%d %s\n" % (i, formula) for i, formula in enumerate(formulas))
        self.answered('{"checks":[%s]}\n' % ",".join('{"id":"c%d","verdict":"UNSUPPORTED"}' % i for i in range(7)),
                      *models, self.write("p.ctp", text))

    def test_parentheses_options_and_warnings_do_not_matter(self):
        model = self.write("m.ctm", PULSES)
        self.answered(LATE, model, self.write("p.ctp", "check c1 backend lbl budget (a, b) 1 { ((sd(a, b, 4, 8))); }"))
        self.answered('{"checks":[{"acceptances":["source-before-target"],"id":"c","register":"1","verdict":"FAILS"}]}\n',
                      model, self.write("q.ctp", "check c { sd(a, b, 3, 2); }"))

    def test_wrong_arguments(self):
        model = self.write("m.ctm", PULSES)
        properties = self.write("p.ctp", "check c1 { sd(a, b, 4, 8); }")
        for words in ([], [model], [properties], [properties, model], [model, properties, properties],
                      [model, properties, "--check"], ["--size", model, properties], ["-h"]):
            self.refused("usage: ", *words)
        self.refused("there is no check 'c\\n2'", "--check", "c\n2", model, properties)
        self.refused("--check 'c1' is given twice", "--check", "c1", "--check", "c1", model, properties)

    def test_faulty_inputs(self):
        model = self.write("m.ctm", PULSES)
        good = self.write("p.ctp", "check c1 { sd(a, b, 4, 8); }")
        self.refused("m2.ctm':1:1: E-CTM-SYNTAX", self.write("m2.ctm", "graph g {}"), good)
        self.refused("m3.ctm':4:7: E-CTM-ENCODING", self.write("m3.ctm", b"\n\n\n// abc\xff"), good)
        self.refused("m4.ctm':8:17: E-CTM-INTERVAL", self.write("m4.ctm", PULSES.replace("[1,1]", "[2,1]", 1)), good)
        self.refused("p2.ctp':1:18: E-CTP-MEMBER-EVENTS", model, self.write("p2.ctp", "check c1 { sd(a, a, 4, 8); }"))
        self.refused("p3.ctp':1:18: E-CTP-UNKNOWN-NAME", model, self.write("p3.ctp", "check c1 { sd(a, x, 4, 8); }"))
        self.refused("E-CTP-ON", model, self.write("p4.ctp", "check c1 on other { sd(a, b, 4, 8); }"))
        self.refused("E-CTM-NAME-DUP", model, self.write("m5.ctm", PULSES), good)

    def test_a_fault_of_a_check_that_is_not_selected(self):
        properties = self.write("p.ctp", "check c1 { sd(a, b, 4, 8); } check c2 { sd(a, x, 4, 8); }")
        self.refused("E-CTP-UNKNOWN-NAME", "--check", "c1", self.write("m.ctm", PULSES), properties)

    def test_unreadable_files(self):
        properties = self.write("p.ctp", "check c1 { sd(a, b, 4, 8); }")
        self.refused("cannot be read: FileNotFoundError", str(self.directory / "none.ctm"), properties)
        self.refused("cannot be read: ValueError", "\0.ctm", properties)

    def test_memory_that_runs_out(self):
        model = self.write("m.ctm", PULSES)
        with mock.patch.object(run, "verdict", side_effect=MemoryError):
            code, out, err = self.run_main(model, self.write("p.ctp", "check c1 { sd(a, b, 4, 8); }"))
        self.assertEqual((3, "", NO_MEMORY), (code, out, err))

    @unittest.skipUnless(sys.platform == "linux", "needs a limit on the address space")
    def test_memory_that_runs_out_in_a_program(self):
        import resource

        limit = 256 * 1024 * 1024
        words = [self.write("w.ctm", WAITING), self.write("p.ctp", "check c1 { sd(a, b, 0, 1000000); }")]
        self.ended((3, "", NO_MEMORY), words, preexec_fn=lambda: resource.setrlimit(resource.RLIMIT_AS, (limit, limit)))


@unittest.skipUnless(os.name == "posix", "closes file descriptors of a child process")
class OutputTest(Files):
    """Streams that are closed, or that cannot be written."""

    def setUp(self):
        super().setUp()
        model = self.write("m.ctm", PULSES)
        self.good = [model, self.write("p.ctp", "check c1 { sd(a, b, 4, 8); }")]
        self.faulty = [model, self.write("q.ctp", "check c1 { sd(a, x, 4, 8); }")]

    def broken_pipe(self):
        reading, writing = os.pipe()
        os.close(reading)
        self.addCleanup(os.close, writing)
        return writing

    def test_result_to_a_closed_stream(self):
        self.ended((4, "", NOT_WRITTEN), self.good, preexec_fn=lambda: os.close(1))

    def test_result_to_a_broken_pipe(self):
        self.ended((4, None, NOT_WRITTEN), self.good, stdout=self.broken_pipe())

    @unittest.skipUnless(os.path.exists("/dev/full"), "needs /dev/full")
    def test_result_to_a_full_device(self):
        with open("/dev/full", "wb") as full:
            self.ended((4, None, NOT_WRITTEN), self.good, stdout=full)

    def test_message_to_a_closed_stream(self):
        self.ended((2, "", ""), self.faulty, preexec_fn=lambda: os.close(2))

    def test_message_to_a_broken_pipe(self):
        self.ended((2, "", None), self.faulty, stderr=self.broken_pipe())

    def test_both_streams_closed(self):
        self.ended((4, "", ""), self.good, preexec_fn=lambda: os.closerange(1, 3))

    def test_result_without_a_stream_for_messages(self):
        self.ended((0, LATE, ""), self.good, preexec_fn=lambda: os.close(2))


if __name__ == "__main__":
    unittest.main()
