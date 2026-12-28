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
"""Certificates: the reference in diff/ against outcomes derived by hand and against the definitions of the
constraints, and the independent checker of ctphi against the reference."""

import collections
import functools
import hashlib
import os
import re
import tempfile
import unittest

from diff import certificate as checker
from diff import random_certificates, testkit

FILES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "fixtures", "certificates")
TOO_LONG = {"target-never-comes/large-exponent.ctc"}
SEEDS = range(2000)
REASONS = 32

MODEL = b"dtg model { events a, b; state q0 {a}; state q1; edge q0 -> q1 [1,1]; edge q1 -> q1 [1,1]; init q0; }\n"
OTHER = b"dtg other { events a; state q; init q; }\n"
PROPERTY = b"check c1 on model { sd(a, b, 0, 5); }\n"


def digest(data):
    return hashlib.sha256(data).hexdigest()


LINES = ["ctphi-certificate-1", "tool 0.1.0", "model " + digest(MODEL), "property " + digest(PROPERTY), "check c1",
         "job c1.1", "witness target-too-late", "start q0", "node 1 step q0 1 1", "node 2 step q1 1 1", "node 3 pow 2 5",
         "part 1", "part 3", "part 2", "trigger 0", "decided 2", "loop 2", "end"]

# A line of the example, its replacement, and the place and code of the error, derived by hand.
CHANGES = [
    (1, "ctphi-certificate-1\r", "1:20 E-CTC-SYNTAX"),
    (1, "ctphi-certificate-2", "1:1 E-CTC-VERSION"),
    (1, "ctphi-certificate-99999999999", "1:1 E-CTC-VERSION"),
    (1, "ctphi-certificate-" + "7" * 40, "1:1 E-CTC-VERSION"),
    (1, "ctphi-certificate-0", "1:1 E-CTC-SYNTAX"),
    (1, "ctphi-certificate-01", "1:1 E-CTC-SYNTAX"),
    (1, "ctphi-certificate-1x", "1:1 E-CTC-SYNTAX"),
    (1, "ctphi-certificate-", "1:1 E-CTC-SYNTAX"),
    (2, "tool 1/2", "2:6 E-CTC-SYNTAX"),
    (3, "model " + "A" * 64, "3:7 E-CTC-SYNTAX"),
    (3, "model " + "1" * 63, "3:7 E-CTC-SYNTAX"),
    (3, "model " + "1" * 65, "3:7 E-CTC-SYNTAX"),
    (5, "check 1c", "5:7 E-CTC-SYNTAX"),
    (6, "job c+1", "6:5 E-CTC-SYNTAX"),
    (7, "witness target-too", "7:9 E-CTC-SYNTAX"),
    (8, "start q0\n", "9:1 E-CTC-SYNTAX"),
    (9, "node 0 step q0 1 1", "9:6 E-CTC-SYNTAX"),
    (9, "node 1 step q0 0 1", "9:16 E-CTC-SYNTAX"),
    (9, "node 1 step q0 2147483648 1", "9:16 E-CTC-NUMBER"),
    (9, "node 1 step q0 1%s 1" % ("0" * 1001), "9:16 E-CTC-NUMBER"),
    (10, "node\t2 step q1 1 1", "10:5 E-CTC-SYNTAX"),
    (10, "node  2 step q1 1 1", "10:6 E-CTC-SYNTAX"),
    (10, "node 2 step q1 1 1 ", "10:19 E-CTC-SYNTAX"),
    (10, " node 2 step q1 1 1", "10:1 E-CTC-SYNTAX"),
    (10, "node 2 step \x001 1 1", "10:13 E-CTC-SYNTAX"),
    (10, "node 2 step \x801 1 1", "10:13 E-CTC-SYNTAX"),
    (10, "node 2 step q1 1 007", "10:18 E-CTC-SYNTAX"),
    (10, "node 2 step q1 1 +1", "10:18 E-CTC-SYNTAX"),
    (10, "node 2 step q1 1 " + "9" * 1002, "10:18 E-CTC-NUMBER"),
    (10, "node 2 step q1 1 0" + "9" * 1001, "10:18 E-CTC-SYNTAX"),
    (11, "node 3 dog 2 5", "11:8 E-CTC-SYNTAX"),
    (11, "node 3 pow 2 " + "9" * 1002, "11:14 E-CTC-NUMBER"),
    (11, "node 99999999999 pow 2 5", "11:6 E-CTC-NUMBER"),
    (11, "node 4 pow 2 5", "11:6 E-CTC-STRUCTURE"),
    (11, "node 3 cat 3 1", "11:12 E-CTC-STRUCTURE"),
    (11, "node 3 cat 1 3", "11:14 E-CTC-STRUCTURE"),
    (11, "node 3 pow 3 5", "11:12 E-CTC-STRUCTURE"),
    (11, "node 3 pow 2 0", "11:14 E-CTC-STRUCTURE"),
    (13, "part 4", "13:6 E-CTC-STRUCTURE"),
    (15, "trigger 3", "16:9 E-CTC-STRUCTURE"),
    (16, "decided 3", "17:6 E-CTC-STRUCTURE"),
    (17, "loop 3", "17:6 E-CTC-STRUCTURE"),
    (17, "loop 3 ", "17:6 E-CTC-STRUCTURE"),
    (17, "loop 2147483647", "17:6 E-CTC-STRUCTURE"),
    (17, "loop 2147483648", "17:6 E-CTC-NUMBER"),
    (17, "loop 1%s" % ("0" * 1001), "17:6 E-CTC-NUMBER"),
    (18, "end\nend", "19:1 E-CTC-SYNTAX"),
    (18, "end\n", "19:1 E-CTC-SYNTAX"),
]


def file_of(lines):
    return ("\n".join(lines) + "\n").encode("latin-1")


def replaced(number, line):
    return file_of(LINES[:number - 1] + [line] + LINES[number:])


def expected():
    """The files of fixtures/certificates with their outcomes, in the order of the list."""
    with open(os.path.join(FILES, "expected.txt"), encoding="utf-8") as file:
        return [line.rstrip("\n").split("\t") for line in file if not line.startswith("#")]


def inputs(name):
    """The model, the property file and the certificate of a file of the list."""
    result = []
    for path in (os.path.join(os.path.dirname(name), "model.ctm"), os.path.join(os.path.dirname(name), "property.ctp"),
                 name):
        with open(os.path.join(FILES, path), "rb") as file:
            result.append(file.read())
    return result


def without_number(reason):
    return re.sub("^part [0-9]+", "part <i>", re.sub("^node [0-9]+", "node <n>", reason))


@functools.lru_cache(maxsize=None)
def random_cases():
    """The random cases, each with the outcome of the reference."""
    cases = [random_certificates.case(seed) for seed in SEEDS]
    return [(case, checker.outcome([case.model], case.properties, case.data)) for case in cases]


class CertificateReferenceTest(unittest.TestCase):
    """The reference alone."""

    def test_files_with_outcomes_derived_by_hand(self):
        skipped = set()
        for name, wanted in expected():
            model, properties, data = inputs(name)
            with self.subTest(name):
                try:
                    self.assertEqual(checker.outcome([model], properties, data), wanted)
                except checker.TooLong:
                    skipped.add(name)
                    continue
                if wanted == checker.CONFIRMED:
                    self.assertTrue(checker.shows_violation([model], properties, data))
        self.assertEqual(skipped, TOO_LONG)

    def test_errors_derived_by_hand(self):
        self.assertEqual(checker.outcome([MODEL], PROPERTY, file_of(LINES)), checker.CONFIRMED)
        for number, line, wanted in CHANGES:
            with self.subTest(line=line):
                self.assertEqual(checker.outcome([MODEL], PROPERTY, replaced(number, line)).split(" ")[:3],
                                 ["diag"] + wanted.split(" "))

    def test_every_confirmed_certificate_shows_a_violation(self):
        confirmed = 0
        for seed, (case, outcome) in enumerate(random_cases()):
            if outcome == checker.CONFIRMED:
                confirmed += 1
                self.assertTrue(checker.shows_violation([case.model], case.properties, case.data), seed)
        self.assertGreaterEqual(confirmed, 500)

    def test_random_certificates_show_every_kind_and_reason(self):
        kinds = collections.Counter()
        reasons = collections.Counter()
        errors = 0
        for case, outcome in random_cases():
            if outcome.startswith("diag"):
                self.assertTrue(case.changed)
                errors += 1
            elif outcome == checker.CONFIRMED:
                kinds[checker.read(case.data).kind] += 1
            else:
                reasons[without_number(outcome)] += 1
        self.assertEqual(set(kinds), checker.KINDS, kinds)
        listed = {without_number(outcome) for _, outcome in expected()} - {checker.CONFIRMED}
        self.assertEqual(len(listed), REASONS)
        self.assertEqual(set(reasons), listed, reasons)
        self.assertGreaterEqual(errors, 20)
        self.assertGreaterEqual(min(kinds.values()), 3, kinds)

    def test_the_kinds_agree_with_the_definitions(self):
        """For every kind and all marks on a run, confirmed means violated; and a violation of the constraint
        at a position has a kind and marks that are confirmed."""
        confirmed = violations = holds = 0
        for seed in range(0, 1200, 2):
            case = random_cases()[seed][0]
            certificate = checker.read(case.data)
            graph, constraint = checker.look_up(certificate.check, [case.model], case.properties)
            run, boundaries = checker.expand(certificate, graph)
            loop, end = boundaries[certificate.loop], run.last()
            if end > 25:
                continue
            for k in range(loop + 1):
                longer, _ = checker.expand(certificate, graph)
                violated = checker.violated(constraint, longer, k, loop)
                for w in range(k, loop + 1):
                    for kind in constraint.kinds():
                        if checker.judge(kind, constraint, run, k, w) == checker.CONFIRMED:
                            confirmed += 1
                            self.assertTrue(violated, (seed, kind, k, w))
                if not violated:
                    holds += 1
                    continue
                violations += 1
                # The loop is repeated until the marks fit before its last repetition.
                last = longer.last()
                needed = last + (end - last) % (end - loop) + (end - loop)
                while longer.last() < needed:
                    before = longer.last() - (end - loop)
                    longer.step(longer.states[before + 1], run.times[loop + 1 + (before - loop) % (end - loop)]
                                - run.times[loop + (before - loop) % (end - loop)])
                triggers = {k}
                if constraint.word == "sd":
                    for own, other in ((constraint.a, constraint.b), (constraint.b, constraint.a)):
                        match = longer.occurrence(other, longer.count(own, k)) if longer.holds(own, k) else None
                        triggers.add(k if match is None else match)
                self.assertTrue(any(
                    checker.judge(kind, constraint, longer, trigger, w) == checker.CONFIRMED
                    for trigger in triggers for w in range(trigger, needed - (end - loop) + 1)
                    for kind in constraint.kinds()), (seed, k))
        self.assertGreaterEqual(min(confirmed, violations, holds), 500, (confirmed, violations, holds))


@unittest.skipUnless(testkit.available(), "needs the Java adapter, which diffTest provides")
class CertificateDifferentialTest(unittest.TestCase):
    """The checker of ctphi against the reference."""

    maxDiff = None

    def outcomes(self, cases):
        """What ctphi says of cases (model files, property file, certificate), given as bytes."""
        with tempfile.TemporaryDirectory() as directory:
            written = {}

            def path(data, suffix):
                """The path of a file with this content; equal contents share it."""
                if (data, suffix) not in written:
                    written[data, suffix] = os.path.join(directory, "%d.%s" % (len(written), suffix))
                    with open(written[data, suffix], "xb") as file:
                        file.write(data)
                return written[data, suffix]

            text = "".join("\t".join([path(model, "ctm") for model in models]
                                     + [path(properties, "ctp"), path(data, "ctc")]) + "\n"
                           for models, properties, data in cases)
            lines = testkit.run("certificates", text)
        self.assertEqual(len(lines), 2 * len(cases))
        self.assertEqual(set(lines[1::2]), {"end"})
        return lines[::2]

    def compare(self, cases):
        """Compares the outcomes with those of the reference, the messages included."""
        ours = self.outcomes(cases)
        theirs = [checker.outcome(*case) for case in cases]
        differences = [(case[-1][-2000:], mine, other) for case, mine, other in zip(cases, ours, theirs) if mine != other]
        self.assertEqual(differences[:3], [], "%d of %d differ" % (len(differences), len(cases)))
        return ours

    def test_files_with_outcomes_derived_by_hand(self):
        cases = [([model], properties, data) for model, properties, data in (inputs(name) for name, _ in expected())]
        self.assertEqual(self.outcomes(cases), [outcome for _, outcome in expected()])

    def test_random_certificates(self):
        cases = [([case.model], case.properties, case.data) for case, _ in random_cases()]
        ours = self.outcomes(cases)
        differences = [(seed, mine, other) for seed, (mine, (_, other)) in enumerate(zip(ours, random_cases()))
                       if mine != other]
        self.assertEqual(differences[:5], [], "%d differ" % len(differences))

    def test_malformed_files(self):
        texts = [replaced(number, line) for number, line, _ in CHANGES]
        whole = file_of(LINES)
        texts += [whole[:n] for n in range(len(whole))]
        for i in range(len(LINES)):
            texts.append(file_of(LINES[:i] + LINES[i + 1:]))
            texts.append(file_of(LINES[:i + 1] + LINES[i:]))
            texts.append(file_of(LINES[:i] + LINES[i:i + 2][::-1] + LINES[i + 2:]))
        for i in range(len(whole)):
            texts += [whole[:i] + byte + whole[i + 1:] for byte in (b"\n", b" ", b"0", b"3", b"z", b"\x00", b"\xff")]
        ours = self.compare([([MODEL], PROPERTY, data) for data in texts])
        codes = {line.split(" ")[2] for line in ours if line.startswith("diag")}
        self.assertEqual(codes, {"E-CTC-" + code for code in (
            "SYNTAX", "NUMBER", "STRUCTURE", "VERSION", "INPUTS", "CHECK")})

    def test_other_files(self):
        two = LINES[:3] + ["model " + digest(OTHER)] + LINES[3:]
        zero = "0" * 64
        cases = [
            ([MODEL, OTHER], PROPERTY, file_of(two), checker.CONFIRMED),
            ([OTHER, MODEL], PROPERTY, file_of(two), "diag 3:7 E-CTC-INPUTS"),
            ([MODEL], PROPERTY, file_of(two), "diag 3:1 E-CTC-INPUTS"),
            ([MODEL, OTHER], PROPERTY, file_of(LINES), "diag 3:1 E-CTC-INPUTS"),
            ([MODEL, OTHER], PROPERTY, file_of(two[:3] + ["model " + zero] + two[4:]), "diag 4:7 E-CTC-INPUTS"),
            ([MODEL], PROPERTY, replaced(3, "model " + zero), "diag 3:7 E-CTC-INPUTS"),
            ([MODEL], PROPERTY, replaced(4, "property " + zero), "diag 4:10 E-CTC-INPUTS"),
            ([MODEL], PROPERTY, replaced(5, "check c2"), "diag 5:7 E-CTC-CHECK"),
            ([MODEL], PROPERTY, replaced(5, "check " + "c" * 33), "diag 5:7 E-CTC-CHECK"),
        ]
        ours = self.compare([case[:3] for case in cases])
        self.assertEqual([" ".join(line.split(" ")[:3]) for line in ours], [case[3] for case in cases])


if __name__ == "__main__":
    unittest.main()
