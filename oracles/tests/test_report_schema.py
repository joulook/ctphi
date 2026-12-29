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

"""The golden reports in fixtures/reports pass the schema checker, and changed copies do not."""

import copy
import json
import os
import re
import unittest

from diff import testkit
from schema import report_schema
from schema.report_schema import SchemaError

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
FIXTURES = os.path.join(ROOT, "fixtures", "reports")


def read(name):
    with open(os.path.join(FIXTURES, name), encoding="ascii", newline="") as stream:
        return stream.read()


MANIFEST = json.loads(read("manifest.json"))["reports"]


def fixture(name):
    for entry in MANIFEST:
        if entry["name"] == name:
            return entry
    raise KeyError(name)


def dump(report):
    """Writes a report as the JSON form does: two-space indentation, ASCII, a final line feed."""
    return json.dumps(report, indent=2, ensure_ascii=True) + "\n"


class GoldenReportsTest(unittest.TestCase):

    def test_manifest_lists_every_fixture(self):
        names = {entry["name"] for entry in MANIFEST}
        files = {name.rsplit(".", 1)[0] for name in os.listdir(FIXTURES) if name != "manifest.json"}
        self.assertEqual(files, names)
        for name in names:
            self.assertTrue(os.path.exists(os.path.join(FIXTURES, name + ".json")), name)
            self.assertTrue(os.path.exists(os.path.join(FIXTURES, name + ".txt")), name)

    def test_every_fixture_passes_in_both_forms_with_the_same_content(self):
        for entry in MANIFEST:
            with self.subTest(entry["name"]):
                report = report_schema.check_pair(read(entry["name"] + ".json"), read(entry["name"] + ".txt"),
                                                  entry["selection"])
                self.assertEqual(entry["command"], report["command"])
                self.assertEqual(entry["exit"], report["exit"])

    def test_dump_reproduces_the_json_form(self):
        # The mutation tests below rewrite the JSON form with dump(); check that it is faithful.
        for entry in MANIFEST:
            document = read(entry["name"] + ".json")
            self.assertEqual(document, dump(json.loads(document)), entry["name"])

    def test_large_numbers_come_back_digit_for_digit(self):
        report = json.loads(read("check-record-variants.json"))
        bounds = [pair["lagBound"] for record in report["checks"] if record.get("complete")
                  for pair in record["compiled"]["pairs"]]
        self.assertIn("123456789012345678901234567890", bounds)

    def test_escaped_text_decodes_to_the_original_characters(self):
        report = report_schema.check_text(read("check-escaped-text.txt"), [])
        self.assertEqual("dir with space/été\n\u0007.ctm", report["inputs"][0]["path"])
        self.assertIn("😀", report["diagnostics"][0]["message"])

    def test_lone_surrogates_are_kept_in_both_forms(self):
        entry = fixture("check-escaped-text")
        for escape, character in (("\\ud800", "\ud800"), ("\\udc00", "\udc00")):
            with self.subTest(escape):
                json_document = read("check-escaped-text.json").replace("\\u00e9", escape)
                text = read("check-escaped-text.txt").replace("\\u00e9", escape)
                report = report_schema.check_pair(json_document, text, entry["selection"])
                self.assertEqual("dir with space/" + character + "t" + character + "\n\u0007.ctm",
                                 report["inputs"][0]["path"])

    def test_measurement_names_beginning_with_none_are_read(self):
        entry = fixture("check-holds-only")
        for name in ("none", "nonetheless"):
            with self.subTest(name):
                report = report_schema.check_pair(
                    read("check-holds-only.json").replace('"states": 14\n', '"%s": 14\n' % name),
                    read("check-holds-only.txt").replace("stats:      states=14", "stats:      %s=14" % name),
                    entry["selection"])
                self.assertEqual({name: 14}, report["checks"][0]["stats"])

    def test_every_spelling_of_a_string_is_read(self):
        entry = fixture("check-escaped-text")
        canonical = report_schema.check_pair(read("check-escaped-text.json"), read("check-escaped-text.txt"),
                                             entry["selection"])
        for old, new in (("\\u00e9", "\\u00E9"), ("dir with space/", "dir\\u0020with space\\/")):
            with self.subTest(new):
                changed = report_schema.check_pair(read("check-escaped-text.json").replace(old, new),
                                                   read("check-escaped-text.txt").replace(old, new),
                                                   entry["selection"])
                self.assertEqual(canonical, changed)


class NumberRangesTest(unittest.TestCase):
    """Counts are 64-bit signed values and positions 32-bit, in both forms: the maximum is read, one more is not."""

    LONG_MAX = 2 ** 63 - 1
    INT_MAX = 2 ** 31 - 1

    def check(self, name, json_old, json_new, text_old, text_new):
        entry = fixture(name)
        json_document = read(name + ".json")
        text = read(name + ".txt")
        self.assertIn(json_old, json_document)
        self.assertIn(text_old, text)
        return report_schema.check_pair(json_document.replace(json_old, json_new, 1),
                                        text.replace(text_old, text_new, 1), entry["selection"])

    def assert_each_form_rejected(self, name, json_old, json_new, text_old, text_new):
        """The value is rejected in each form alone, so that no disagreement between the forms is needed."""
        entry = fixture(name)
        json_document = read(name + ".json")
        text = read(name + ".txt")
        self.assertIn(json_old, json_document)
        self.assertIn(text_old, text)
        with self.subTest(json_new), self.assertRaises(SchemaError):
            report_schema.check_json(json_document.replace(json_old, json_new, 1), entry["selection"])
        with self.subTest(text_new), self.assertRaises(SchemaError):
            report_schema.check_text(text.replace(text_old, text_new, 1), entry["selection"])

    def test_model_sizes_and_measurements_are_64_bit(self):
        for json_old, text_old, json_form, text_form in (
                ('"states": 14,', "states 14,", '"states": %d,', "states %d,"),
                ('"states": 14\n', "states=14\n", '"states": %d\n', "states=%d\n")):
            self.check("check-holds-only", json_old, json_form % self.LONG_MAX, text_old, text_form % self.LONG_MAX)
            self.assert_each_form_rejected("check-holds-only", json_old, json_form % (self.LONG_MAX + 1), text_old,
                                           text_form % (self.LONG_MAX + 1))

    def test_diagnostic_positions_are_32_bit(self):
        for json_old, text_old, json_form, text_form in (
                ('"line": 4,', ":4:1 ", '"line": %d,', ":%d:1 "),
                ('"column": 1,', ":4:1 ", '"column": %d,', ":4:%d ")):
            self.check("check-feature-refused", json_old, json_form % self.INT_MAX, text_old,
                       text_form % self.INT_MAX)
            self.assert_each_form_rejected("check-feature-refused", json_old, json_form % (self.INT_MAX + 1),
                                           text_old, text_form % (self.INT_MAX + 1))


class RejectedVariantsTest(unittest.TestCase):
    """Each changed copy of a fixture breaks one rule."""

    def assert_json_rejected(self, name, change, selection=None):
        entry = fixture(name)
        report = json.loads(read(name + ".json"))
        change(report)
        with self.assertRaises(SchemaError):
            report_schema.check_json(dump(report), entry["selection"] if selection is None else selection)

    def assert_text_rejected(self, name, old, new, count=1):
        entry = fixture(name)
        document = read(name + ".txt")
        self.assertIn(old, document)
        changed = document.replace(old, new, count)
        with self.assertRaises(SchemaError):
            report_schema.check_text(changed, entry["selection"])

    # P2: completeness

    def test_documents_cut_before_their_end_are_rejected(self):
        for entry in MANIFEST:
            for suffix in (".json", ".txt"):
                document = read(entry["name"] + suffix)
                marker = document.rindex(report_schema.SCHEMA)
                check = report_schema.check_json if suffix == ".json" else report_schema.check_text
                for cut in (document[:marker - 1], document[:marker + len(report_schema.SCHEMA)],
                            document[:-1], document[:len(document) // 2]):
                    with self.subTest(entry["name"] + suffix, length=len(cut)):
                        with self.assertRaises(SchemaError):
                            check(cut, entry["selection"])
                if suffix == ".json":
                    with self.assertRaises(SchemaError):
                        check(document[:document.rindex("}")], entry["selection"])

    def test_status_fields_must_agree(self):
        def interrupted_with_exit(report):
            report["interrupted"] = True
        self.assert_json_rejected("check-holds-only", interrupted_with_exit)

        def exit_without_interrupt(report):
            report["exit"] = None
        self.assert_json_rejected("check-holds-only", exit_without_interrupt)
        self.assert_text_rejected("check-holds-only", "exit=0", "exit=none")

    # P3: nothing the run did not obtain

    def test_null_written_as_a_string_is_rejected(self):
        def string_hash(report):
            report["inputs"][0]["sha256"] = "null"
        self.assert_json_rejected("check-interrupted-at-entry", string_hash)

        def string_model(report):
            report["model"] = "null"
        self.assert_json_rejected("check-limit-time-in-model", string_model)

    def test_fabricated_model_facts_are_rejected(self):
        fabricated = {"name": "D_ex", "kind": "dtg", "states": 0, "edges": 0, "closed": None, "invalidInit": False,
                      "components": []}
        for name in ("check-interrupted-at-entry", "check-unreadable-model", "check-interrupted-while-reading",
                     "check-time-limit-while-reading", "replay-interrupted-before-acceptance"):
            def add_model(report):
                report["model"] = copy.deepcopy(fabricated)
            self.assert_json_rejected(name, add_model)
        # Once the inputs are accepted, a stop before any check leaves the same records whether or not
        # the model was built, so an invented model there is found by comparing with the golden file,
        # not by the checker.
        self.assert_text_rejected("check-unreadable-model", "model:      none (not built)",
                                  'model:      dtg "D_ex", states 0, edges 0')

    def test_acceptance_needs_complete_inputs_without_errors(self):
        error = {"severity": "error", "code": "E-CTP-SYNTAX", "file": None, "line": None, "column": None,
                 "message": "an error"}

        def error_with_verdict(report):
            report["diagnostics"].append(copy.deepcopy(error))
        self.assert_json_rejected("check-holds-only", error_with_verdict)

        def error_with_exit_4(report):
            report["diagnostics"].append(copy.deepcopy(error))
            report["exit"] = 4
        self.assert_json_rejected("check-holds-only", error_with_exit_4)

        def unread_input(report):
            report["inputs"][0]["sha256"] = None
        self.assert_json_rejected("check-holds-only", unread_input)
        self.assert_json_rejected("replay-all-confirmed", unread_input)

        def no_reason_for_rejection(report):
            report["stop"] = None
            report["exit"] = 0
        self.assert_json_rejected("check-time-limit-while-reading", no_reason_for_rejection)

        def accepted_without_model_or_stop(report):
            report["stop"] = None
            report["checks"] = []
        self.assert_json_rejected("check-limit-time-in-model", accepted_without_model_or_stop, [])

    def test_inputs_are_those_of_the_command(self):
        def kinds(*names):
            def change(report):
                report["inputs"] = [{"path": "x." + kind, "kind": kind, "sha256": None} for kind in names]
                report["inputsAccepted"] = False
            return change
        for name, wrong in (("check-unreadable-model", ("ctm",)), ("check-unreadable-model", ("ctp",)),
                            ("check-unreadable-model", ("ctm", "ctp", "ctc")),
                            ("check-unreadable-model", ("tg", "ctm", "ctp")),
                            ("check-unreadable-model", ("ctp", "ctm")),
                            ("check-unreadable-model", ("ctm", "ctp", "ctp")),
                            ("replay-interrupted-before-acceptance", ("ctm", "ctp")),
                            ("replay-interrupted-before-acceptance", ("ctm", "ctc", "ctp"))):
            with self.subTest(wrong):
                self.assert_json_rejected(name, kinds(*wrong))
        self.assert_text_rejected("check-unreadable-model", "CTPHI-REPORT ctphi-report-1 check",
                                  "CTPHI-REPORT ctphi-report-1 replay")

    def test_inputs_are_listed_with_their_paths(self):
        def no_input(report):
            report["inputs"] = []
        self.assert_json_rejected("check-unreadable-model", no_input)

        def empty_path(report):
            report["inputs"][0]["path"] = ""
        self.assert_json_rejected("check-unreadable-model", empty_path)

        def certificate_path_repeated(report):
            report["inputs"][4]["path"] = report["inputs"][3]["path"]
        name = "replay-unselected-check-not-mentioned"
        self.assertEqual(["ctc"] * 3, [item["kind"] for item in json.loads(read(name + ".json"))["inputs"][2:]])
        self.assert_json_rejected(name, certificate_path_repeated)
        self.assert_text_rejected(name, 'input:      "certs/c2.1.ctc"', 'input:      "certs/HOLDS-FAILS.ctc"')

        def model_path_repeated(report):
            report["inputs"][1]["path"] = report["inputs"][0]["path"]
        self.assertEqual(["tg", "tg"], [item["kind"] for item in
                                        json.loads(read("check-network-invalid-init.json"))["inputs"][:2]])
        self.assert_json_rejected("check-network-invalid-init", model_path_repeated)
        self.assert_text_rejected("check-network-invalid-init", 'input:      "net/b.tg"', 'input:      "net/a.tg"')

    def test_malformed_hashes_and_models_are_rejected(self):
        def upper_hash(report):
            report["inputs"][0]["sha256"] = report["inputs"][0]["sha256"].upper()
        self.assert_json_rejected("check-holds-only", upper_hash)

        def network_without_components(report):
            report["model"]["components"] = []
        self.assert_json_rejected("check-network-invalid-init", network_without_components)

        def dtg_with_closedness(report):
            report["model"]["closed"] = True
        self.assert_json_rejected("check-holds-only", dtg_with_closedness)

    # P1 and the record variants

    def test_verdicts_on_unfinished_checks_are_rejected(self):
        def verdict_on_not_evaluated(report):
            report["checks"][0]["status"] = "HOLDS"
        self.assert_json_rejected("check-limit-time-in-model", verdict_on_not_evaluated)

        def clause_on_not_evaluated(report):
            report["checks"][0]["clauses"] = []
        self.assert_json_rejected("check-limit-time-in-model", clause_on_not_evaluated)

        def certificate_on_started(report):
            report["checks"][1]["certificate"] = "c2.1.ctc"
        self.assert_json_rejected("check-time-limit-in-second-check", certificate_on_started)

        def verdict_on_started(report):
            report["checks"][1]["status"] = "FAILS"
        self.assert_json_rejected("check-interrupted-in-second-check", verdict_on_started)

        def limit_without_kind(report):
            report["checks"][1]["limit"] = None
        self.assert_json_rejected("check-time-limit-in-second-check", limit_without_kind)

        self.assert_text_rejected("check-time-limit-in-second-check", "  status:     LIMIT (time), started, no verdict",
                                  "  verdict:    LIMIT")
        self.assert_text_rejected("check-limit-time-in-model", "  status:     LIMIT (time)", "  verdict:    HOLDS")

    # P1: the records after a stop

    def test_no_evaluation_follows_a_stop(self):
        def completed_after_stopped(report):
            checks = report["checks"]
            checks[0], checks[1] = checks[1], checks[0]
            checks[0]["id"], checks[1]["id"] = "c1", "c2"
        self.assert_json_rejected("check-time-limit-in-second-check", completed_after_stopped)
        self.assert_json_rejected("check-interrupted-in-second-check", completed_after_stopped)

        def started_after_not_evaluated(report):
            checks = report["checks"]
            checks[1], checks[2] = checks[2], checks[1]
            checks[1]["id"], checks[2]["id"] = "c2", "c3"
        self.assert_json_rejected("check-time-limit-in-second-check", started_after_not_evaluated)

        def stop_missing(report):
            report["stop"] = None
        for name in ("check-states-limit-between-checks", "check-time-limit-between-checks",
                     "check-limit-states-in-model", "replay-limit-in-model",
                     "check-time-limit-after-last-check", "replay-states-limit-between-replays"):
            self.assert_json_rejected(name, stop_missing)

        def other_stop(report):
            report["stop"] = {"status": "LIMIT", "limit": "memory"}
        self.assert_json_rejected("check-time-limit-in-second-check", other_stop)
        self.assert_json_rejected("check-states-limit-between-checks", other_stop)
        self.assert_text_rejected("check-states-limit-between-checks", "stop:       LIMIT (states)",
                                  "stop:       LIMIT (time)")
        self.assert_text_rejected("check-states-limit-between-checks", "stop:       LIMIT (states)",
                                  "stop:       none")

    def test_a_run_ended_inside_a_check_states_no_stop(self):
        for name, stop in (("check-time-limit-in-second-check", "LIMIT (time)"),
                           ("check-interrupted-in-second-check", "INTERRUPTED")):
            with self.subTest(name):
                report = report_schema.check_json(read(name + ".json"), fixture(name)["selection"])
                self.assertIsNone(report["stop"])
                self.assertEqual(stop.split(" ")[0], report["checks"][1]["status"])
                self.assert_text_rejected(name, "stop:       none", "stop:       " + stop)

        def later_with_other_status(report):
            report["checks"][2].update({"status": "INTERRUPTED", "limit": None})
        self.assert_json_rejected("check-time-limit-in-second-check", later_with_other_status)

    def test_a_time_limit_between_checks_stops_the_run(self):
        name = "check-time-limit-between-checks"
        report = report_schema.check_json(read(name + ".json"), fixture(name)["selection"])
        self.assertEqual({"status": "LIMIT", "limit": "time"}, report["stop"])
        self.assertEqual([("c1", "HOLDS", None), ("c2", "LIMIT", "time"), ("c3", "LIMIT", "time")],
                         [(check["id"], check["status"], check.get("limit")) for check in report["checks"]])
        self.assertEqual(3, report["exit"])

        def other_limit(report):
            for check in report["checks"][1:]:
                check["limit"] = "states"
        self.assert_json_rejected(name, other_limit)

    def test_states_limit_inside_a_check_lets_the_run_go_on(self):
        entry = fixture("check-record-variants")
        report = report_schema.check_json(read("check-record-variants.json"), entry["selection"])
        self.assertIsNone(report["stop"])
        self.assertEqual("memory", report["checks"][4]["limit"])

    def test_no_replay_follows_a_stop(self):
        name = "replay-states-limit-between-replays"
        report = report_schema.check_json(read(name + ".json"), fixture(name)["selection"])
        self.assertEqual({"status": "LIMIT", "limit": "states"}, report["stop"])
        self.assertEqual([("CONFIRMED", None), ("LIMIT", False), ("LIMIT", False)],
                         [(record["outcome"], record.get("started")) for record in report["certificates"]])

        def last_confirmed(report):
            record = report["certificates"][2]
            for member in ("started", "limit"):
                del record[member]
            record["outcome"] = "CONFIRMED"
        self.assert_json_rejected(name, last_confirmed)

        def last_started(report):
            report["certificates"][2]["started"] = True
        self.assert_json_rejected(name, last_started)

        def other_kind(report):
            report["certificates"][2]["limit"] = "time"
        self.assert_json_rejected(name, other_kind)

        entry = fixture("replay-all-confirmed")
        report = json.loads(read("replay-all-confirmed.json"))
        report.update({"stop": {"status": "INTERRUPTED", "limit": None}, "interrupted": True, "exit": None})
        for record in report["certificates"]:
            record.update({"outcome": "INTERRUPTED", "started": False, "limit": None})
        report_schema.check_json(dump(report), entry["selection"])
        for later in (1, 2):
            with self.subTest(later):
                changed = copy.deepcopy(report)
                record = changed["certificates"][later]
                for name in ("started", "limit"):
                    del record[name]
                record["outcome"] = "CONFIRMED"
                with self.assertRaises(SchemaError):
                    report_schema.check_json(dump(changed), entry["selection"])

    # P4: coverage

    def test_coverage_is_exactly_the_selection(self):
        self.assert_json_rejected("check-record-variants", lambda report: report["checks"].pop(2))
        self.assert_json_rejected("check-record-variants", lambda report: report["checks"].append(
            copy.deepcopy(report["checks"][0])))
        self.assert_json_rejected("check-record-variants", lambda report: report["checks"].reverse())
        for name in ("check-interrupted-while-reading", "check-time-limit-while-reading", "check-unknown-check-id"):
            def add_record(report):
                report["checks"].append({"id": "c1", "evaluated": False, "status": "LIMIT", "limit": "time"})
            self.assert_json_rejected(name, add_record)
            self.assert_json_rejected(name, add_record, ["c1"])

    # P5: the same content

    def test_text_and_json_with_different_content_are_rejected(self):
        entry = fixture("check-record-variants")
        json_document = read("check-record-variants.json")
        text = read("check-record-variants.txt")
        for old, new in (("states=14", "states=15"), ('"fails.1.ctc"', '"fails.2.ctc"'),
                         ("lag bound 7", "lag bound 8"), ('job "holds.1" "clauseR', 'job "holds.1" "clauseI')):
            with self.subTest(old):
                self.assertIn(old, text)
                with self.assertRaises(SchemaError):
                    report_schema.check_pair(json_document, text.replace(old, new, 1), entry["selection"])

    # P6: replay reports

    def test_replay_reports_never_state_check_verdicts(self):
        def add_checks(report):
            report["checks"] = []
        self.assert_json_rejected("replay-all-confirmed", add_checks)

        def holds_outcome(report):
            report["certificates"][0]["outcome"] = "HOLDS"
        self.assert_json_rejected("replay-all-confirmed", holds_outcome)

        def fails_outcome(report):
            report["certificates"][1]["outcome"] = "FAILS"
        self.assert_json_rejected("replay-one-rejected", fails_outcome)

        def rejected_without_reason(report):
            del report["certificates"][1]["reason"]
        self.assert_json_rejected("replay-one-rejected", rejected_without_reason)

        def started_without_model(report):
            report["certificates"][0]["started"] = True
        self.assert_json_rejected("replay-limit-in-model", started_without_model)

        self.assert_text_rejected("replay-all-confirmed", "  outcome:    CONFIRMED", "  verdict:    HOLDS")
        self.assert_text_rejected("replay-all-confirmed", "  outcome:    CONFIRMED", "  outcome:    FAILS")

    def test_replay_coverage_is_the_given_certificates(self):
        self.assert_json_rejected("replay-all-confirmed", lambda report: report["certificates"].pop())
        self.assert_json_rejected("replay-unselected-check-not-mentioned", lambda report: None,
                                  fixture("replay-all-confirmed")["selection"])

    def test_accepted_inputs_of_a_replay_have_a_record(self):
        # The selection is empty as well, so that only the rule on the least number refuses the report.
        name = "replay-all-confirmed"

        def no_record(report):
            report["certificates"] = []
        self.assert_json_rejected(name, no_record, [])
        text = read(name + ".txt")
        lines = text.split("\n")
        first = next(i for i, line in enumerate(lines) if line.startswith("CTPHI-REPLAY "))
        last = next(i for i, line in enumerate(lines) if line.startswith("status: "))
        with self.assertRaisesRegex(SchemaError, "at least one record"):
            report_schema.check_text("\n".join(lines[:first] + lines[last:]), [])

        # Inputs that were not accepted have none.
        name = "replay-interrupted-before-acceptance"
        self.assertEqual([], report_schema.check_json(read(name + ".json"), [])["certificates"])

    def test_certificate_records_name_their_inputs(self):
        name = "replay-all-confirmed"
        selection = fixture(name)["selection"]

        def not_an_input(report):
            report["certificates"][0]["file"] = "not-an-input"
        self.assert_json_rejected(name, not_an_input, ["not-an-input"] + selection[1:])

        def other_digest(report):
            report["certificates"][1]["sha256"] = "0" * 64
        self.assert_json_rejected(name, other_digest)

        def input_digest_changed(report):
            report["inputs"][3]["sha256"] = "0" * 64
        self.assert_json_rejected(name, input_digest_changed)

        for member in ("file", "check", "job"):
            def emptied(report, member=member):
                report["certificates"][2][member] = ""
            with self.subTest(member):
                self.assert_json_rejected(name, emptied, selection[:2] + [""] if member == "file" else None)

        def exchanged(report):
            records = report["certificates"]
            records[0], records[1] = records[1], records[0]
        self.assert_json_rejected(name, exchanged, [selection[1], selection[0]] + selection[2:])

        report = json.loads(read(name + ".json"))
        report["inputs"][3]["path"] = report["certificates"][1]["file"] = "certs/c1.1.ctc"
        with self.assertRaises(SchemaError):
            report_schema.check_json(dump(report), ["certs/c1.1.ctc", "certs/c1.1.ctc", selection[2]])

    def test_verdict_words_in_names_are_not_verdicts(self):
        entry = fixture("replay-all-confirmed")
        self.assertIn("HOLDS-FAILS", read("replay-all-confirmed.txt"))
        report_schema.check_pair(read("replay-all-confirmed.json"), read("replay-all-confirmed.txt"),
                                 entry["selection"])

    # P7: every verdict states its basis

    def test_identifiers_must_be_known_allowed_and_marked(self):
        def unknown_basis(report):
            report["checks"][0]["basis"] = ["observer-exact"]
        self.assert_json_rejected("check-holds-only", unknown_basis)

        def caveat_as_basis(report):
            report["checks"][0]["basis"] = ["tg-not-kronos-product"]
        self.assert_json_rejected("check-holds-only", caveat_as_basis)

        def empty_basis(report):
            report["checks"][0]["basis"] = []
        self.assert_json_rejected("check-holds-only", empty_basis)

        def empty_basis_on_unknown_with_clauses(report):
            record = report["checks"][0]
            record["pending"] = [p for p in record["pending"] if p not in record["basis"]]
            record["basis"] = []
        self.assert_json_rejected("check-unknown-for-two-reasons", empty_basis_on_unknown_with_clauses)
        name = "check-distinct-timestamps-unknown"
        record = report_schema.check_json(read(name + ".json"), fixture(name)["selection"])["checks"][0]
        self.assertEqual(([], []), (record["basis"], record["clauses"]))

        def probe_identifier(report):
            report["checks"][0]["basis"] = ["rd-logic-probe"]
        self.assert_json_rejected("check-holds-only", probe_identifier)

        def pending_dropped(report):
            report["checks"][0]["pending"] = []
        self.assert_json_rejected("check-fails-only", pending_dropped)

        self.assert_text_rejected("check-fails-only", "compressed-certificate-checking (pending)",
                                  "compressed-certificate-checking")
        self.assert_text_rejected("check-holds-only", "sd-observer-exact", "sd-observer-exact (pending)")

    def test_evidence_status_follows_the_clauses(self):
        def certified_without_certificate(report):
            report["checks"][0]["certified"] = True
        self.assert_json_rejected("check-fails-and-unknown", certified_without_certificate)

        def not_certified_with_certificate(report):
            report["checks"][0]["certified"] = False
        self.assert_json_rejected("check-fails-only", not_certified_with_certificate)

        def certified_holds(report):
            report["checks"][0]["certified"] = True
        self.assert_json_rejected("check-holds-only", certified_holds)

        def unconfirmed_certificate(report):
            report["checks"][0]["clauses"][0]["checker"] = None
        self.assert_json_rejected("check-fails-only", unconfirmed_certificate)

        def deciding_false_without_certificate(report):
            clause = report["checks"][0]["clauses"][0]
            clause.update({"certificate": None, "checker": None, "evidence": []})
            report["checks"][0]["pending"] = []
            report["checks"][0]["certified"] = False
        self.assert_json_rejected("check-fails-only", deciding_false_without_certificate)

        self.assert_text_rejected("check-fails-only", "  evidence:   certified", "  evidence:   not certified")

    def test_identifiers_caveats_and_jobs_are_not_repeated(self):
        def repeated_basis(report):
            report["checks"][0]["basis"].append(report["checks"][0]["basis"][0])
        self.assert_json_rejected("check-holds-only", repeated_basis)

        def repeated_dense_basis(report):
            dense = report["checks"][0]["dense"]
            dense["basis"].append(dense["basis"][0])
        self.assert_json_rejected("check-network-invalid-init", repeated_dense_basis)

        def repeated_evidence(report):
            evidence = report["checks"][0]["clauses"][0]["evidence"]
            evidence.append(evidence[0])
        self.assert_json_rejected("check-fails-only", repeated_evidence)

        def repeated_caveat(report):
            caveats = report["checks"][0]["caveats"]
            caveats.append(copy.deepcopy(caveats[0]))
        self.assert_json_rejected("check-network-invalid-init", repeated_caveat)
        self.assert_json_rejected("check-time-limit-in-second-check", lambda report: report["checks"][1][
            "caveats"].extend([{"id": "pattern-formal-reading", "events": []}] * 2))

        def repeated_job(report):
            jobs = report["checks"][0]["compiled"]["jobs"]
            jobs.append(copy.deepcopy(jobs[0]))
        self.assert_json_rejected("check-holds-only", repeated_job)

        def repeated_clause(report):
            clauses = report["checks"][0]["clauses"]
            clauses.append(copy.deepcopy(clauses[0]))
        self.assert_json_rejected("check-holds-only", repeated_clause)

    def test_prechecks_come_with_their_caveat(self):
        def caveat_dropped(report):
            report["checks"][0]["caveats"] = []
        self.assert_json_rejected("check-distinct-timestamps-unknown", caveat_dropped)

        def event_missing(report):
            report["checks"][0]["caveats"][0]["events"] = ["f"]
        self.assert_json_rejected("check-distinct-timestamps-unknown", event_missing)

        def events_reordered(report):
            report["checks"][0]["caveats"][0]["events"] = ["f", "e"]
        self.assert_json_rejected("check-distinct-timestamps-unknown", events_reordered)

        def prechecks_dropped(report):
            report["checks"][0]["prechecks"] = []
        self.assert_json_rejected("check-failed-precheck-decided", prechecks_dropped)

        def caveat_without_prechecks(report):
            report["checks"][0]["caveats"] = [{"id": "distinct-event-timestamps-required", "events": ["a"]}]
        self.assert_json_rejected("check-holds-only", caveat_without_prechecks)

        def precheck_on_a_clause_job(report):
            report["checks"][0]["prechecks"][1]["job"] = "s2.2"
        self.assert_json_rejected("check-failed-precheck-decided", precheck_on_a_clause_job)

        def precheck_job_not_compiled(report):
            report["checks"][0]["prechecks"][1]["job"] = "s2.p9"
        self.assert_json_rejected("check-failed-precheck-decided", precheck_job_not_compiled)

        def three_valued_precheck(report):
            report["checks"][0]["prechecks"][0]["result"] = "?"
        self.assert_json_rejected("check-failed-precheck-decided", three_valued_precheck)

        def precheck_on_started(report):
            report["checks"][4]["prechecks"] = []
        self.assert_json_rejected("check-record-variants", precheck_on_started)
        self.assert_text_rejected("check-distinct-timestamps-unknown", '"e" failed "f" passed', '"e" passed "f" passed')
        self.assert_text_rejected("check-distinct-timestamps-unknown", '"e" failed "f" passed', '"e" "f"')

    def test_caveat_events_are_listed_once(self):
        caveat = {"id": "distinct-event-timestamps-required", "events": ["e", "f"]}
        report_schema.check_caveats([caveat])
        with self.assertRaises(SchemaError):
            report_schema.check_caveats([dict(caveat, events=["e", "e"])])

    def test_unknown_states_every_reason_with_exactly_its_subjects(self):
        def reason_dropped(report):
            report["checks"][0]["unknownReason"].pop(0)
        self.assert_json_rejected("check-unknown-for-two-reasons", reason_dropped)

        def reasons_swapped(report):
            reasons = report["checks"][0]["unknownReason"]
            reasons[0], reasons[1] = reasons[1], reasons[0]
        self.assert_json_rejected("check-unknown-for-two-reasons", reasons_swapped)

        def passed_event_named(report):
            report["checks"][0]["unknownReason"][1]["events"] = ["e", "f"]
        self.assert_json_rejected("check-unknown-for-two-reasons", passed_event_named)

        def failed_event_left_out(report):
            report["checks"][0]["prechecks"][1]["result"] = "failed"
        self.assert_json_rejected("check-unknown-for-two-reasons", failed_event_left_out)

        def other_event(report):
            report["checks"][0]["unknownReason"][0]["events"] = ["g"]
        self.assert_json_rejected("check-distinct-timestamps-unknown", other_event)

        def unknown_clause_left_out(report):
            report["checks"][0]["clauses"].append({"job": "s3.1", "value": "?", "decides": False,
                                                   "certificate": None, "checker": None, "evidence": []})
        self.assert_json_rejected("check-unknown-for-two-reasons", unknown_clause_left_out)

        def clause_not_named(report):
            report["checks"][0]["unknownReason"][0]["clauses"] = ["s3.p1"]
        self.assert_json_rejected("check-unknown-for-two-reasons", clause_not_named)

        def sufficient_pair(report):
            report["checks"][0]["compiled"]["pairs"][0]["budgetSufficient"] = True
        self.assert_json_rejected("check-unknown-for-two-reasons", sufficient_pair)

        def unknown_pair(report):
            report["checks"][0]["unknownReason"][0]["pairs"] = [["a", "c"]]
        self.assert_json_rejected("check-unknown-for-two-reasons", unknown_pair)

        def reason_on_decided(report):
            report["checks"][0]["unknownReason"] = [{"reason": "distinct-event-timestamps-required", "events": ["e"]}]
        self.assert_json_rejected("check-failed-precheck-decided", reason_on_decided)

        def decided_made_unknown(report):
            report["checks"][0]["status"] = "UNKNOWN"
            report["checks"][0]["basis"].remove("decided-for-all-unknown-values")
            report["exit"] = 2
        self.assert_json_rejected("check-failed-precheck-decided", decided_made_unknown)
        self.assert_text_rejected("check-unknown-for-two-reasons", '; distinct-event-timestamps-required "e"', "")

    def test_a_failed_precheck_may_leave_the_verdict_decided(self):
        name = "check-failed-precheck-decided"
        report = report_schema.check_json(read(name + ".json"), fixture(name)["selection"])
        record = report["checks"][0]
        self.assertEqual(("HOLDS", None, 0), (record["status"], record["unknownReason"], report["exit"]))
        self.assertEqual(["failed", "passed"], [precheck["result"] for precheck in record["prechecks"]])
        self.assertEqual(["sd-observer-exact", "decided-for-all-unknown-values"], record["basis"],
                         "the replaced member adds only the identifier of a verdict decided over unknown values")
        self.assertEqual(["s2.2"], [clause["job"] for clause in record["clauses"]])
        self.assertIn("s2.1", [job["job"] for job in record["compiled"]["jobs"]])
        description = ("For StrongSync and the zero-jitter members under `reference strict`, distinct occurrences of "
                       "each of their events must have distinct timestamps; the tool checks this first, once per "
                       "event; where the check fails, each member that needs it has an unknown value, and the "
                       "property is unknown unless the rest of it decides the answer. No other check has this "
                       "condition. Parameter: the event.")
        self.assertIn('  caveat:     distinct-event-timestamps-required "e" failed "f" passed: "' + description + '"\n',
                      read(name + ".txt"))
        self.assertEqual(description, report_schema.IDENTIFIERS["distinct-event-timestamps-required"][2])

    def test_checks_with_prechecks_have_no_dense_holds(self):
        def with_precheck(report):
            record = report["checks"][0]
            record["compiled"]["jobs"].insert(0, {"job": "n1.p1", "description": "distinct timestamps of \"a\""})
            record["caveats"].append({"id": "distinct-event-timestamps-required", "events": ["a"]})
            record["prechecks"] = [{"job": "n1.p1", "event": "a", "result": "passed"}]
        self.assert_json_rejected("check-network-invalid-init", with_precheck)

        def closed_network_basis(report):
            report["checks"][0]["basis"].append("dense-closed-network-exact")
        self.assert_json_rejected("check-failed-precheck-decided", closed_network_basis)

        def closed_network_dense_fails(report):
            report["checks"][0]["dense"] = {"status": "FAILS", "text": None, "basis": ["dense-closed-network-exact"]}
        self.assert_json_rejected("check-failed-precheck-decided", closed_network_dense_fails)

    def test_verdicts_decided_over_unknown_values_say_so(self):
        name = "check-decided-with-no-obtained-value"
        record = report_schema.check_json(read(name + ".json"), fixture(name)["selection"])["checks"][0]
        self.assertEqual(("HOLDS", ["decided-for-all-unknown-values"], []),
                         (record["status"], record["basis"], record["clauses"]))
        self.assertIn("  basis:      decided-for-all-unknown-values\n", read(name + ".txt"))
        self.assertIn("  basis:      none\n", read("check-distinct-timestamps-unknown.txt"))

        def dropped(report):
            report["checks"][0]["basis"].remove("decided-for-all-unknown-values")
        self.assert_json_rejected("check-failed-precheck-decided", dropped)
        self.assert_text_rejected("check-failed-precheck-decided", ", decided-for-all-unknown-values\n", "\n")

        def added(report):
            report["checks"][0]["basis"].append("decided-for-all-unknown-values")
        self.assert_json_rejected("check-holds-only", added)
        self.assert_json_rejected("check-unknown-for-two-reasons", added)
        self.assert_json_rejected("check-distinct-timestamps-unknown", added)

        def decided_with_unknown_clause(report):
            report["checks"][1].update({"status": "HOLDS", "unknownReason": None})
            report["exit"] = 1
        self.assert_json_rejected("check-fails-and-unknown", decided_with_unknown_clause)
        report = json.loads(read("check-fails-and-unknown.json"))
        decided_with_unknown_clause(report)
        report["checks"][1]["basis"].append("decided-for-all-unknown-values")
        report_schema.check_json(dump(report), fixture("check-fails-and-unknown")["selection"])

    def test_mandatory_caveats_and_basis_are_required(self):
        def drop_tg_caveat(report):
            report["checks"][0]["caveats"].pop(0)
        self.assert_json_rejected("check-network-invalid-init", drop_tg_caveat)

        def drop_invalid_init_basis(report):
            report["checks"][0]["basis"].remove("invalid-initialisation-convention")
        self.assert_json_rejected("check-network-invalid-init", drop_invalid_init_basis)

        def drop_pattern_caveat(report):
            report["checks"][0]["caveats"] = []
        self.assert_json_rejected("check-pattern-caveat", drop_pattern_caveat)

        self.assert_text_rejected("check-pattern-caveat", "Pattern is decided", "Pattern is checked")

    def test_unknown_states_its_reason(self):
        def no_reason(report):
            report["checks"][1]["unknownReason"] = None
        self.assert_json_rejected("check-fails-and-unknown", no_reason)

        def reason_on_holds(report):
            report["checks"][0]["unknownReason"] = [{"reason": "budget", "pairs": [["a", "b"]], "clauses": ["c1.1"]}]
        self.assert_json_rejected("check-holds-only", reason_on_holds)

    # Exit codes and encoding

    def test_exit_codes_follow_the_records(self):
        for name, wrong in (("check-holds-only", 1), ("check-holds-only", 3), ("check-fails-only", 0),
                            ("check-fails-and-unknown", 1), ("check-record-variants", 2),
                            ("check-unreadable-model", 3), ("check-unreadable-model", 6),
                            ("check-unknown-check-id", 6), ("check-feature-refused", 4),
                            ("check-time-limit-while-reading", 4), ("check-time-limit-after-last-check", 0),
                            ("check-states-limit-between-checks", 0), ("replay-one-rejected", 0),
                            ("replay-all-confirmed", 1), ("replay-limit-in-model", 1)):
            def change(report, wrong=wrong):
                report["exit"] = wrong
            self.assert_json_rejected(name, change)

    def test_feature_code_decides_between_4_and_6(self):
        def feature_code_on_unreadable(report):
            report["diagnostics"][0]["code"] = "E-FEATURE-UNAVAILABLE"
        self.assert_json_rejected("check-unreadable-model", feature_code_on_unreadable)

        def other_code_on_feature(report):
            report["diagnostics"][0]["code"] = "E-IO-READ"
        self.assert_json_rejected("check-feature-refused", other_code_on_feature)

    def test_every_line_is_read_to_its_end(self):
        self.assert_text_rejected("check-holds-only", "  caveats:    none\n", "  caveats:    none trailing\n")
        self.assert_text_rejected("check-holds-only", "stop:       none\n", "stop:       none trailing\n")

    def test_raw_non_ascii_and_control_characters_are_rejected(self):
        document = read("check-escaped-text.json")
        entry = fixture("check-escaped-text")
        for old, new in (("\\u00e9", "é"), ("\\u0007", "\u0007")):
            with self.subTest(old):
                with self.assertRaises(SchemaError):
                    report_schema.check_json(document.replace(old, new, 1), entry["selection"])
        text = read("check-escaped-text.txt")
        with self.assertRaises(SchemaError):
            report_schema.check_text(text.replace("\\u00e9", "é", 1), entry["selection"])

    def test_duplicate_members_are_rejected(self):
        document = read("check-holds-only.json")
        changed = re.sub(r'("command": "check",\n)', r'\1  "command": "check",\n', document, count=1)
        with self.assertRaises(SchemaError):
            report_schema.check_json(changed, ["c1"])


def shape(record):
    """The kind of a record: a verdict with its reasons and whether a precheck failed, or a started one."""
    if record["evaluated"] and record["complete"]:
        reasons = tuple(reason["reason"] for reason in record["unknownReason"] or [])
        return record["status"], reasons, any(p["result"] == "failed" for p in record["prechecks"])
    if record["evaluated"] and record["limit"] != "states" and record["limit"] != "memory":
        return "started", record["limit"]
    return "other", None


@unittest.skipUnless(testkit.available(), "the Java adapter is run by './gradlew diffTest' only")
class GeneratedReportsTest(unittest.TestCase):
    """Reports that the Java writers produce from random valid report models pass the checker."""

    def test_random_reports_pass_in_both_forms_with_the_same_content(self):
        kinds = set()
        records = set()
        for seed in range(4):
            for number, line in enumerate(testkit.run("reports", "%d 250\n" % seed)):
                entry = json.loads(line)
                with self.subTest(seed=seed, report=number):
                    report = report_schema.check_pair(entry["json"], entry["text"], entry["selection"])
                    kinds.add((report["command"], report["inputsAccepted"], report["model"] is not None,
                               report["stop"] is not None, report["interrupted"]))
                    for record in report.get("checks", []):
                        records.add(shape(record))
        # Prechecks, several reasons and runs ended inside a check all occur.
        for wanted in (("UNKNOWN", ("budget",), False), ("UNKNOWN", ("distinct-event-timestamps-required",), True),
                       ("UNKNOWN", ("budget", "distinct-event-timestamps-required"), True), ("HOLDS", (), True),
                       ("FAILS", (), True), ("started", "time"), ("started", None)):
            self.assertIn(wanted, records)
        # Every combination of command, acceptance, model, stop and interrupt that a report can have
        # occurs: 2 for not accepted (no model) times 2 stops times 2 flags, plus 2 for accepted with no
        # model (always stopped) times 2 flags, plus 2 stops times 2 flags with a model; for each command.
        self.assertEqual(2 * (4 + 2 + 4), len(kinds))

    def test_the_adapter_refuses_malformed_requests(self):
        self.assertEqual(1, testkit.run_raw("reports", "1\n").returncode)
        self.assertEqual(1, testkit.run_raw("reports", "1 2 3\n").returncode)


if __name__ == "__main__":
    unittest.main()
