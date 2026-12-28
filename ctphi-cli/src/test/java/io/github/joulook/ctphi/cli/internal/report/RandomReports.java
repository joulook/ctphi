/*
 * Copyright 2026 The ctphi Authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.joulook.ctphi.cli.internal.report;

import io.github.joulook.ctphi.cli.api.ExitCode;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Builds random report bodies through the public constructors of the report model, choosing every
 * part so that the rules of the model hold, and writes each in both forms with its status fields.
 * The schema checker in {@code oracles/} reads the result through the test adapter, so that a rule
 * the model allows but the schema forbids, or a difference between the two writers, is found on
 * reports no fixture shows.
 */
public final class RandomReports {

    /** Characters of random texts: printable ASCII, escapes, non-ASCII, a pair and lone surrogates. */
    private static final String ALPHABET = "abcXYZ019 _-./:\"\\\n\t\r\b\f\u0000\u0007\u001f\u007fé "
            + "😀𐀀";

    private static final String[] CODES = {DiagnosticCodes.IO_READ, DiagnosticCodes.CHECK_UNKNOWN,
        DiagnosticCodes.FEATURE_UNAVAILABLE, "E-CTP-SYNTAX", "W-TG-COUNT", "W-A1"};

    private final Random random;

    private RandomReports(long seed) {
        this.random = new Random(seed);
    }

    /**
     * Returns {@code count} random reports, one line each: a JSON object with the members
     * {@code json}, {@code selection} and {@code text}, in that order and without spaces, holding the
     * JSON form, the selected check ids or certificate files, and the text form.
     *
     * @param seed the seed of the random choices
     * @param count the number of reports
     * @return the lines, each ending with a line feed
     */
    public static String jsonLines(long seed, int count) {
        RandomReports generator = new RandomReports(seed);
        StringWriter lines = new StringWriter();
        char[] scratch = new char[JsonWriter.SCRATCH];
        try {
            for (int i = 0; i < count; i++) {
                Report report = generator.report();
                boolean interrupted = generator.interrupted(report);
                ExitCode exit = interrupted ? null : ExitRule.of(report);
                lines.write("{\"json\":");
                JsonWriter.writeString(lines, written(report, ReportFormat.JSON, interrupted, exit), scratch);
                lines.write(",\"selection\":[");
                List<String> selection = selection(report);
                for (int j = 0; j < selection.size(); j++) {
                    lines.write(j == 0 ? "" : ",");
                    JsonWriter.writeString(lines, selection.get(j), scratch);
                }
                lines.write("],\"text\":");
                JsonWriter.writeString(lines, written(report, ReportFormat.TEXT, interrupted, exit), scratch);
                lines.write("}\n");
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return lines.toString();
    }

    private static String written(Report report, ReportFormat format, boolean interrupted, ExitCode exit)
            throws IOException {
        StringWriter out = new StringWriter();
        ReportWriter writer = ReportWriter.of(format, out);
        writer.writeBody(report);
        writer.writeTail(interrupted, exit);
        return out.toString();
    }

    private static List<String> selection(Report report) {
        List<String> selection = new ArrayList<>();
        report.checks().forEach(check -> selection.add(check.id()));
        report.certificates().forEach(certificate -> selection.add(certificate.file()));
        return selection;
    }

    /** An interrupt stop or record sets the flag; otherwise the flag may have been set late. */
    private boolean interrupted(Report report) {
        boolean stopped = report.stop() != null && report.stop().status() == OperationalStatus.INTERRUPTED
                || report.checks().stream().anyMatch(check -> check instanceof UnevaluatedCheck unevaluated
                        && unevaluated.status() == OperationalStatus.INTERRUPTED
                        || check instanceof StartedCheck started && started.status() == OperationalStatus.INTERRUPTED)
                || report.certificates().stream()
                        .anyMatch(certificate -> certificate.outcome() == CertificateRecord.Outcome.INTERRUPTED);
        return stopped || random.nextInt(5) == 0;
    }

    // ------------------------------------------------------------------ the report

    private Report report() {
        Report.Kind kind = random.nextInt(4) == 0 ? Report.Kind.REPLAY : Report.Kind.CHECK;
        boolean accepted = random.nextInt(3) != 0;
        RunStop stop = random.nextBoolean() ? stop() : null;
        List<InputFile> inputs = new ArrayList<>();
        InputKind modelKind = random.nextBoolean() ? InputKind.TG : InputKind.CTM;
        int models = 1 + random.nextInt(3);
        int certificateFiles = kind == Report.Kind.REPLAY ? 1 + random.nextInt(2) : 0;
        for (int i = 0; i < models + 1 + certificateFiles; i++) {
            InputKind inputKind = i < models ? modelKind : i == models ? InputKind.CTP : InputKind.CTC;
            String digest = accepted || random.nextBoolean() ? digest() : null;
            inputs.add(new InputFile("p" + i + ":" + text(), inputKind, digest));
        }
        List<Diagnostic> diagnostics = new ArrayList<>();
        int diagnosticCount = random.nextInt(3);
        for (int i = 0; i < diagnosticCount; i++) {
            diagnostics.add(diagnostic(!accepted && random.nextBoolean()));
        }
        if (!accepted && stop == null && diagnostics.stream().noneMatch(RandomReports::isError)) {
            diagnostics.add(diagnostic(true));
        }
        if (!accepted) {
            return new Report(kind, text(), inputs, diagnostics, false, null, List.of(), List.of(), stop);
        }
        ModelFacts model = random.nextInt(4) == 0 ? null : model();
        if (model == null && stop == null) {
            stop = stop();
        }
        boolean tg = modelKind == InputKind.TG;
        // Accepted inputs of a replay have at least one certificate to replay.
        int count = kind == Report.Kind.REPLAY ? 1 + random.nextInt(5) : random.nextInt(6);
        int stopAt = stop == null ? count : model == null ? 0 : random.nextInt(count + 1);
        RunStop inside = null;
        if (stop != null && model != null && stopAt < count && globalStart(stop) && random.nextBoolean()) {
            inside = stop;
            stop = null;
        } else if (stop == null && model != null && count > 0 && random.nextInt(4) == 0) {
            stopAt = random.nextInt(count);
            inside = random.nextBoolean() ? new RunStop(OperationalStatus.INTERRUPTED, null)
                    : new RunStop(OperationalStatus.LIMIT, LimitExceeded.Kind.TIME);
        }
        RunStop ending = inside != null ? inside : stop;
        List<CheckRecord> checks = new ArrayList<>();
        List<CertificateRecord> certificates = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String id = "c" + i + text();
            boolean startedAtStop = i == stopAt && inside != null;
            if (kind == Report.Kind.CHECK) {
                checks.add(i < stopAt ? finished(id, model, tg) : startedAtStop
                        ? started(id, ending.status(), ending.limit(), tg)
                        : new UnevaluatedCheck(id, ending.status(), ending.limit()));
            } else {
                certificates.add(i < stopAt ? replayed(id) : new CertificateRecord(id + ".ctc", digest(), id, id + ".1",
                        outcome(ending), null, startedAtStop, ending.limit()));
            }
        }
        if (kind == Report.Kind.REPLAY) {
            inputs.subList(models + 1, inputs.size()).clear();
            int unselected = 0;
            for (CertificateRecord certificate : certificates) {
                if (random.nextInt(4) == 0) {
                    inputs.add(new InputFile("u" + unselected++ + ":" + text(), InputKind.CTC, digest()));
                }
                inputs.add(new InputFile(certificate.file(), InputKind.CTC, certificate.sha256()));
            }
            if (random.nextInt(4) == 0) {
                inputs.add(new InputFile("u" + unselected + ":" + text(), InputKind.CTC, digest()));
            }
        }
        return new Report(kind, text(), inputs, diagnostics, true, model, checks, certificates, stop);
    }

    private static boolean isError(Diagnostic diagnostic) {
        return diagnostic.severity() == Diagnostic.Severity.ERROR;
    }

    /** Whether a limit or interrupt can end the run inside an evaluation: a time limit or an interrupt. */
    private static boolean globalStart(RunStop stop) {
        return stop.status() == OperationalStatus.INTERRUPTED || stop.limit() == LimitExceeded.Kind.TIME;
    }

    private RunStop stop() {
        int choice = random.nextInt(4);
        return choice == 3 ? new RunStop(OperationalStatus.INTERRUPTED, null)
                : new RunStop(OperationalStatus.LIMIT, LimitExceeded.Kind.values()[choice]);
    }

    private static CertificateRecord.Outcome outcome(RunStop stop) {
        return stop.status() == OperationalStatus.LIMIT ? CertificateRecord.Outcome.LIMIT
                : CertificateRecord.Outcome.INTERRUPTED;
    }

    private Diagnostic diagnostic(boolean error) {
        String code = CODES[random.nextInt(CODES.length)];
        if (error != code.startsWith("E")) {
            code = error ? "E-X" + random.nextInt(10) : "W-X" + random.nextInt(10);
        }
        String file = random.nextBoolean() ? text() : null;
        int line = file != null && random.nextBoolean() ? 1 + random.nextInt(1000) : 0;
        int column = line > 0 && random.nextBoolean() ? 1 + random.nextInt(80) : 0;
        return new Diagnostic(error ? Diagnostic.Severity.ERROR : Diagnostic.Severity.WARNING, code, file, line,
                column, text());
    }

    private ModelFacts model() {
        ModelFacts.Kind kind = ModelFacts.Kind.values()[random.nextInt(ModelFacts.Kind.values().length)];
        boolean network = kind == ModelFacts.Kind.NETWORK;
        List<String> components = new ArrayList<>();
        if (network) {
            int count = 1 + random.nextInt(3);
            for (int i = 0; i < count; i++) {
                components.add(text());
            }
        }
        return new ModelFacts(text(), kind, count(), count(), network ? random.nextBoolean() : null,
                random.nextBoolean(), components);
    }

    // ------------------------------------------------------------------ records

    /** A record that the run finished: completed, or stopped by a states or memory limit inside it. */
    private CheckRecord finished(String id, ModelFacts model, boolean tg) {
        if (random.nextInt(4) == 0) {
            LimitExceeded.Kind limit = random.nextBoolean() ? LimitExceeded.Kind.STATES : LimitExceeded.Kind.MEMORY;
            return started(id, OperationalStatus.LIMIT, limit, tg);
        }
        return completed(id, model, tg);
    }

    private StartedCheck started(String id, OperationalStatus status, LimitExceeded.Kind limit, boolean tg) {
        List<Caveat> caveats = new ArrayList<>();
        if (tg) {
            caveats.add(new Caveat(Guarantee.TG_NOT_KRONOS_PRODUCT, List.of()));
        }
        if (random.nextBoolean()) {
            List<String> events = new ArrayList<>();
            for (String text : texts(1)) {
                events.add("e" + events.size() + text);
            }
            caveats.add(new Caveat(Guarantee.DISTINCT_EVENT_TIMESTAMPS_REQUIRED, events));
        }
        Semantics semantics = Semantics.values()[random.nextInt(Semantics.values().length)];
        return new StartedCheck(id, status, limit, semantics, caveats, stats());
    }

    private CompletedCheck completed(String id, ModelFacts model, boolean tg) {
        CompletedCheck.Verdict verdict = CompletedCheck.Verdict.values()[random.nextInt(3)];
        List<Compiled.Job> jobs = new ArrayList<>();
        int jobCount = 1 + random.nextInt(3);
        for (int i = 0; i < jobCount; i++) {
            jobs.add(new Compiled.Job(id + "." + i, text()));
        }
        List<Precheck> prechecks = new ArrayList<>();
        int precheckCount = random.nextInt(3) == 0 ? 1 + random.nextInt(2) : 0;
        for (int i = 0; i < precheckCount; i++) {
            jobs.add(new Compiled.Job(id + ".p" + i, text()));
            prechecks.add(new Precheck(id + ".p" + i, "e" + i + text(),
                    random.nextBoolean() ? Precheck.Result.PASSED : Precheck.Result.FAILED));
        }
        Collections.shuffle(jobs, random);
        List<Compiled.Pair> pairs = new ArrayList<>();
        int pairCount = random.nextInt(3);
        for (int i = 0; i < pairCount; i++) {
            BigInteger budget = random.nextBoolean() ? new BigInteger(1 + random.nextInt(100), random) : null;
            pairs.add(new Compiled.Pair(text(), text(), random.nextInt(4) == 0 ? Ext.POS_INF
                    : Ext.of(new BigInteger(1 + random.nextInt(100), random)), budget,
                    budget == null ? null : random.nextBoolean()));
        }
        DenseResult dense = switch (random.nextInt(4)) {
            case 0 -> DenseResult.NOT_REQUESTED;
            case 1 -> new DenseResult(DenseResult.Status.NONE, text(), List.of());
            default -> prechecks.isEmpty()
                    ? new DenseResult(random.nextBoolean() ? DenseResult.Status.HOLDS : DenseResult.Status.FAILS,
                            null, some(Guarantee.Place.DENSE_BASIS, 1))
                    : new DenseResult(DenseResult.Status.FAILS, null,
                            List.of(Guarantee.INTEGER_FAILS_IS_DENSE_FAILS));
        };
        Set<Guarantee> basis = new LinkedHashSet<>(some(Guarantee.Place.BASIS, 1));
        if (!prechecks.isEmpty() && basis.remove(Guarantee.DENSE_CLOSED_NETWORK_EXACT) && basis.isEmpty()) {
            basis.add(Guarantee.SD_OBSERVER_EXACT);
        }
        if (model.invalidInit()) {
            basis.add(Guarantee.INVALID_INITIALISATION_CONVENTION);
        }
        List<Caveat> caveats = new ArrayList<>();
        if (tg) {
            caveats.add(new Caveat(Guarantee.TG_NOT_KRONOS_PRODUCT, List.of()));
        }
        if (basis.contains(Guarantee.PATTERN_FORMAL_READING) || random.nextInt(4) == 0) {
            caveats.add(new Caveat(Guarantee.PATTERN_FORMAL_READING, List.of()));
        }
        if (!prechecks.isEmpty()) {
            caveats.add(new Caveat(Guarantee.DISTINCT_EVENT_TIMESTAMPS_REQUIRED,
                    prechecks.stream().map(Precheck::event).toList()));
        }
        Collections.shuffle(caveats, random);
        List<ClauseResult> clauses = new ArrayList<>();
        for (int i = 0; i < jobCount; i++) {
            if (random.nextInt(4) == 0) {
                continue;
            }
            ClauseResult.Value value = ClauseResult.Value.values()[random.nextInt(3)];
            boolean decides = random.nextBoolean();
            boolean certified = value == ClauseResult.Value.FALSE && (decides || random.nextBoolean());
            clauses.add(new ClauseResult(id + "." + i, value, decides, certified ? text() + ".ctc" : null,
                    certified ? some(Guarantee.Place.EVIDENCE, 1) : List.of()));
        }
        List<String> failed = prechecks.stream().filter(precheck -> precheck.result() == Precheck.Result.FAILED)
                .map(Precheck::event).toList();
        if (verdict == CompletedCheck.Verdict.UNKNOWN && failed.isEmpty()
                && clauses.stream().noneMatch(clause -> clause.value() == ClauseResult.Value.UNKNOWN)) {
            clauses.removeIf(clause -> clause.job().equals(id + ".0"));
            clauses.add(0, new ClauseResult(id + ".0", ClauseResult.Value.UNKNOWN, random.nextBoolean(), null,
                    List.of()));
        }
        List<String> unknown = clauses.stream().filter(clause -> clause.value() == ClauseResult.Value.UNKNOWN)
                .map(ClauseResult::job).toList();
        basis.remove(Guarantee.DECIDED_FOR_ALL_UNKNOWN_VALUES);
        if (verdict != CompletedCheck.Verdict.UNKNOWN && (!unknown.isEmpty() || !failed.isEmpty())) {
            basis.add(Guarantee.DECIDED_FOR_ALL_UNKNOWN_VALUES);
        } else if (basis.isEmpty()) {
            basis.add(Guarantee.SD_OBSERVER_EXACT);
        }
        List<UnknownReason> reasons = new ArrayList<>();
        if (verdict == CompletedCheck.Verdict.UNKNOWN) {
            if (!unknown.isEmpty()) {
                if (pairs.stream().noneMatch(pair -> Boolean.FALSE.equals(pair.budgetSufficient()))) {
                    pairs.add(new Compiled.Pair(text(), text(), Ext.of(9), BigInteger.TWO, false));
                }
                Set<UnknownReason.EventPair> tooSmall = new LinkedHashSet<>();
                for (Compiled.Pair pair : pairs) {
                    if (Boolean.FALSE.equals(pair.budgetSufficient()) && (tooSmall.isEmpty() || random.nextBoolean())) {
                        tooSmall.add(new UnknownReason.EventPair(pair.first(), pair.second()));
                    }
                }
                reasons.add(new UnknownReason.Budget(List.copyOf(tooSmall), unknown));
            }
            if (!failed.isEmpty()) {
                reasons.add(new UnknownReason.DistinctTimestamps(failed));
            }
        }
        return new CompletedCheck(id, verdict, Semantics.values()[random.nextInt(Semantics.values().length)], text(),
                new Compiled(jobs, pairs), dense, reasons, List.copyOf(basis), caveats, prechecks, clauses, stats());
    }

    private CertificateRecord replayed(String id) {
        return switch (random.nextInt(3)) {
            case 0 -> new CertificateRecord(id + ".ctc", digest(), id, id + ".1", CertificateRecord.Outcome.CONFIRMED,
                    null, null, null);
            case 1 -> new CertificateRecord(id + ".ctc", digest(), id, id + ".1", CertificateRecord.Outcome.REJECTED,
                    text(), null, null);
            default -> new CertificateRecord(id + ".ctc", digest(), id, id + ".1", CertificateRecord.Outcome.LIMIT,
                    null, true, random.nextBoolean() ? LimitExceeded.Kind.STATES : LimitExceeded.Kind.MEMORY);
        };
    }

    // ------------------------------------------------------------------ parts

    /** At least {@code minimum} distinct guarantees allowed in {@code place}, in random order. */
    private List<Guarantee> some(Guarantee.Place place, int minimum) {
        List<Guarantee> allowed = new ArrayList<>();
        for (Guarantee guarantee : EnumSet.allOf(Guarantee.class)) {
            if (guarantee.allowedIn(place)) {
                allowed.add(guarantee);
            }
        }
        Collections.shuffle(allowed, random);
        return List.copyOf(allowed.subList(0, minimum + random.nextInt(Math.min(3, allowed.size() - minimum + 1))));
    }

    private Stats stats() {
        Map<String, Long> values = new LinkedHashMap<>();
        int count = random.nextInt(3);
        for (int i = 0; i < count; i++) {
            values.put("m" + random.nextInt(5) + "X", count());
        }
        return new Stats(values);
    }

    private long count() {
        return random.nextBoolean() ? random.nextInt(100) : random.nextLong() & Long.MAX_VALUE;
    }

    private String digest() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /** At least {@code minimum} random texts. */
    private List<String> texts(int minimum) {
        List<String> texts = new ArrayList<>();
        int count = minimum + random.nextInt(3);
        for (int i = 0; i < count; i++) {
            texts.add(text());
        }
        return texts;
    }

    private String text() {
        StringBuilder text = new StringBuilder();
        int length = random.nextInt(8);
        for (int i = 0; i < length; i++) {
            text.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return text.toString();
    }
}
