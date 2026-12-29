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

"""Checker of the report schema ctphi-report-1, written from docs/schema/ctphi-report-1.md.

Both forms of a report are read into one canonical content, a dict shaped like the JSON form,
and checked against the rules of the schema document. The identifiers, their pending marks,
places and descriptions are read from the table in section 7 of that document.

Entry points: check_json, check_text and check_pair. Each raises SchemaError on the first
broken rule and returns the canonical content otherwise.
"""

import json
import os
import re

SCHEMA = "ctphi-report-1"
DOCUMENT = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))),
                        "docs", "schema", "ctphi-report-1.md")

HEX64 = re.compile(r"[0-9a-f]{64}\Z")
CODE = re.compile(r"[EW](-[A-Z0-9]+)+\Z")
DIGITS = re.compile(r"(0|[1-9][0-9]*)\Z")
STAT_NAME = re.compile(r"[a-z][A-Za-z0-9]*\Z")
INPUT_KINDS = ("tg", "ctm", "ctp", "ctc")
MODEL_KINDS = ("dtg", "network", "rdtg")
SEMANTICS = {"integer": "integer", "tick": "tick (raw clauseS on network)",
             "identity": "identity names", "raw": "raw names"}
LIMITS = ("states", "memory", "time")
EXIT_CODES = (0, 1, 2, 3, 4, 6)
FEATURE_UNAVAILABLE = "E-FEATURE-UNAVAILABLE"
DISTINCT_TIMESTAMPS = "distinct-event-timestamps-required"

TOP_CHECK = ["schema", "tool", "command", "inputs", "diagnostics", "inputsAccepted", "model", "stop",
             "checks", "interrupted", "exit", "end"]
TOP_REPLAY = TOP_CHECK[:8] + ["certificates"] + TOP_CHECK[9:]
COMPLETED = ["id", "evaluated", "complete", "status", "semantics", "property", "compiled", "dense",
             "unknownReason", "limit", "basis", "pending", "caveats", "prechecks", "clauses", "certified", "stats"]
STARTED = ["id", "evaluated", "complete", "status", "limit", "semantics", "caveats", "stats"]
NOT_EVALUATED = ["id", "evaluated", "status", "limit"]


class SchemaError(Exception):
    """A report breaks a rule of the schema."""


def require(condition, message):
    if not condition:
        raise SchemaError(message)


# ---------------------------------------------------------------------------------------- identifiers

def read_identifiers(path=DOCUMENT):
    """Returns {identifier: (pending, places, description)} from section 7 of the schema document."""
    with open(path, encoding="utf-8") as stream:
        text = stream.read()
    section = text[text.index("## 7. Identifiers"):text.index("## 8. Vocabulary")]
    table = {}
    for line in section.splitlines():
        match = re.match(r"\| `([a-z0-9-]+)` \| (yes|no) \| ([a-z ,]+) \| (.*) \|\Z", line)
        if match:
            places = set() if match.group(3) == "none" else {p.strip() for p in match.group(3).split(",")}
            table[match.group(1)] = (match.group(2) == "yes", places, match.group(4))
    require(table, "the schema document lists no identifier")
    return table


IDENTIFIERS = read_identifiers()


def check_identifiers(values, place, what):
    require(isinstance(values, list), what + " is a list")
    for value in values:
        require(isinstance(value, str) and value in IDENTIFIERS, what + ": unknown identifier " + repr(value))
        require(place in IDENTIFIERS[value][1], what + ": " + value + " is not allowed as " + place)
    require(len(set(values)) == len(values), what + " repeats an identifier")


def pending_of(record):
    pending = []
    stated = list(record["basis"]) + list(record["dense"]["basis"])
    for clause in record["clauses"]:
        stated.extend(clause["evidence"])
    for identifier in stated:
        if IDENTIFIERS[identifier][0] and identifier not in pending:
            pending.append(identifier)
    return pending


# ---------------------------------------------------------------------------------------- JSON form

def is_bool(value):
    return value is True or value is False


LONG_MAX = 2 ** 63 - 1
INT_MAX = 2 ** 31 - 1


def is_count(value, maximum=LONG_MAX):
    """A non-negative integer of at most maximum: counts are 64-bit signed values, positions 32-bit."""
    return isinstance(value, int) and not is_bool(value) and 0 <= value <= maximum


def is_string_list(value):
    return isinstance(value, list) and all(isinstance(element, str) for element in value)


def keys(obj, expected, what):
    require(isinstance(obj, dict), what + " is an object")
    require(list(obj) == expected, what + " has the members " + ", ".join(expected) + " in order, not "
            + ", ".join(obj))


def ordered_pairs(pairs):
    names = [name for name, _ in pairs]
    if len(set(names)) != len(names):
        raise SchemaError("an object repeats a member")
    return dict(pairs)


def reject_constant(name):
    raise SchemaError("not a JSON number: " + name)


def parse_json(document):
    """Parses the JSON form strictly: ASCII only, one document, no duplicate member."""
    require(isinstance(document, str), "the document is text")
    require(all(" " <= c <= "~" or c == "\n" for c in document), "the document is printable ASCII")
    require(document.endswith("}\n"), "the document ends with its closing brace and a line feed")
    try:
        return json.loads(document, object_pairs_hook=ordered_pairs, parse_constant=reject_constant)
    except json.JSONDecodeError as error:
        raise SchemaError("not one JSON document: " + str(error)) from None


def check_json(document, selection):
    """Checks the JSON form and returns its content."""
    report = parse_json(document)
    check_content(report, selection)
    return report


def check_content(report, selection):
    require(isinstance(report, dict), "a report is an object")
    command = report.get("command")
    require(command in ("check", "replay"), "command is check or replay")
    keys(report, TOP_CHECK if command == "check" else TOP_REPLAY, "the report")
    require(report["schema"] == SCHEMA and report["end"] == SCHEMA, "schema and end are " + SCHEMA)
    keys(report["tool"], ["name", "version"], "tool")
    require(report["tool"]["name"] == "ctphi" and isinstance(report["tool"]["version"], str), "tool")
    check_inputs(report["inputs"], command)
    check_diagnostics(report["diagnostics"])
    accepted = report["inputsAccepted"]
    require(is_bool(accepted), "inputsAccepted is true or false")
    model = report["model"]
    check_model(model)
    stop = report["stop"]
    check_stop(stop)
    errors = any(item["severity"] == "error" for item in report["diagnostics"])
    if accepted:
        require(not errors, "accepted inputs have no error diagnostic")
        require(all(item["sha256"] is not None for item in report["inputs"]),
                "accepted inputs were read completely and have digests")
        require(model is not None or stop is not None, "a run with accepted inputs and no model was stopped")
    else:
        require(model is None, "no model while the inputs are not accepted")
        require(errors or stop is not None, "inputs that are not accepted have an error diagnostic or a stop")
    if command == "check":
        records = report["checks"]
        require(isinstance(records, list), "checks is a list")
        for record in records:
            check_record(record, report)
        ids = [record["id"] for record in records]
        require(len(set(ids)) == len(ids), "a check appears once")
        expected = list(selection) if accepted else []
        require(ids == expected, "the check records are " + repr(expected) + ", not " + repr(ids))
    else:
        records = report["certificates"]
        require(isinstance(records, list), "certificates is a list")
        for record in records:
            check_certificate(record, model)
        require(records or not accepted, "a replay report with accepted inputs has at least one record")
        files = [record["file"] for record in records]
        expected = list(selection) if accepted else []
        require(files == expected, "the certificate records are " + repr(expected) + ", not " + repr(files))
        certificate_inputs = [item for item in report["inputs"] if item["kind"] == "ctc"]
        at = 0
        for record in records:
            while at < len(certificate_inputs) and (certificate_inputs[at]["path"], certificate_inputs[at]["sha256"]) \
                    != (record["file"], record["sha256"]):
                at += 1
            require(at < len(certificate_inputs), "the certificate records name certificate inputs with their "
                    "digests, each input at most once, in command-line order")
            at += 1
    check_sequence(records, command, stop)
    check_status(report)


def check_stop(stop):
    if stop is None:
        return
    keys(stop, ["status", "limit"], "the stop")
    check_operational(stop)


def check_sequence(records, command, stop):
    """How the running phase ended, along the records.

    A limit or interrupt outside every evaluation is the stop; a time limit or an interrupt inside
    one ends the run there, with no stop. After either ending only records that did not start
    follow, and they state that ending's status and limit. A states or memory limit inside an
    evaluation lets the run go on.
    """
    ending = stop
    over = False
    for record in records:
        if command == "check":
            status, limit = record["status"], record.get("limit")
            unstarted = record["evaluated"] is False
            unfinished = unstarted or record["complete"] is False
        else:
            status, limit = record["outcome"], record.get("limit")
            unstarted = record.get("started") is False
            unfinished = status in ("LIMIT", "INTERRUPTED")
        if unstarted:
            require(ending == {"status": status, "limit": limit},
                    "a record that did not start states how the run ended, not " + repr([status, limit]))
            over = True
            continue
        require(not over, "after the run ended no evaluation starts")
        if unfinished and not (status == "LIMIT" and limit in ("states", "memory")):
            require(stop is None, "a run that ended inside an evaluation states no stop")
            ending = {"status": status, "limit": limit}
            over = True


def check_inputs(inputs, command):
    require(isinstance(inputs, list) and inputs, "inputs is a non-empty list")
    for item in inputs:
        keys(item, ["path", "kind", "sha256"], "an input")
        require(isinstance(item["path"], str) and item["path"], "an input path is a non-empty string")
        require(item["kind"] in INPUT_KINDS, "an input kind is one of " + ", ".join(INPUT_KINDS))
        digest = item["sha256"]
        require(digest is None or (isinstance(digest, str) and HEX64.match(digest)),
                "sha256 is 64 lower-case hex digits or null, not " + repr(digest))
    kinds = [item["kind"] for item in inputs]
    models = 0
    while models < len(kinds) and kinds[models] in ("tg", "ctm"):
        models += 1
    require(models > 0 and len(set(kinds[:models])) == 1, "the inputs begin with model files, all tg or all ctm")
    rest = kinds[models:]
    if command == "check":
        require(rest == ["ctp"], "a check report's inputs end with one property file")
    else:
        require(len(rest) >= 2 and rest[0] == "ctp" and all(kind == "ctc" for kind in rest[1:]),
                "a replay report's inputs end with one property file, then certificates")
    paths = [item["path"] for item in inputs]
    require(len(set(paths)) == len(paths), "the inputs have distinct paths")


def check_diagnostics(diagnostics):
    require(isinstance(diagnostics, list), "diagnostics is a list")
    for item in diagnostics:
        keys(item, ["severity", "code", "file", "line", "column", "message"], "a diagnostic")
        require(item["severity"] in ("error", "warning"), "a severity is error or warning")
        require(isinstance(item["code"], str) and CODE.match(item["code"]), "a diagnostic code")
        require(item["file"] is None or isinstance(item["file"], str), "a diagnostic file")
        for name in ("line", "column"):
            value = item[name]
            require(value is None or (is_count(value, INT_MAX) and value >= 1),
                    "a diagnostic " + name + " counts from 1 to " + str(INT_MAX))
        require(item["column"] is None or item["line"] is not None, "a column is given only with a line")
        require(item["line"] is None or item["file"] is not None, "a line is given only with a file")
        require(isinstance(item["message"], str), "a diagnostic message")


def check_model(model):
    if model is None:
        return
    keys(model, ["name", "kind", "states", "edges", "closed", "invalidInit", "components"], "the model")
    require(isinstance(model["name"], str), "the model name")
    require(model["kind"] in MODEL_KINDS, "the model kind")
    require(is_count(model["states"]) and is_count(model["edges"]), "model sizes are counts")
    network = model["kind"] == "network"
    require(is_bool(model["closed"]) if network else model["closed"] is None,
            "closed is true or false for a network and null otherwise")
    require(is_bool(model["invalidInit"]), "invalidInit is true or false")
    require(is_string_list(model["components"]) and bool(model["components"]) == network,
            "components are listed for a network, and only for one")


def check_caveats(caveats):
    require(isinstance(caveats, list), "caveats is a list")
    for caveat in caveats:
        keys(caveat, ["id", "events"], "a caveat")
        check_identifiers([caveat["id"]], "caveat", "a caveat")
        require(is_string_list(caveat["events"]) and len(set(caveat["events"])) == len(caveat["events"]),
                "caveat events are strings, each once")
        require(bool(caveat["events"]) == (caveat["id"] == "distinct-event-timestamps-required"),
                "only distinct-event-timestamps-required has events, and it has some")
    ids = [caveat["id"] for caveat in caveats]
    require(len(set(ids)) == len(ids), "a caveat is listed once")


def check_stats(stats):
    require(isinstance(stats, dict), "stats is an object")
    for name, value in stats.items():
        require(STAT_NAME.match(name) and is_count(value), "a measurement " + repr(name))


def check_operational(record):
    require(record["status"] in ("LIMIT", "INTERRUPTED"), "an operational status is LIMIT or INTERRUPTED")
    if record["status"] == "LIMIT":
        require(record["limit"] in LIMITS, "a LIMIT states its kind")
    else:
        require(record["limit"] is None, "an INTERRUPTED record has no limit kind")


def check_record(record, report):
    require(isinstance(record, dict) and isinstance(record.get("id"), str), "a check record has an id")
    model = report["model"]
    tg = any(item["kind"] == "tg" for item in report["inputs"])
    if record.get("evaluated") is False:
        keys(record, NOT_EVALUATED, "a not-evaluated record")
        check_operational(record)
        return
    require(record.get("evaluated") is True, "evaluated is true or false")
    require(model is not None, "without a model no check is evaluated")
    if record.get("complete") is False:
        keys(record, STARTED, "a started record")
        check_operational(record)
        require(record["semantics"] in SEMANTICS, "semantics")
        check_caveats(record["caveats"])
        check_stats(record["stats"])
        require(not tg or "tg-not-kronos-product" in [c["id"] for c in record["caveats"]],
                "a check on .tg input states the caveat tg-not-kronos-product")
        return
    keys(record, COMPLETED, "a completed record")
    require(record["complete"] is True, "complete is true or false")
    require(record["status"] in ("HOLDS", "FAILS", "UNKNOWN"), "a verdict is HOLDS, FAILS or UNKNOWN")
    require(record["semantics"] in SEMANTICS, "semantics")
    require(isinstance(record["property"], str), "property")
    jobs = check_compiled(record["compiled"])
    check_dense(record["dense"])
    require(record["limit"] is None, "a completed record has no limit")
    check_identifiers(record["basis"], "basis", "basis")
    require(record["basis"] or (record["status"] == "UNKNOWN" and not record["clauses"]),
            "a verdict states its basis, unless it is UNKNOWN with no obtained value")
    check_caveats(record["caveats"])
    caveat_ids = [caveat["id"] for caveat in record["caveats"]]
    events = check_prechecks(record, jobs)
    require(not events or (record["dense"]["status"] != "HOLDS"
                           and "dense-closed-network-exact" not in record["basis"] + record["dense"]["basis"]),
            "a check with prechecks has no dense HOLDS and no basis dense-closed-network-exact")
    require(isinstance(record["clauses"], list), "clauses is a list")
    deciding_false = False
    clause_jobs = []
    for clause in record["clauses"]:
        keys(clause, ["job", "value", "decides", "certificate", "checker", "evidence"], "a clause")
        require(clause["job"] in jobs, "a clause names a compiled job")
        require(clause["job"] not in clause_jobs, "two clauses name the same job")
        require(clause["job"] not in [precheck["job"] for precheck in record["prechecks"]],
                "a clause and a precheck name the same job")
        clause_jobs.append(clause["job"])
        require(clause["value"] in ("true", "false", "?"), "a clause value is true, false or ?")
        require(is_bool(clause["decides"]), "decides is true or false")
        certificate = clause["certificate"]
        require(certificate is None or isinstance(certificate, str), "a certificate is a file name")
        require(certificate is None or clause["value"] == "false", "only a false clause has a certificate")
        require(certificate is not None or not (clause["decides"] and clause["value"] == "false"),
                "a false clause that decides the verdict has a certificate")
        require(clause["checker"] == ("CONFIRMED" if certificate is not None else None),
                "checker is CONFIRMED exactly for a certificate")
        check_identifiers(clause["evidence"], "evidence", "evidence")
        require(bool(clause["evidence"]) == (certificate is not None), "evidence comes with a certificate")
        deciding_false = deciding_false or (clause["decides"] and clause["value"] == "false")
    check_reasons(record, clause_jobs, events)
    require(record["pending"] == pending_of(record), "pending is " + repr(pending_of(record)))
    certified = None if record["status"] != "FAILS" else deciding_false
    require(record["certified"] is certified, "certified is " + repr(certified))
    check_stats(record["stats"])
    require(not tg or "tg-not-kronos-product" in caveat_ids,
            "a check on .tg input states the caveat tg-not-kronos-product")
    require("pattern-formal-reading" not in record["basis"] or "pattern-formal-reading" in caveat_ids,
            "a verdict that rests on pattern-formal-reading states it as a caveat")
    require(not model["invalidInit"] or "invalid-initialisation-convention" in record["basis"],
            "a verdict on a model without a valid initial state rests on invalid-initialisation-convention")


def check_prechecks(record, jobs):
    """Each precheck names its own compiled job and its own event; the caveat lists exactly the events."""
    prechecks = record["prechecks"]
    require(isinstance(prechecks, list), "prechecks is a list")
    seen_jobs, events = [], []
    for precheck in prechecks:
        keys(precheck, ["job", "event", "result"], "a precheck")
        require(precheck["job"] in jobs and precheck["job"] not in seen_jobs, "a precheck names its own compiled job")
        require(isinstance(precheck["event"], str) and precheck["event"] not in events,
                "a precheck is about an event no other precheck is about")
        require(precheck["result"] in ("passed", "failed"), "a precheck passed or failed")
        seen_jobs.append(precheck["job"])
        events.append(precheck["event"])
    stated = [caveat["events"] for caveat in record["caveats"] if caveat["id"] == DISTINCT_TIMESTAMPS]
    require(stated == ([events] if events else []),
            "the caveat " + DISTINCT_TIMESTAMPS + " is stated exactly with prechecks, listing their events")
    return events


def check_reasons(record, clause_jobs, events):
    """The reasons of an UNKNOWN: budget first, with exactly the clauses of value ?; then the failed events."""
    reasons = record["unknownReason"]
    unknown = [clause["job"] for clause in record["clauses"] if clause["value"] == "?"]
    failed = [precheck["event"] for precheck in record["prechecks"] if precheck["result"] == "failed"]
    decided_over_unknown = record["status"] != "UNKNOWN" and bool(unknown or failed)
    require(("decided-for-all-unknown-values" in record["basis"]) == decided_over_unknown,
            "a decided verdict with a clause of value ? or a failed precheck rests on decided-for-all-unknown-values,"
            " and no other verdict does")
    if record["status"] != "UNKNOWN":
        require(reasons is None, "only an UNKNOWN verdict has reasons")
        return
    require(isinstance(reasons, list) and reasons, "an UNKNOWN verdict states its reasons")
    expected = []
    if unknown:
        expected.append("budget")
    if failed:
        expected.append(DISTINCT_TIMESTAMPS)
    require([reason.get("reason") if isinstance(reason, dict) else None for reason in reasons] == expected,
            "the reasons are " + repr(expected))
    for reason in reasons:
        if reason["reason"] == "budget":
            keys(reason, ["reason", "pairs", "clauses"], "a budget reason")
            too_small = [pair["events"] for pair in record["compiled"]["pairs"] if pair["budgetSufficient"] is False]
            pairs = reason["pairs"]
            require(isinstance(pairs, list) and pairs
                    and all(is_string_list(pair) and pair in too_small for pair in pairs)
                    and len({tuple(pair) for pair in pairs}) == len(pairs),
                    "a budget reason names compiled pairs whose budget was not sufficient, each once")
            require(reason["clauses"] == unknown, "a budget reason names exactly the clauses of value ?")
        else:
            keys(reason, ["reason", "events"], "a distinct-timestamps reason")
            require(reason["events"] == failed, "a distinct-timestamps reason names exactly the failed events")


def check_compiled(compiled):
    keys(compiled, ["jobs", "pairs"], "compiled")
    require(isinstance(compiled["jobs"], list), "compiled jobs")
    jobs = []
    for job in compiled["jobs"]:
        keys(job, ["job", "description"], "a compiled job")
        require(isinstance(job["job"], str) and isinstance(job["description"], str), "a compiled job")
        require(job["job"] not in jobs, "a compiled job id appears once")
        jobs.append(job["job"])
    require(isinstance(compiled["pairs"], list), "compiled pairs")
    for pair in compiled["pairs"]:
        keys(pair, ["events", "lagBound", "budget", "budgetSufficient"], "a compiled pair")
        require(is_string_list(pair["events"]) and len(pair["events"]) == 2, "a pair has two events")
        bound = pair["lagBound"]
        require(isinstance(bound, str) and (bound == "infinite" or DIGITS.match(bound)),
                "a lag bound is a string of digits or infinite")
        budget = pair["budget"]
        require(budget is None or (isinstance(budget, str) and DIGITS.match(budget)),
                "a budget is a string of digits or null")
        require(pair["budgetSufficient"] is None if budget is None else is_bool(pair["budgetSufficient"]),
                "budgetSufficient is null exactly without a budget")
    return jobs


def check_dense(dense):
    keys(dense, ["status", "text", "basis"], "dense")
    status = dense["status"]
    require(status in ("HOLDS", "FAILS", "NONE", "NOT_REQUESTED"), "a dense status")
    require(isinstance(dense["text"], str) if status == "NONE" else dense["text"] is None,
            "a dense text is given exactly when there is no dense verdict")
    check_identifiers(dense["basis"], "dense basis", "dense basis")
    require(bool(dense["basis"]) == (status in ("HOLDS", "FAILS")), "a dense verdict states its basis")


def check_certificate(record, model):
    require(isinstance(record, dict), "a certificate record is an object")
    outcome = record.get("outcome")
    base = ["file", "sha256", "check", "job", "outcome"]
    if outcome == "CONFIRMED":
        keys(record, base, "a confirmed certificate")
    elif outcome == "REJECTED":
        keys(record, base + ["reason"], "a rejected certificate")
        require(isinstance(record["reason"], str), "a rejection states its reason")
    else:
        require(outcome in ("LIMIT", "INTERRUPTED"),
                "an outcome is CONFIRMED, REJECTED, LIMIT or INTERRUPTED, not " + repr(outcome))
        keys(record, base + ["started", "limit"], "an operational certificate")
        require(is_bool(record["started"]), "started is true or false")
        check_operational({"status": outcome, "limit": record["limit"]})
        require(model is not None or record["started"] is False, "without a model no replay starts")
    for name in ("file", "check", "job"):
        require(isinstance(record[name], str) and record[name], "a certificate " + name + " is a non-empty string")
    require(isinstance(record["sha256"], str) and HEX64.match(record["sha256"]), "a certificate digest")
    require(model is not None or outcome in ("LIMIT", "INTERRUPTED"), "without a model no certificate is replayed")


def check_status(report):
    interrupted = report["interrupted"]
    exit_code = report["exit"]
    require(is_bool(interrupted), "interrupted is true or false")
    records = report["checks"] if report["command"] == "check" else report["certificates"]
    operational = [record.get("status", record.get("outcome")) for record in records]
    if report["stop"] is not None:
        operational.append(report["stop"]["status"])
    require(interrupted or "INTERRUPTED" not in operational, "an interrupt comes with interrupted: true")
    if interrupted:
        require(exit_code is None, "an interrupted report has no exit code")
        return
    require(is_count(exit_code) and exit_code in EXIT_CODES, "exit is a code of the schema, or null")
    expected = 0
    for item in report["diagnostics"]:
        if item["severity"] == "error":
            expected = max(expected, 6 if item["code"] == FEATURE_UNAVAILABLE else 4)
    if report["stop"] is not None and report["stop"]["status"] == "LIMIT":
        expected = max(expected, 3)
    for record in records:
        if report["command"] == "replay":
            code = {"CONFIRMED": 0, "REJECTED": 1, "LIMIT": 3, "INTERRUPTED": 0}[record["outcome"]]
        elif record["status"] in ("LIMIT", "INTERRUPTED"):
            code = 3 if record["status"] == "LIMIT" else 0
        else:
            code = {"HOLDS": 0, "FAILS": 1, "UNKNOWN": 2}[record["status"]]
            if record["dense"]["status"] == "NONE":
                code = max(code, 2)
        expected = max(expected, code)
    require(exit_code == expected, "exit is " + str(expected))


# ---------------------------------------------------------------------------------------- text form

class Line:
    """A cursor over one line of the text form."""

    def __init__(self, text, number):
        self.text = text
        self.at = 0
        self.number = number

    def fail(self, what):
        raise SchemaError("line " + str(self.number) + ": expected " + what + ": " + repr(self.text))

    def literal(self, prefix):
        if not self.text.startswith(prefix, self.at):
            self.fail(repr(prefix))
        self.at += len(prefix)

    def peek(self, prefix):
        return self.text.startswith(prefix, self.at)

    def take(self, prefix):
        if self.peek(prefix):
            self.at += len(prefix)
            return True
        return False

    def word(self, pattern):
        match = re.compile(pattern).match(self.text, self.at)
        if not match:
            self.fail(pattern)
        self.at = match.end()
        return match.group(0)

    def string(self):
        """Reads a JSON string literal."""
        if not self.peek('"'):
            self.fail("a string literal")
        end = self.at + 1
        while end < len(self.text) and self.text[end] != '"':
            end += 2 if self.text[end] == "\\" else 1
        if end >= len(self.text):
            self.fail("the end of a string literal")
        try:
            value = json.loads(self.text[self.at:end + 1])
        except json.JSONDecodeError:
            self.fail("a valid string literal")
        self.at = end + 1
        return value

    def strings(self):
        """Reads one or more literals separated by single spaces."""
        values = [self.string()]
        while self.peek(' "'):
            self.at += 1
            values.append(self.string())
        return values

    def rest(self):
        value = self.text[self.at:]
        self.at = len(self.text)
        return value

    def end(self):
        if self.at != len(self.text):
            self.fail("the end of the line")


class Lines:
    def __init__(self, document):
        require(all(" " <= c <= "~" or c == "\n" for c in document), "the document is printable ASCII")
        require(document.endswith("\n"), "the document ends with a line feed")
        self.lines = document[:-1].split("\n")
        self.index = 0

    def peek(self, prefix):
        return self.index < len(self.lines) and self.lines[self.index].startswith(prefix)

    def next(self):
        require(self.index < len(self.lines), "the document ends early")
        line = Line(self.lines[self.index], self.index + 1)
        self.index += 1
        return line


def identifier_list(line, place):
    """Reads 'none' or identifiers with their pending marks; checks the marks."""
    if line.take("none"):
        return []
    values = []
    while True:
        identifier = line.word(r"[a-z0-9-]+")
        require(identifier in IDENTIFIERS, "unknown identifier " + identifier)
        marked = line.take(" (pending)")
        require(marked == IDENTIFIERS[identifier][0], identifier + " is marked (pending) exactly when pending")
        values.append(identifier)
        if not line.take(", "):
            return values


def caveat_lines(lines):
    """Returns the caveats and, for each event of a caveat, the precheck result written after it, if any."""
    if lines.peek("  caveats:    none"):
        line = lines.next()
        line.literal("  caveats:    none")
        line.end()
        return [], []
    caveats, results = [], []
    while lines.peek("  caveat:     "):
        line = lines.next()
        line.literal("  caveat:     ")
        identifier = line.word(r"[a-z0-9-]+")
        require(identifier in IDENTIFIERS, "unknown caveat " + identifier)
        events = []
        while line.take(" "):
            events.append(line.string())
            if line.take(" passed"):
                results.append("passed")
            elif line.take(" failed"):
                results.append("failed")
        line.literal(": ")
        require(line.string() == IDENTIFIERS[identifier][2], "the caveat states its description")
        line.end()
        caveats.append({"id": identifier, "events": events})
    require(caveats, "a check states its caveats, or none")
    return caveats, results


def stats_line(lines):
    line = lines.next()
    line.literal("  stats:      ")
    stats = {}
    if line.text[line.at:] == "none":
        line.take("none")
        return stats
    while True:
        name = line.word(r"[a-z][A-Za-z0-9]*")
        line.literal("=")
        require(name not in stats, "a measurement is stated once")
        stats[name] = int(line.word(r"0|[1-9][0-9]*"))
        if not line.take(", "):
            line.end()
            return stats


def status_text(line):
    if line.take("INTERRUPTED"):
        return "INTERRUPTED", None
    line.literal("LIMIT (")
    kind = line.word(r"states|memory|time")
    line.literal(")")
    return "LIMIT", kind


def semantics_line(lines):
    line = lines.next()
    line.literal("  semantics:  ")
    text = line.rest()
    for key, value in SEMANTICS.items():
        if value == text:
            return key
    raise SchemaError("unknown semantics " + repr(text))


def check_text(document, selection):
    """Checks the text form and returns its content."""
    lines = Lines(document)
    line = lines.next()
    line.literal("CTPHI-REPORT " + SCHEMA + " ")
    command = line.word("check|replay")
    line.end()
    line = lines.next()
    line.literal("tool:       ctphi ")
    report = {"schema": SCHEMA, "tool": {"name": "ctphi", "version": line.string()}, "command": command}
    line.end()
    inputs = []
    while lines.peek("input:      "):
        line = lines.next()
        line.literal("input:      ")
        path = line.string()
        line.literal(" ")
        kind = line.word("tg|ctm|ctp|ctc")
        line.literal(" ")
        digest = line.word("none|[0-9a-f]{64}")
        line.end()
        inputs.append({"path": path, "kind": kind, "sha256": None if digest == "none" else digest})
    report["inputs"] = inputs
    diagnostics = []
    while lines.peek("diagnostic: "):
        line = lines.next()
        line.literal("diagnostic: ")
        severity = line.word("error|warning")
        line.literal(" ")
        code = line.word(r"[EW](-[A-Z0-9]+)+")
        line.literal(" ")
        file, number, column = None, None, None
        if not line.take("-"):
            file = line.string()
            if line.take(":"):
                number = int(line.word(r"[1-9][0-9]*"))
                if line.take(":"):
                    column = int(line.word(r"[1-9][0-9]*"))
        line.literal(" ")
        message = line.string()
        line.end()
        diagnostics.append({"severity": severity, "code": code, "file": file, "line": number, "column": column,
                            "message": message})
    report["diagnostics"] = diagnostics
    line = lines.next()
    line.literal("inputs:     ")
    report["inputsAccepted"] = line.word("accepted|not accepted") == "accepted"
    line.end()
    line = lines.next()
    line.literal("stop:       ")
    stop = None
    if not line.take("none"):
        status, limit = status_text(line)
        stop = {"status": status, "limit": limit}
    line.end()
    report["model"] = model_line(lines.next())
    report["stop"] = stop
    records = []
    if command == "check":
        while lines.peek("CTPHI-CHECK "):
            records.append(check_block(lines, report["model"]))
        report["checks"] = records
    else:
        while lines.peek("CTPHI-REPLAY "):
            records.append(replay_block(lines))
        report["certificates"] = records
    line = lines.next()
    line.literal("status: interrupted=")
    report["interrupted"] = line.word("yes|no") == "yes"
    line.literal(" exit=")
    code = line.word("none|[0-9]")
    line.end()
    report["exit"] = None if code == "none" else int(code)
    line = lines.next()
    line.literal("END " + SCHEMA)
    line.end()
    require(lines.index == len(lines.lines), "nothing follows the end-of-report marker")
    report["end"] = SCHEMA
    check_content(report, selection)
    return report


def model_line(line):
    line.literal("model:      ")
    if line.take("none (not built)"):
        line.end()
        return None
    kind = line.word("dtg|rdtg|network")
    line.literal(" ")
    model = {"name": line.string(), "kind": kind}
    components = []
    if kind == "network":
        line.literal(", components ")
        components = line.strings()
        line.literal(", composed graph:")
    else:
        line.literal(",")
    line.literal(" states ")
    model["states"] = int(line.word("0|[1-9][0-9]*"))
    line.literal(", edges ")
    model["edges"] = int(line.word("0|[1-9][0-9]*"))
    invalid = line.take(", INVALID_INIT")
    closed = None
    if kind == "network":
        line.literal(", closed: ")
        closed = line.word("yes|no") == "yes"
    line.end()
    model["closed"] = closed
    model["invalidInit"] = invalid
    model["components"] = components
    return model


def check_block(lines, model):
    line = lines.next()
    line.literal("CTPHI-CHECK ")
    identifier = line.string()
    if line.take(" not evaluated"):
        line.end()
        line = lines.next()
        line.literal("  status:     ")
        status, limit = status_text(line)
        line.end()
        return {"id": identifier, "evaluated": False, "status": status, "limit": limit}
    line.literal(" on ")
    name = line.string()
    line.end()
    require(model is not None and name == model["name"], "a check block names the report's model")
    semantics = semantics_line(lines)
    if lines.peek("  status:     "):
        line = lines.next()
        line.literal("  status:     ")
        status, limit = status_text(line)
        line.literal(", started, no verdict")
        line.end()
        caveats, results = caveat_lines(lines)
        require(not results, "a started check states no precheck result")
        stats = stats_line(lines)
        return {"id": identifier, "evaluated": True, "complete": False, "status": status, "limit": limit,
                "semantics": semantics, "caveats": caveats, "stats": stats}
    line = lines.next()
    line.literal("  property:   ")
    prop = line.string()
    line.literal("; reading: system-level Boolean combination")
    line.end()
    jobs, pairs = [], []
    while lines.peek("  compiled:   job "):
        line = lines.next()
        line.literal("  compiled:   job ")
        job = line.string()
        line.literal(" ")
        jobs.append({"job": job, "description": line.string()})
        line.end()
    while lines.peek("  compiled:   pair "):
        line = lines.next()
        line.literal("  compiled:   pair ")
        first = line.string()
        line.literal(" ")
        second = line.string()
        line.literal(", lag bound ")
        bound = line.word("infinite|0|[1-9][0-9]*")
        line.literal(", budget ")
        budget, sufficient = None, None
        if not line.take("none"):
            budget = line.word("0|[1-9][0-9]*")
            line.literal(", budget sufficient: ")
            sufficient = line.word("yes|no") == "yes"
        line.end()
        pairs.append({"events": [first, second], "lagBound": bound, "budget": budget,
                      "budgetSufficient": sufficient})
    line = lines.next()
    line.literal("  verdict:    ")
    verdict = line.word("HOLDS|FAILS|UNKNOWN")
    line.end()
    dense = {"status": "NOT_REQUESTED", "text": None, "basis": []}
    if lines.peek("  dense:      "):
        line = lines.next()
        line.literal("  dense:      ")
        if line.take("no dense verdict: "):
            dense = {"status": "NONE", "text": line.string(), "basis": []}
        else:
            status = line.word("HOLDS|FAILS")
            line.literal(" (")
            basis = identifier_list(line, "dense basis")
            line.literal(")")
            dense = {"status": status, "text": None, "basis": basis}
        line.end()
    line = lines.next()
    line.literal("  basis:      ")
    basis = identifier_list(line, "basis")
    line.end()
    caveats, results = caveat_lines(lines)
    prechecks = []
    while lines.peek("  precheck:   "):
        line = lines.next()
        line.literal("  precheck:   ")
        job = line.string()
        line.literal(" ")
        event = line.string()
        line.literal(" ")
        prechecks.append({"job": job, "event": event, "result": line.word("passed|failed")})
        line.end()
    require(results == [precheck["result"] for precheck in prechecks],
            "the caveat line states the result of each precheck, in order")
    reason = None
    if lines.peek("  unknown-reason: "):
        line = lines.next()
        line.literal("  unknown-reason: ")
        reason = []
        while True:
            if line.take("budget pairs"):
                too_small = []
                while line.take(" ("):
                    first = line.string()
                    line.literal(" ")
                    too_small.append([first, line.string()])
                    line.literal(")")
                line.literal(" clauses ")
                reason.append({"reason": "budget", "pairs": too_small, "clauses": line.strings()})
            else:
                line.literal(DISTINCT_TIMESTAMPS + " ")
                reason.append({"reason": DISTINCT_TIMESTAMPS, "events": line.strings()})
            if not line.take("; "):
                break
        line.end()
    line = lines.next()
    line.literal("  evidence:   ")
    certified = {"certified": True, "not certified": False, "not applicable": None}[
        line.word("certified|not certified|not applicable")]
    line.end()
    clauses = []
    while lines.peek("  explanation: "):
        line = lines.next()
        line.literal("  explanation: clause ")
        job = line.string()
        line.literal(" ")
        value = line.word(r"true|false|\?")
        decides = line.take(", decides")
        certificate, evidence = None, []
        if not line.take(", uncertified"):
            line.literal(", certificate ")
            certificate = line.string()
            line.literal(", confirmed by the independent checker, evidence ")
            evidence = identifier_list(line, "evidence")
        line.end()
        clauses.append({"job": job, "value": value, "decides": decides, "certificate": certificate,
                        "checker": None if certificate is None else "CONFIRMED", "evidence": evidence})
    stats = stats_line(lines)
    record = {"id": identifier, "evaluated": True, "complete": True, "status": verdict, "semantics": semantics,
              "property": prop, "compiled": {"jobs": jobs, "pairs": pairs}, "dense": dense, "unknownReason": reason,
              "limit": None, "basis": basis, "pending": None, "caveats": caveats, "prechecks": prechecks,
              "clauses": clauses,
              "certified": certified, "stats": stats}
    for identifier_ in basis + dense["basis"] + [e for c in clauses for e in c["evidence"]]:
        require(identifier_ in IDENTIFIERS, "unknown identifier " + identifier_)
    record["pending"] = pending_of(record)
    return record


def replay_block(lines):
    line = lines.next()
    line.literal("CTPHI-REPLAY ")
    file = line.string()
    line.literal(" ")
    digest = line.word("[0-9a-f]{64}")
    line.literal(" check ")
    check = line.string()
    line.literal(" job ")
    job = line.string()
    line.end()
    record = {"file": file, "sha256": digest, "check": check, "job": job}
    line = lines.next()
    if line.take("  outcome:    CONFIRMED"):
        record["outcome"] = "CONFIRMED"
    elif line.take("  outcome:    REJECTED ("):
        record["outcome"] = "REJECTED"
        record["reason"] = line.string()
        line.literal(")")
    else:
        line.literal("  status:     ")
        status, limit = status_text(line)
        line.literal(", ")
        started = line.word("started|not started") == "started"
        record.update({"outcome": status, "started": started, "limit": limit})
    line.end()
    return record


def check_pair(json_document, text_document, selection):
    """Checks both forms of one report and that they carry the same content."""
    from_json = check_json(json_document, selection)
    from_text = check_text(text_document, selection)
    require(from_json == from_text, "the text and JSON forms differ")
    return from_json
