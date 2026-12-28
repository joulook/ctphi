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
"""The reports of `ctphi replay` on the runs of fixtures/replay/runs.txt: each passes the schema checker in both
forms, with the certificates that the list says are replayed, and has the outcomes of the list."""

import hashlib
import os
import re
import unittest

from diff import testkit
from schema import report_schema

FIXTURES = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "fixtures"))


def runs():
    """The runs of the list: name, arguments with whole paths, exit code, and the lines of the results."""
    with open(os.path.join(FIXTURES, "replay", "runs.txt"), encoding="utf-8") as file:
        blocks = file.read().split("\n\n")
    result = []
    for block in blocks:
        lines = [line for line in block.splitlines() if not line.startswith("#")]
        if lines:
            words = [line.split(" ", 1) for line in lines]
            assert [word[0] for word in words[:3]] == ["run", "args", "exit"], lines
            arguments = [os.path.join(FIXTURES, argument) if re.search(r"\.(tg|ctm|ctp|ctc)$", argument) else argument
                         for argument in words[1][1].split(" ")]
            result.append((words[0][1], arguments, int(words[2][1]), lines[3:]))
    return result


def relative(path):
    return "-" if path is None else os.path.relpath(path, FIXTURES)


def results(report):
    """What a report says, as the list writes it."""
    lines = ["diagnostic %s %d:%d %s" % (relative(item["file"]), item["line"] or 0, item["column"] or 0, item["code"])
             for item in report["diagnostics"]]
    for record in report["certificates"]:
        lines.append(" ".join(["record", relative(record["file"]), record["outcome"]]
                              + ([record["reason"]] if "reason" in record else [])))
    return lines


@unittest.skipUnless(testkit.available(), "needs the Java adapter, which diffTest provides")
class ReplayCommandTest(unittest.TestCase):

    maxDiff = None

    def test_the_reports_of_the_listed_runs(self):
        listed = runs()
        self.assertGreater(len(listed), 30)
        text = "".join("\t".join(arguments + ["--format", form]) + "\n"
                       for _, arguments, _, _ in listed for form in ("json", "text"))
        answers = []
        lines = []
        for line in testkit.run("replay", text):
            if line == "end":
                answers.append((int(lines[0]), "".join(part + "\n" for part in lines[1:])))
                lines = []
            else:
                lines.append(line)
        self.assertEqual(len(answers), 2 * len(listed))
        for number, (name, arguments, code, wanted) in enumerate(listed):
            with self.subTest(name):
                (json_code, json_report), (text_code, text_report) = answers[2 * number:2 * number + 2]
                replayed = [os.path.join(FIXTURES, line.split(" ")[1]) for line in wanted if line.startswith("record ")]
                report = report_schema.check_pair(json_report, text_report, replayed)
                self.assertEqual(results(report), wanted)
                self.assertEqual((json_code, text_code, report["exit"]), (code, code, code))
                files = [argument for argument in arguments if argument.startswith(FIXTURES)]
                self.assertEqual([item["path"] for item in report["inputs"]], files)
                for item in report["inputs"]:
                    if item["sha256"] is not None:
                        with open(item["path"], "rb") as file:
                            self.assertEqual(item["sha256"], hashlib.sha256(file.read()).hexdigest())


if __name__ == "__main__":
    unittest.main()
