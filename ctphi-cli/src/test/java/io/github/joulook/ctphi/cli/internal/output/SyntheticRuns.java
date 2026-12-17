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

package io.github.joulook.ctphi.cli.internal.output;

import io.github.joulook.ctphi.cli.internal.report.Caveat;
import io.github.joulook.ctphi.cli.internal.report.ClauseResult;
import io.github.joulook.ctphi.cli.internal.report.Compiled;
import io.github.joulook.ctphi.cli.internal.report.CompletedCheck;
import io.github.joulook.ctphi.cli.internal.report.DenseResult;
import io.github.joulook.ctphi.cli.internal.report.DiagnosticCodes;
import io.github.joulook.ctphi.cli.internal.report.Guarantee;
import io.github.joulook.ctphi.cli.internal.report.InputFile;
import io.github.joulook.ctphi.cli.internal.report.InputKind;
import io.github.joulook.ctphi.cli.internal.report.ModelFacts;
import io.github.joulook.ctphi.cli.internal.report.Precheck;
import io.github.joulook.ctphi.cli.internal.report.Report;
import io.github.joulook.ctphi.cli.internal.report.ReportFormat;
import io.github.joulook.ctphi.cli.internal.report.Semantics;
import io.github.joulook.ctphi.cli.internal.report.Stats;
import io.github.joulook.ctphi.cli.internal.report.UnknownReason;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Ext;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Synthetic running phases for component tests of the report pipeline. Each scenario declares the
 * ordered list of the checks or certificates it selects, which is also what a schema checker is
 * given; no reader of property files is involved.
 */
final class SyntheticRuns {

    /** The tool version written into synthetic reports, so that they do not depend on the build. */
    static final String VERSION = "0.0.0-synthetic";

    /** The deadline of the synthetic clock; a poll after the clock passes it raises the time limit. */
    static final long DEADLINE = 1_000;

    /** The state limit of the synthetic budget. */
    static final long STATE_LIMIT = 100;

    /** The memory limit of the synthetic budget, in bytes. */
    static final long MEMORY_LIMIT = 1L << 20;

    /** What a scenario's body may use besides its context. */
    record Environment(RunControl control, AtomicLong clock) {

        /** Lets the synthetic clock pass the deadline. */
        void expire() {
            clock.set(DEADLINE + 1);
        }

        /** Signals an interrupt, as the shutdown hook does. */
        void signal() {
            control.signal();
        }
    }

    /** The running phase of a scenario. */
    @FunctionalInterface
    interface Body {

        /**
         * Runs the phase.
         *
         * @param context the run's context
         * @param environment the clock and flags
         */
        void run(RunContext context, Environment environment);
    }

    /**
     * One synthetic run.
     *
     * @param name the scenario's name, also the base name of its fixture files
     * @param kind the kind of report
     * @param inputs the input files
     * @param selection the selected check ids, or the selected certificate files, in order
     * @param signalBeforeStart whether an interrupt is signalled before the run starts
     * @param body the running phase
     */
    record Scenario(String name, Report.Kind kind, List<InputFile> inputs, List<String> selection,
            boolean signalBeforeStart, Body body) {
    }

    /**
     * The outcome of one run.
     *
     * @param exit the exit code, empty for an interrupted report
     * @param stdout the bytes written to standard output
     * @param stderr the text written to standard error
     */
    record Outcome(OptionalInt exit, byte[] stdout, String stderr) {
    }

    private SyntheticRuns() {
    }

    /** Returns the SHA-256 digest of {@code text}, as a report states digests. */
    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    /** Runs {@code scenario} through the report pipeline. */
    static Outcome run(Scenario scenario, ReportFormat format, Path output, OutputStream stdout, FileOps files) {
        AtomicLong clock = new AtomicLong();
        Budget budget = new Budget(STATE_LIMIT, MEMORY_LIMIT, DEADLINE, clock::get);
        RunControl control = new RunControl(budget);
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        OutputSpec spec = new OutputSpec(scenario.kind(), format, scenario.inputs(), output, null, VERSION, stdout,
                new PrintStream(stderr, true, StandardCharsets.UTF_8), control, files);
        if (scenario.signalBeforeStart()) {
            control.signal();
        }
        Environment environment = new Environment(control, clock);
        OptionalInt exit;
        try {
            exit = ReportPipeline.run(spec, context -> scenario.body().run(context, environment));
        } finally {
            control.complete();
        }
        byte[] bytes = stdout instanceof ByteArrayOutputStream captured ? captured.toByteArray() : new byte[0];
        return new Outcome(exit, bytes, stderr.toString(StandardCharsets.UTF_8));
    }

    /** Runs {@code scenario} with its report on standard output, captured. */
    static Outcome toStandardOutput(Scenario scenario, ReportFormat format) {
        return run(scenario, format, null, new ByteArrayOutputStream(), FileOps.SYSTEM);
    }

    // ------------------------------------------------------------------ inputs

    static List<InputFile> inputs(String... pathsAndKinds) {
        List<InputFile> inputs = new ArrayList<>();
        for (String path : pathsAndKinds) {
            inputs.add(new InputFile(path, InputKind.ofFileName(path).orElseThrow(), null));
        }
        return inputs;
    }

    /** Records a digest for each of the first {@code count} inputs, as if each were read completely. */
    static void readAll(RunContext context, int count) {
        for (int i = 0; i < count; i++) {
            context.inputRead(i, sha256("input " + i));
        }
    }

    private static final ModelFacts DTG = new ModelFacts("D_ex", ModelFacts.Kind.DTG, 14, 20, null, false, List.of());

    /** Returns the facts of the DTG that the synthetic checks run on. */
    static ModelFacts holdsModel() {
        return DTG;
    }

    /**
     * Returns a run in which the independent checker rejects a certificate that the run generated:
     * an internal error after the first check's evaluation, before its record is committed.
     */
    static Scenario independentCheckerRejects() {
        List<String> two = List.of("c1", "c2");
        return new Scenario("check-independent-checker-rejects", Report.Kind.CHECK,
                inputs("models/d.ctm", "props/p.ctp"), two, false, (context, env) -> {
                    readAll(context, 2);
                    context.acceptChecks(two);
                    context.modelBuilt(DTG);
                    context.runCheck("c1", Semantics.INTEGER, List.of(), m -> {
                        throw new IllegalStateException("the independent checker rejected a generated certificate");
                    });
                });
    }

    // ------------------------------------------------------------------ records

    /** A completed record that holds, decided by the observer. */
    static CompletedCheck holds(String id) {
        Compiled compiled = new Compiled(List.of(new Compiled.Job(id + ".1", "clauseR on the observer")),
                List.of(new Compiled.Pair("a", "b", Ext.of(7), null, null)));
        return new CompletedCheck(id, CompletedCheck.Verdict.HOLDS, Semantics.INTEGER, "sd(a,b,4,8)", compiled,
                DenseResult.NOT_REQUESTED, List.of(), List.of(Guarantee.SD_OBSERVER_EXACT), List.of(), List.of(),
                List.of(new ClauseResult(id + ".1", ClauseResult.Value.TRUE, true, null, List.of())),
                stats(Map.of("states", 14L)));
    }

    /** A completed record that fails, with a certified deciding false clause. */
    static CompletedCheck failsCertified(String id) {
        Compiled compiled = new Compiled(List.of(new Compiled.Job(id + ".1", "clauseR on the observer")),
                List.of(new Compiled.Pair("a", "b", Ext.of(new BigInteger("123456789012345678901234567890")), null,
                        null)));
        return new CompletedCheck(id, CompletedCheck.Verdict.FAILS, Semantics.INTEGER, "sd(a,b,0,3)", compiled,
                DenseResult.NOT_REQUESTED, List.of(), List.of(Guarantee.SD_OBSERVER_EXACT), List.of(), List.of(),
                List.of(new ClauseResult(id + ".1", ClauseResult.Value.FALSE, true, id + ".1.ctc",
                        List.of(Guarantee.OBSERVER_COUNTEREXAMPLE_CERTIFICATE,
                                Guarantee.COMPRESSED_CERTIFICATE_CHECKING))),
                stats(Map.of("states", 14L, "grammarRules", 31L)));
    }

    /** A completed record that fails although no false clause decides it: not certified. */
    static CompletedCheck failsNotCertified(String id) {
        Compiled compiled = new Compiled(List.of(new Compiled.Job(id + ".1", "clauseI on the observer")), List.of());
        return new CompletedCheck(id, CompletedCheck.Verdict.FAILS, Semantics.INTEGER, "!clauseI(a,b; true)", compiled,
                DenseResult.NOT_REQUESTED, List.of(), List.of(Guarantee.SIMPLE_CLAUSE_OBSERVER_EXACT), List.of(),
                List.of(), List.of(new ClauseResult(id + ".1", ClauseResult.Value.TRUE, true, null, List.of())),
                Stats.NONE);
    }

    /** A completed record that is UNKNOWN for its budget. */
    static CompletedCheck unknownBudget(String id) {
        Compiled compiled = new Compiled(List.of(new Compiled.Job(id + ".1", "clauseR by budgeted labelling")),
                List.of(new Compiled.Pair("a", "b", Ext.of(9), BigInteger.TWO, false)));
        return new CompletedCheck(id, CompletedCheck.Verdict.UNKNOWN, Semantics.INTEGER,
                "clauseR(a,b; trigger true; skip false; left true; within [0,5]; target true)",
                compiled, DenseResult.NOT_REQUESTED, List.of(new UnknownReason.Budget(
                        List.of(new UnknownReason.EventPair("a", "b")), List.of(id + ".1"))),
                List.of(Guarantee.BUDGETED_LABELLING_THREE_VALUED), List.of(), List.of(),
                List.of(new ClauseResult(id + ".1", ClauseResult.Value.UNKNOWN, true, null, List.of())), Stats.NONE);
    }

    /** The jobs of a StrongSync member over {@code e} and {@code f}: its two prechecks, then the member. */
    private static List<Compiled.Job> strongSyncJobs(String id) {
        return List.of(new Compiled.Job(id + ".p1", "distinct timestamps of \"e\", by fixed span"),
                new Compiled.Job(id + ".p2", "distinct timestamps of \"f\", by fixed span"),
                new Compiled.Job(id + ".1", "StrongSync as a clause"));
    }

    /** The prechecks of a StrongSync member over {@code e} and {@code f}: {@code e} failed. */
    private static List<Precheck> eFailed(String id) {
        return List.of(new Precheck(id + ".p1", "e", Precheck.Result.FAILED),
                new Precheck(id + ".p2", "f", Precheck.Result.PASSED));
    }

    /**
     * A completed record that is UNKNOWN because the distinct-timestamps precheck of event {@code e}
     * failed; the member's own job is not run, so no value was obtained and the basis is empty.
     */
    static CompletedCheck unknownDistinctTimestamps(String id) {
        return new CompletedCheck(id, CompletedCheck.Verdict.UNKNOWN, Semantics.INTEGER, "strongsync(e,f;0)",
                new Compiled(strongSyncJobs(id), List.of()), DenseResult.NOT_REQUESTED,
                List.of(new UnknownReason.DistinctTimestamps(List.of("e"))),
                List.of(), distinctTimestamps(), eFailed(id), List.of(), Stats.NONE);
    }

    /**
     * A completed record that HOLDS although the precheck of {@code e} failed: the other member of
     * the disjunction is true, so the combination decides. The member whose precheck failed has no
     * clause entry and adds no basis identifier of its own; the verdict, reached although that
     * member's value is unknown, lists decided-for-all-unknown-values.
     */
    static CompletedCheck decidedDespiteFailedPrecheck(String id) {
        List<Compiled.Job> jobs = new ArrayList<>(strongSyncJobs(id));
        jobs.add(new Compiled.Job(id + ".2", "clauseR on the observer"));
        return new CompletedCheck(id, CompletedCheck.Verdict.HOLDS, Semantics.INTEGER,
                "strongsync(e,f;0) || sd(a,b,4,8)",
                new Compiled(jobs, List.of(new Compiled.Pair("a", "b", Ext.of(7), null, null))),
                DenseResult.NOT_REQUESTED, List.of(),
                List.of(Guarantee.SD_OBSERVER_EXACT, Guarantee.DECIDED_FOR_ALL_UNKNOWN_VALUES), distinctTimestamps(),
                eFailed(id), List.of(new ClauseResult(id + ".2", ClauseResult.Value.TRUE, true, null, List.of())),
                Stats.NONE);
    }

    /**
     * A completed record that HOLDS with no value obtained: the property is a member or its
     * negation; both occurrences of the member share one variable, whose precheck failed, and the
     * verdict is the same for either value of it.
     */
    static CompletedCheck decidedWithNoObtainedValue(String id) {
        return new CompletedCheck(id, CompletedCheck.Verdict.HOLDS, Semantics.INTEGER,
                "strongsync(e,f;0) || !strongsync(e,f;0)", new Compiled(strongSyncJobs(id), List.of()),
                DenseResult.NOT_REQUESTED, List.of(), List.of(Guarantee.DECIDED_FOR_ALL_UNKNOWN_VALUES),
                distinctTimestamps(), eFailed(id), List.of(), Stats.NONE);
    }

    /**
     * A completed record that is UNKNOWN for two reasons: a clause has the value {@code ?} for its
     * budget, and the precheck of {@code e} failed.
     */
    static CompletedCheck unknownForBudgetAndTimestamps(String id) {
        List<Compiled.Job> jobs = new ArrayList<>(strongSyncJobs(id));
        jobs.add(new Compiled.Job(id + ".2", "clauseR by budgeted labelling"));
        return new CompletedCheck(id, CompletedCheck.Verdict.UNKNOWN, Semantics.INTEGER,
                "strongsync(e,f;0) && clauseR(a,b; trigger true; skip false; left true; within [0,5]; target true)",
                new Compiled(jobs, List.of(new Compiled.Pair("a", "b", Ext.of(9), BigInteger.TWO, false))),
                DenseResult.NOT_REQUESTED,
                List.of(new UnknownReason.Budget(List.of(new UnknownReason.EventPair("a", "b")), List.of(id + ".2")),
                        new UnknownReason.DistinctTimestamps(List.of("e"))),
                List.of(Guarantee.BUDGETED_LABELLING_THREE_VALUED), distinctTimestamps(), eFailed(id),
                List.of(new ClauseResult(id + ".2", ClauseResult.Value.UNKNOWN, false, null, List.of())), Stats.NONE);
    }

    /** The caveat of a check with distinct-timestamps prechecks of events {@code e} and {@code f}. */
    static List<Caveat> distinctTimestamps() {
        return List.of(new Caveat(Guarantee.DISTINCT_EVENT_TIMESTAMPS_REQUIRED, List.of("e", "f")));
    }

    /**
     * A completed record on a network, with a dense verdict, INVALID_INIT and a caveat; it has no
     * prechecks, as a check with a dense HOLDS never has.
     */
    static CompletedCheck networkHolds(String id) {
        Compiled compiled = new Compiled(List.of(new Compiled.Job(id + ".1", "event distance on the observer")),
                List.of(new Compiled.Pair("a", "b", Ext.POS_INF, null, null)));
        return new CompletedCheck(id, CompletedCheck.Verdict.HOLDS, Semantics.INTEGER, "sd(a,b,0,inf)", compiled,
                new DenseResult(DenseResult.Status.HOLDS, null, List.of(Guarantee.DENSE_BOOLEAN_COMBINATION)),
                List.of(),
                List.of(Guarantee.NETWORK_INTEGER_EXACT, Guarantee.INVALID_INITIALISATION_CONVENTION,
                        Guarantee.DENSE_BOOLEAN_COMBINATION),
                List.of(new Caveat(Guarantee.TG_NOT_KRONOS_PRODUCT, List.of())), List.of(),
                List.of(new ClauseResult(id + ".1", ClauseResult.Value.TRUE, true, null, List.of())), Stats.NONE);
    }

    /** A completed record with no dense verdict although dense time was asked for. */
    static CompletedCheck noDenseVerdict(String id) {
        Compiled compiled = new Compiled(List.of(new Compiled.Job(id + ".1", "clauseS in tick semantics")), List.of());
        return new CompletedCheck(id, CompletedCheck.Verdict.HOLDS, Semantics.TICK,
                "clauseS(a,b; trigger true; skip false; within [0,2])", compiled,
                new DenseResult(DenseResult.Status.NONE, "HOLDS in tick semantics", List.of()), List.of(),
                List.of(Guarantee.NETWORK_TICK_SEMANTICS), List.of(), List.of(),
                List.of(new ClauseResult(id + ".1", ClauseResult.Value.TRUE, true, null, List.of())), Stats.NONE);
    }

    private static Stats stats(Map<String, Long> values) {
        return new Stats(new LinkedHashMap<>(new java.util.TreeMap<>(values)));
    }

    // ------------------------------------------------------------------ scenarios

    /** Returns every scenario, in a fixed order. */
    static List<Scenario> all() {
        List<Scenario> scenarios = new ArrayList<>();
        scenarios.addAll(checkScenarios());
        scenarios.addAll(replayScenarios());
        return scenarios;
    }

    private static List<String> twoChecks() {
        return List.of("c1", "c2");
    }

    /** The scenarios of {@code check} reports. */
    static List<Scenario> checkScenarios() {
        List<InputFile> files = inputs("models/d.ctm", "props/p.ctp");
        List<Scenario> s = new ArrayList<>();
        s.add(new Scenario("check-interrupted-at-entry", Report.Kind.CHECK, files, List.of(), true,
                (context, env) -> {
                    throw new AssertionError("the entry poll raises first");
                }));
        s.add(new Scenario("check-feature-refused", Report.Kind.CHECK, files, List.of(), false, (context, env) -> {
            readAll(context, 2);
            context.diagnostic(new Diagnostic(Diagnostic.Severity.ERROR, DiagnosticCodes.FEATURE_UNAVAILABLE,
                    "props/p.ctp", 4, 1,
                    "this build does not implement the property kind of check c2"));
            context.reject();
        }));
        s.add(new Scenario("check-no-checks-selected", Report.Kind.CHECK, files, List.of(), false,
                (context, env) -> {
                    readAll(context, 2);
                    context.acceptChecks(List.of());
                    context.modelBuilt(DTG);
                }));
        s.add(new Scenario("check-holds-only", Report.Kind.CHECK, files, List.of("c1"), false, (context, env) -> {
            readAll(context, 2);
            context.acceptChecks(List.of("c1"));
            context.modelBuilt(DTG);
            context.runCheck("c1", Semantics.INTEGER, List.of(), m -> holds("c1"));
        }));
        s.add(new Scenario("check-fails-only", Report.Kind.CHECK, files, List.of("c1"), false, (context, env) -> {
            readAll(context, 2);
            context.acceptChecks(List.of("c1"));
            context.modelBuilt(DTG);
            context.runCheck("c1", Semantics.INTEGER, List.of(), m -> failsCertified("c1"));
        }));
        s.add(new Scenario("check-fails-and-unknown", Report.Kind.CHECK, files, twoChecks(), false,
                (context, env) -> {
                    readAll(context, 2);
                    context.acceptChecks(twoChecks());
                    context.modelBuilt(DTG);
                    context.runCheck("c1", Semantics.INTEGER, List.of(), m -> failsNotCertified("c1"));
                    context.runCheck("c2", Semantics.INTEGER, List.of(), m -> unknownBudget("c2"));
                }));
        s.add(new Scenario("check-unreadable-model", Report.Kind.CHECK, files, List.of(), false, (context, env) -> {
            context.diagnostic(new Diagnostic(Diagnostic.Severity.ERROR, DiagnosticCodes.IO_READ, "models/d.ctm", 0, 0,
                    "cannot read the file: permission denied"));
            context.reject();
        }));
        for (String kind : List.of("time", "states", "memory")) {
            s.add(new Scenario("check-limit-" + kind + "-in-model", Report.Kind.CHECK, files, twoChecks(), false,
                    (context, env) -> {
                        readAll(context, 2);
                        context.acceptChecks(twoChecks());
                        switch (kind) {
                            case "time" -> {
                                env.expire();
                                context.budget().poll();
                            }
                            case "states" -> context.budget().claimStates(STATE_LIMIT + 1);
                            default -> context.budget().reserve(MEMORY_LIMIT + 1).close();
                        }
                        throw new AssertionError("the limit is reached first");
                    }));
        }
        s.add(new Scenario("check-interrupted-while-reading", Report.Kind.CHECK, files, List.of(), false,
                (context, env) -> {
                    context.inputRead(1, sha256("input 1"));
                    env.signal();
                    context.budget().poll();
                }));
        s.add(new Scenario("check-time-limit-while-reading", Report.Kind.CHECK, files, List.of(), false,
                (context, env) -> {
                    context.inputRead(1, sha256("input 1"));
                    env.expire();
                    context.budget().poll();
                }));
        List<String> three = List.of("c1", "c2", "c3");
        s.add(new Scenario("check-time-limit-in-second-check", Report.Kind.CHECK, files, three, false,
                (context, env) -> threeChecks(context, () -> {
                    env.expire();
                    context.budget().poll();
                })));
        s.add(new Scenario("check-interrupted-in-second-check", Report.Kind.CHECK, files, three, false,
                (context, env) -> threeChecks(context, () -> {
                    env.signal();
                    context.budget().poll();
                })));
        s.add(new Scenario("check-unknown-check-id", Report.Kind.CHECK, files, List.of(), false, (context, env) -> {
            readAll(context, 2);
            context.diagnostic(new Diagnostic(Diagnostic.Severity.ERROR, DiagnosticCodes.CHECK_UNKNOWN, null, 0, 0,
                    "--check c9 names no check of props/p.ctp"));
            context.reject();
        }));
        List<String> variants = List.of("holds", "fails", "fails-uncertified", "unknown", "memory", "no-dense");
        s.add(new Scenario("check-record-variants", Report.Kind.CHECK, files, variants, false, (context, env) -> {
            readAll(context, 2);
            context.acceptChecks(variants);
            context.modelBuilt(DTG);
            context.runCheck("holds", Semantics.INTEGER, List.of(), m -> holds("holds"));
            context.runCheck("fails", Semantics.INTEGER, List.of(), m -> {
                m.put("states", 14);
                m.put("grammarRules", 31);
                return failsCertified("fails");
            });
            context.runCheck("fails-uncertified", Semantics.INTEGER, List.of(), m -> failsNotCertified(
                    "fails-uncertified"));
            context.runCheck("unknown", Semantics.INTEGER, List.of(), m -> unknownBudget("unknown"));
            context.runCheck("memory", Semantics.INTEGER, List.of(), m -> {
                m.put("states", 40);
                context.budget().reserve(MEMORY_LIMIT + 1).close();
                throw new AssertionError("the memory limit is reached first");
            });
            context.runCheck("no-dense", Semantics.TICK, List.of(), m -> noDenseVerdict("no-dense"));
        }));
        s.add(new Scenario("check-distinct-timestamps-unknown", Report.Kind.CHECK, files, List.of("s1"), false,
                (context, env) -> {
                    readAll(context, 2);
                    context.acceptChecks(List.of("s1"));
                    context.modelBuilt(DTG);
                    context.runCheck("s1", Semantics.INTEGER, distinctTimestamps(),
                            m -> unknownDistinctTimestamps("s1"));
                }));
        s.add(new Scenario("check-failed-precheck-decided", Report.Kind.CHECK, files, List.of("s2"), false,
                (context, env) -> {
                    readAll(context, 2);
                    context.acceptChecks(List.of("s2"));
                    context.modelBuilt(DTG);
                    context.runCheck("s2", Semantics.INTEGER, distinctTimestamps(),
                            m -> decidedDespiteFailedPrecheck("s2"));
                }));
        s.add(new Scenario("check-decided-with-no-obtained-value", Report.Kind.CHECK, files, List.of("s4"), false,
                (context, env) -> {
                    readAll(context, 2);
                    context.acceptChecks(List.of("s4"));
                    context.modelBuilt(DTG);
                    context.runCheck("s4", Semantics.INTEGER, distinctTimestamps(),
                            m -> decidedWithNoObtainedValue("s4"));
                }));
        s.add(new Scenario("check-unknown-for-two-reasons", Report.Kind.CHECK, files, List.of("s3"), false,
                (context, env) -> {
                    readAll(context, 2);
                    context.acceptChecks(List.of("s3"));
                    context.modelBuilt(DTG);
                    context.runCheck("s3", Semantics.INTEGER, distinctTimestamps(),
                            m -> unknownForBudgetAndTimestamps("s3"));
                }));
        s.add(new Scenario("check-states-limit-between-checks", Report.Kind.CHECK, files, twoChecks(), false,
                (context, env) -> {
                    readAll(context, 2);
                    context.acceptChecks(twoChecks());
                    context.modelBuilt(DTG);
                    context.runCheck("c1", Semantics.INTEGER, List.of(), m -> holds("c1"));
                    context.budget().claimStates(STATE_LIMIT + 1);
                    throw new AssertionError("the states limit is reached first");
                }));
        List<String> threeChecks = List.of("c1", "c2", "c3");
        s.add(new Scenario("check-time-limit-between-checks", Report.Kind.CHECK, files, threeChecks, false,
                (context, env) -> {
                    readAll(context, 2);
                    context.acceptChecks(threeChecks);
                    context.modelBuilt(DTG);
                    context.runCheck("c1", Semantics.INTEGER, List.of(), m -> holds("c1"));
                    env.expire();
                    context.runCheck("c2", Semantics.INTEGER, List.of(), m -> {
                        throw new AssertionError("the poll at the start of the check raises first");
                    });
                    throw new AssertionError("the time limit is reached first");
                }));
        s.add(new Scenario("check-time-limit-after-last-check", Report.Kind.CHECK, files, List.of("c1"), false,
                (context, env) -> {
                    readAll(context, 2);
                    context.acceptChecks(List.of("c1"));
                    context.modelBuilt(DTG);
                    context.runCheck("c1", Semantics.INTEGER, List.of(), m -> holds("c1"));
                    env.expire();
                    context.budget().poll();
                    throw new AssertionError("the time limit is reached first");
                }));
        s.add(new Scenario("check-interrupted-after-last-check", Report.Kind.CHECK, files, List.of("c1"), false,
                (context, env) -> {
                    readAll(context, 2);
                    context.acceptChecks(List.of("c1"));
                    context.modelBuilt(DTG);
                    context.runCheck("c1", Semantics.INTEGER, List.of(), m -> holds("c1"));
                    env.signal();
                    context.budget().poll();
                    throw new AssertionError("the interrupt is raised first");
                }));
        s.add(new Scenario("check-pattern-caveat", Report.Kind.CHECK, files, List.of("p1"), false,
                (context, env) -> {
                    readAll(context, 2);
                    context.acceptChecks(List.of("p1"));
                    context.modelBuilt(DTG);
                    List<Caveat> pattern = List.of(new Caveat(Guarantee.PATTERN_FORMAL_READING, List.of()));
                    context.runCheck("p1", Semantics.INTEGER, pattern, m -> new CompletedCheck("p1",
                            CompletedCheck.Verdict.HOLDS, Semantics.INTEGER, "pattern(a,10;0,3;1,2)",
                            new Compiled(List.of(new Compiled.Job("p1.1", "repetition by repeated squaring")),
                                    List.of()),
                            DenseResult.NOT_REQUESTED, List.of(),
                            List.of(Guarantee.PATTERN_FORMAL_READING, Guarantee.FIXED_SPAN_REPEATED_SQUARING), pattern,
                            List.of(),
                            List.of(new ClauseResult("p1.1", ClauseResult.Value.TRUE, true, null, List.of())),
                            Stats.NONE));
                }));
        List<InputFile> network = inputs("net/a.tg", "net/b.tg", "props/n.ctp");
        List<Caveat> caveats = List.of(new Caveat(Guarantee.TG_NOT_KRONOS_PRODUCT, List.of()));
        s.add(new Scenario("check-network-invalid-init", Report.Kind.CHECK, network, List.of("n1"), false,
                (context, env) -> {
                    readAll(context, 3);
                    context.acceptChecks(List.of("n1"));
                    context.modelBuilt(new ModelFacts("system", ModelFacts.Kind.NETWORK, 6, 9, true, true,
                            List.of("a", "b")));
                    context.runCheck("n1", Semantics.INTEGER, caveats, m -> networkHolds("n1"));
                }));
        List<InputFile> odd = inputs("dir with space/été\n\u0007.ctm", "p\"q\\r.ctp");
        s.add(new Scenario("check-escaped-text", Report.Kind.CHECK, odd, List.of(), false, (context, env) -> {
            context.inputRead(0, sha256("odd"));
            context.diagnostic(new Diagnostic(Diagnostic.Severity.WARNING, "W-TG-COUNT", odd.get(0).path(), 3, 1,
                    "line separator, tab\t, quote \", bell \u0007, emoji 😀"));
            context.diagnostic(new Diagnostic(Diagnostic.Severity.ERROR, "E-CTP-ON", odd.get(1).path(), 2, 0,
                    "verdict words in text: HOLDS FAILS"));
            context.reject();
        }));
        return s;
    }

    /** Runs three checks: the first completes, the second runs {@code stop} inside its evaluation. */
    private static void threeChecks(RunContext context, Runnable stop) {
        readAll(context, 2);
        context.acceptChecks(List.of("c1", "c2", "c3"));
        context.modelBuilt(DTG);
        context.runCheck("c1", Semantics.INTEGER, List.of(), m -> holds("c1"));
        context.runCheck("c2", Semantics.INTEGER, List.of(), m -> {
            m.put("states", 3);
            stop.run();
            throw new AssertionError("the evaluation is stopped first");
        });
        throw new AssertionError("the run is stopped first");
    }

    /** The scenarios of {@code replay} reports. */
    static List<Scenario> replayScenarios() {
        List<InputFile> files = inputs("models/d.ctm", "props/p.ctp", "certs/c1.1.ctc", "certs/HOLDS-FAILS.ctc",
                "certs/c2.1.ctc");
        RunContext.CertificateRef first = new RunContext.CertificateRef("certs/c1.1.ctc", sha256("input 2"), "c1",
                "c1.1");
        RunContext.CertificateRef second = new RunContext.CertificateRef("certs/HOLDS-FAILS.ctc", sha256("input 3"),
                "c1", "c1.2");
        RunContext.CertificateRef third = new RunContext.CertificateRef("certs/c2.1.ctc", sha256("input 4"), "c2",
                "c2.1");
        List<String> all = List.of(first.file(), second.file(), third.file());
        List<Scenario> s = new ArrayList<>();
        s.add(new Scenario("replay-all-confirmed", Report.Kind.REPLAY, files, all, false, (context, env) -> {
            readAll(context, 5);
            context.acceptCertificates(List.of(first, second, third));
            context.modelBuilt(DTG);
            context.replay(first, Optional::empty);
            context.replay(second, Optional::empty);
            context.replay(third, Optional::empty);
        }));
        s.add(new Scenario("replay-one-rejected", Report.Kind.REPLAY, files, all, false, (context, env) -> {
            readAll(context, 5);
            context.acceptCertificates(List.of(first, second, third));
            context.modelBuilt(DTG);
            context.replay(first, Optional::empty);
            context.replay(second, () -> Optional.of("a step's duration is outside its edge's interval"));
            context.replay(third, Optional::empty);
        }));
        List<String> onlyFirstCheck = List.of(first.file(), second.file());
        s.add(new Scenario("replay-unselected-check-not-mentioned", Report.Kind.REPLAY, files, onlyFirstCheck, false,
                (context, env) -> {
                    readAll(context, 5);
                    context.acceptCertificates(List.of(first, second));
                    context.modelBuilt(DTG);
                    context.replay(first, Optional::empty);
                    context.replay(second, Optional::empty);
                }));
        s.add(new Scenario("replay-interrupted-before-acceptance", Report.Kind.REPLAY, files, List.of(), false,
                (context, env) -> {
                    context.inputRead(0, sha256("input 0"));
                    env.signal();
                    context.budget().poll();
                }));
        s.add(new Scenario("replay-states-limit-between-replays", Report.Kind.REPLAY, files, all, false,
                (context, env) -> {
                    readAll(context, 5);
                    context.acceptCertificates(List.of(first, second, third));
                    context.modelBuilt(DTG);
                    context.replay(first, Optional::empty);
                    context.budget().claimStates(STATE_LIMIT + 1);
                    throw new AssertionError("the states limit is reached first");
                }));
        s.add(new Scenario("replay-limit-in-model", Report.Kind.REPLAY, files, all, false, (context, env) -> {
            readAll(context, 5);
            context.acceptCertificates(List.of(first, second, third));
            context.budget().claimStates(STATE_LIMIT + 1);
        }));
        return s;
    }
}
