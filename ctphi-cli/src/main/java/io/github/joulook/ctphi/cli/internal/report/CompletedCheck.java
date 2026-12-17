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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The record of a selected check whose evaluation completed with a verdict.
 *
 * <p>Besides the checks on each component, the record enforces how the parts agree:
 *
 * <ul>
 *   <li>the unknown reasons are given exactly for UNKNOWN: at most one of each kind, a budget
 *       reason first; an UNKNOWN check with a clause of value {@code ?} has a budget reason, whose
 *       clauses are exactly those clauses, in order, and whose pairs are compiled pairs with an
 *       insufficient budget; an UNKNOWN check with a failed precheck has a distinct-timestamps
 *       reason, whose events are exactly the failed events, in the order of the prechecks; a
 *       decided check may have a failed precheck, and then has no reason;
 *   <li>the caveat {@link Guarantee#DISTINCT_EVENT_TIMESTAMPS_REQUIRED} is stated exactly when
 *       the check has prechecks, and lists exactly their events, in order;
 *   <li>clauses and prechecks name distinct compiled jobs; prechecks are about distinct events;
 *   <li>a check with prechecks has no dense HOLDS and never rests on
 *       {@link Guarantee#DENSE_CLOSED_NETWORK_EXACT};
 *   <li>the basis lists only what the obtained values rest on: a member whose precheck failed
 *       contributes nothing to it, and its jobs have no clause; a HOLDS or FAILS with a clause of
 *       value {@code ?} or a failed precheck rests on
 *       {@link Guarantee#DECIDED_FOR_ALL_UNKNOWN_VALUES}, and no other verdict does; so the basis
 *       is empty only for an UNKNOWN verdict without clauses.
 * </ul>
 *
 * @param id the check id
 * @param verdict the verdict
 * @param semantics the semantics of the verdict
 * @param property the property of the check, as written in the property file
 * @param compiled what the check was compiled into
 * @param dense the dense-time result
 * @param unknownReasons every reason that contributed an unknown value; empty exactly when the
 *     verdict is not UNKNOWN
 * @param basis the guarantees the verdict rests on, allowed in {@link Guarantee.Place#BASIS}, each
 *     once; empty only for an UNKNOWN verdict without clauses
 * @param caveats the caveats of the check, each identifier once
 * @param prechecks the distinct-timestamps prechecks of the check, in order
 * @param clauses the values of the clauses
 * @param stats the measurements of the check
 */
public record CompletedCheck(String id, Verdict verdict, Semantics semantics, String property, Compiled compiled,
        DenseResult dense, List<UnknownReason> unknownReasons, List<Guarantee> basis, List<Caveat> caveats,
        List<Precheck> prechecks, List<ClauseResult> clauses, Stats stats) implements CheckRecord {

    /** The verdicts of a check. */
    public enum Verdict {
        /** The property holds. */
        HOLDS,
        /** The property fails. */
        FAILS,
        /** The check could not decide the property in the requested semantics. */
        UNKNOWN
    }

    /**
     * Checks the components and copies the lists.
     *
     * @param id the check id
     * @param verdict the verdict
     * @param semantics the semantics of the verdict
     * @param property the property of the check, as written in the property file
     * @param compiled what the check was compiled into
     * @param dense the dense-time result
     * @param unknownReasons every reason that contributed an unknown value; empty exactly when the
     *     verdict is not UNKNOWN
     * @param basis the guarantees the verdict rests on, allowed in {@link Guarantee.Place#BASIS},
     *     each once; empty only for an UNKNOWN verdict without clauses
     * @param caveats the caveats of the check, each identifier once
     * @param prechecks the distinct-timestamps prechecks of the check, in order
     * @param clauses the values of the clauses
     * @param stats the measurements of the check
     * @throws NullPointerException if a component is null, or a list holds a null element
     * @throws IllegalArgumentException if a rule above is broken, the basis is empty otherwise, holds a
     *     guarantee that is not a basis or repeats one, a caveat identifier repeats, or the basis
     *     holds {@link Guarantee#PATTERN_FORMAL_READING} but the caveats do not
     */
    public CompletedCheck {
        Args.nonNull(id, "id");
        Args.nonNull(verdict, "verdict");
        Args.nonNull(semantics, "semantics");
        Args.nonNull(property, "property");
        Args.nonNull(compiled, "compiled");
        Args.nonNull(dense, "dense");
        unknownReasons = Args.copy(unknownReasons, "unknownReasons");
        basis = Args.copy(basis, "basis");
        caveats = Args.copy(caveats, "caveats");
        prechecks = Args.copy(prechecks, "prechecks");
        clauses = Args.copy(clauses, "clauses");
        Args.nonNull(stats, "stats");
        if (basis.isEmpty() && (verdict != Verdict.UNKNOWN || !clauses.isEmpty())) {
            throw new IllegalArgumentException("a verdict states its basis, unless it is UNKNOWN with no "
                    + "obtained value");
        }
        for (Guarantee guarantee : basis) {
            if (!guarantee.allowedIn(Guarantee.Place.BASIS)) {
                throw new IllegalArgumentException(guarantee.id() + " is not a basis");
            }
        }
        Args.distinct(basis, "the basis");
        Caveat.requireDistinctIds(caveats);
        if (basis.contains(Guarantee.PATTERN_FORMAL_READING)
                && caveats.stream().noneMatch(caveat -> caveat.id() == Guarantee.PATTERN_FORMAL_READING)) {
            throw new IllegalArgumentException("a verdict that rests on pattern-formal-reading states it as a caveat");
        }
        Set<String> jobs = new HashSet<>();
        compiled.jobs().forEach(job -> jobs.add(job.job()));
        Set<String> named = new HashSet<>();
        List<String> unknownClauses = new ArrayList<>();
        for (ClauseResult clause : clauses) {
            if (!jobs.contains(clause.job()) || !named.add(clause.job())) {
                throw new IllegalArgumentException("a clause names a compiled job that no other clause names");
            }
            if (clause.value() == ClauseResult.Value.UNKNOWN) {
                unknownClauses.add(clause.job());
            }
        }
        List<String> events = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (Precheck precheck : prechecks) {
            if (!jobs.contains(precheck.job()) || !named.add(precheck.job())) {
                throw new IllegalArgumentException("a precheck names a compiled job that no clause or other "
                        + "precheck names");
            }
            events.add(precheck.event());
            if (precheck.result() == Precheck.Result.FAILED) {
                failed.add(precheck.event());
            }
        }
        Args.distinct(events, "the events of the prechecks");
        if (!prechecks.isEmpty() && (dense.status() == DenseResult.Status.HOLDS
                || basis.contains(Guarantee.DENSE_CLOSED_NETWORK_EXACT)
                || dense.basis().contains(Guarantee.DENSE_CLOSED_NETWORK_EXACT))) {
            throw new IllegalArgumentException("a check with prechecks has no dense HOLDS and no basis "
                    + Guarantee.DENSE_CLOSED_NETWORK_EXACT.id());
        }
        List<Caveat> timestamps = caveats.stream()
                .filter(caveat -> caveat.id() == Guarantee.DISTINCT_EVENT_TIMESTAMPS_REQUIRED).toList();
        if (prechecks.isEmpty() ? !timestamps.isEmpty()
                : timestamps.isEmpty() || !timestamps.get(0).events().equals(events)) {
            throw new IllegalArgumentException("the caveat " + Guarantee.DISTINCT_EVENT_TIMESTAMPS_REQUIRED.id()
                    + " is stated exactly for a check with prechecks, with their events");
        }
        boolean unknownEntered = !unknownClauses.isEmpty() || !failed.isEmpty();
        boolean decidedOverUnknown = verdict != Verdict.UNKNOWN && unknownEntered;
        if (basis.contains(Guarantee.DECIDED_FOR_ALL_UNKNOWN_VALUES) != decidedOverUnknown) {
            throw new IllegalArgumentException("a decided verdict with a clause of value ? or a failed precheck rests "
                    + "on " + Guarantee.DECIDED_FOR_ALL_UNKNOWN_VALUES.id() + ", and no other verdict does");
        }
        requireReasons(verdict, unknownReasons, compiled, unknownClauses, failed);
    }

    private static void requireReasons(Verdict verdict, List<UnknownReason> reasons, Compiled compiled,
            List<String> unknownClauses, List<String> failed) {
        if (reasons.isEmpty() == (verdict == Verdict.UNKNOWN)) {
            throw new IllegalArgumentException("reasons are given for an unknown verdict, and only for it");
        }
        if (verdict != Verdict.UNKNOWN) {
            return;
        }
        UnknownReason.Budget budget = null;
        UnknownReason.DistinctTimestamps timestamps = null;
        for (UnknownReason reason : reasons) {
            if (reason instanceof UnknownReason.Budget b && budget == null && timestamps == null) {
                budget = b;
            } else if (reason instanceof UnknownReason.DistinctTimestamps t && timestamps == null) {
                timestamps = t;
            } else {
                throw new IllegalArgumentException("each kind of reason is given once, the budget first");
            }
        }
        if ((budget != null || !unknownClauses.isEmpty())
                && (budget == null || !budget.clauses().equals(unknownClauses))) {
            throw new IllegalArgumentException("clauses with the value ? are stated as a budget reason, all of them");
        }
        if (budget != null) {
            Set<UnknownReason.EventPair> insufficient = new HashSet<>();
            for (Compiled.Pair pair : compiled.pairs()) {
                if (Boolean.FALSE.equals(pair.budgetSufficient())) {
                    insufficient.add(new UnknownReason.EventPair(pair.first(), pair.second()));
                }
            }
            if (!insufficient.containsAll(budget.pairs())) {
                throw new IllegalArgumentException("a budget reason names compiled pairs whose budget was not "
                        + "sufficient");
            }
        }
        if ((timestamps != null || !failed.isEmpty())
                && (timestamps == null || !timestamps.events().equals(failed))) {
            throw new IllegalArgumentException("failed prechecks of an unknown verdict are stated as a reason, "
                    + "with exactly the failed events");
        }
    }

    /**
     * Returns the pending guarantees of this record: the pending guarantees of its basis, then of
     * its dense-time basis, then the pending evidence of its clauses, each once, in order of first
     * appearance.
     *
     * @return the pending guarantees
     */
    public List<Guarantee> pending() {
        Set<Guarantee> pending = new LinkedHashSet<>();
        List<Guarantee> stated = new ArrayList<>(basis);
        stated.addAll(dense.basis());
        for (Guarantee guarantee : stated) {
            if (guarantee.pending()) {
                pending.add(guarantee);
            }
        }
        for (ClauseResult clause : clauses) {
            for (Guarantee guarantee : clause.evidence()) {
                if (guarantee.pending()) {
                    pending.add(guarantee);
                }
            }
        }
        return List.copyOf(pending);
    }

    /**
     * Returns whether a FAILS verdict is certified: {@code true} when some false clause decides it,
     * since every such clause carries a certificate confirmed by the independent checker, and
     * {@code false} (not certified) when no false clause decides it. Other verdicts are neither.
     *
     * @return {@code true} or {@code false} for FAILS; {@code null} for HOLDS and UNKNOWN
     */
    public Boolean certified() {
        if (verdict != Verdict.FAILS) {
            return null;
        }
        for (ClauseResult clause : clauses) {
            if (clause.decides() && clause.value() == ClauseResult.Value.FALSE) {
                return true;
            }
        }
        return false;
    }
}
