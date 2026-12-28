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

package io.github.joulook.ctphi.replay.internal;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Clause;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.Member;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.PropertyTerm;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.replay.api.WitnessKind;
import io.github.joulook.ctphi.replay.internal.PathReplay.Boundary;
import java.math.BigInteger;

/**
 * Checks what a certificate shows about the run of its path: that the constraint is violated at the
 * position of the trigger, in the way that the witness kind says.
 *
 * <p>Occurrences of an event are numbered from 1 along the run, and an occurrence matches the one of
 * the other event with the same number. So the occurrence that matches the {@code i}-th one comes
 * after a position exactly when fewer than {@code i} have come up to and with that position, and it is
 * at a position when the event occurs there and {@code i} have come. The conditions below compare such
 * counts since the start of the path.
 */
final class WitnessConditions {

    private final DtgDeclaration model;
    private final PropertyTerm constraint;
    private final Certificate certificate;
    private final Reservation storage;
    private final Budget.Meter meter;
    private final int firstEvent;
    private final int secondEvent;

    private Boundary trigger;
    private Boundary decided;
    private Boundary end;

    /**
     * Creates the check of the conditions for one constraint.
     *
     * @param model the model
     * @param constraint an event distance or a clause
     * @param certificate the certificate
     * @param storage takes the bytes of everything made here; the caller closes it
     * @param meter counts the work
     * @throws IllegalArgumentException if the constraint is neither, or uses a name that the model
     *     does not declare
     */
    WitnessConditions(DtgDeclaration model, PropertyTerm constraint, Certificate certificate, Reservation storage,
            Budget.Meter meter) {
        this.model = model;
        this.constraint = constraint;
        this.certificate = certificate;
        this.storage = storage;
        this.meter = meter;
        Name first;
        Name second;
        if (constraint instanceof Member.Sd sd) {
            first = sd.first();
            second = sd.second();
        } else if (constraint instanceof Clause clause) {
            first = clause.e();
            second = clause.f();
        } else {
            throw new IllegalArgumentException("a certificate is for one event distance or one clause, not for "
                    + constraint.keyword());
        }
        firstEvent = StateFormulas.event(model, first);
        secondEvent = StateFormulas.event(model, second);
        if (constraint instanceof Clause clause) {
            requireFormulas(clause);
        }
    }

    private void requireFormulas(Clause clause) {
        StateFormulas formulas = formulas(clause);
        if (clause instanceof Clause.ClauseI invariant) {
            formulas.require(invariant.formula(), false);
        } else if (clause instanceof Clause.ClauseR response) {
            formulas.require(response.trigger(), false);
            formulas.require(response.skip(), false);
            formulas.require(response.left(), true);
            formulas.require(response.target(), false);
        } else if (clause instanceof Clause.ClauseS separation) {
            formulas.require(separation.trigger(), false);
            formulas.require(separation.skip(), false);
        }
    }

    private StateFormulas formulas(Clause clause) {
        return new StateFormulas(model, clause.e(), clause.f(), storage, meter);
    }

    /**
     * Returns the first event of the constraint.
     *
     * @return its number in the model
     */
    int firstEvent() {
        return firstEvent;
    }

    /**
     * Returns the second event of the constraint.
     *
     * @return its number in the model
     */
    int secondEvent() {
        return secondEvent;
    }

    /**
     * Checks that the witness kind belongs to the constraint, and then its conditions in their order.
     *
     * @param path the path, which was checked with success
     * @return the reason for which the certificate is refused, or null if every condition holds
     */
    Reason check(PathReplay path) {
        trigger = path.trigger();
        decided = path.decided();
        end = path.end();
        if (constraint instanceof Member.Sd sd) {
            return distance(sd);
        }
        if (constraint instanceof Clause.ClauseR response) {
            return response(response);
        }
        if (constraint instanceof Clause.ClauseS separation) {
            return separation(separation);
        }
        return invariant((Clause.ClauseI) constraint);
    }

    // ------------------------------------------------------------------ event distance

    private Reason distance(Member.Sd sd) {
        Ext lower = sd.lower().value();
        Ext upper = sd.upper().value();
        return switch (certificate.witness()) {
            case SIMULTANEOUS_OCCURRENCES -> simultaneous(Window.sourceFirst(lower, upper));
            case SOURCE_BEFORE_TARGET, TARGET_TOO_EARLY, TARGET_TOO_LATE, TARGET_MISSING ->
                ordered(true, Window.sourceFirst(lower, upper));
            case TARGET_BEFORE_SOURCE, SOURCE_TOO_EARLY, SOURCE_TOO_LATE, SOURCE_MISSING ->
                ordered(false, Window.targetFirst(lower, upper));
            default -> Reason.WITNESS_KIND;
        };
    }

    private Reason simultaneous(Window allowed) {
        if (!decidedAtTrigger()) {
            return Reason.DECIDED_NOT_TRIGGER;
        }
        if (!occurs(true, trigger) || !occurs(false, trigger)) {
            return Reason.NOT_BOTH_EVENTS;
        }
        if (!trigger.firstCount().equals(trigger.secondCount())) {
            return Reason.DIFFERENT_NUMBERS;
        }
        return allowed.contains(Ext.ZERO) ? Reason.SAME_TIME_ALLOWED : null;
    }

    /**
     * Checks the kinds in which one event occurs at the trigger and its match comes later or never.
     *
     * @param first whether the event at the trigger is the first of the constraint
     * @param allowed the times that the bounds allow in this order
     */
    private Reason ordered(boolean first, Window allowed) {
        WitnessKind kind = certificate.witness();
        boolean orderOnly = kind == WitnessKind.SOURCE_BEFORE_TARGET || kind == WitnessKind.TARGET_BEFORE_SOURCE;
        if (orderOnly && !decidedAtTrigger()) {
            return Reason.DECIDED_NOT_TRIGGER;
        }
        if (!occurs(first, trigger)) {
            return Reason.NO_EVENT_AT_TRIGGER;
        }
        BigInteger number = count(first, trigger);
        boolean match = !first;
        if (count(match, trigger).compareTo(number) >= 0) {
            return Reason.MATCH_NOT_AFTER;
        }
        if (orderOnly) {
            return allowed.isEmpty() ? null : Reason.ORDER_ALLOWED;
        }
        if (allowed.isEmpty()) {
            return Reason.ORDER_EXCLUDED;
        }
        return switch (kind) {
            case TARGET_TOO_EARLY, SOURCE_TOO_EARLY -> {
                if (!isOccurrence(match, number, decided)) {
                    yield Reason.NOT_THE_MATCH;
                }
                yield allowed.isBelow(elapsed()) ? null : Reason.TIME_ALLOWED;
            }
            case TARGET_TOO_LATE, SOURCE_TOO_LATE -> {
                // The match may be at the decided position itself, which is too late already.
                int order = count(match, decided).compareTo(number);
                boolean there = !decidedAtTrigger() && occurs(match, decided);
                if (there ? order > 0 : order >= 0) {
                    yield Reason.MATCH_BEFORE_DECIDED;
                }
                yield allowed.isAbove(elapsed()) ? null : Reason.TIME_ALLOWED;
            }
            default -> never(match, number);
        };
    }

    // ------------------------------------------------------------------ clauses

    private Reason invariant(Clause.ClauseI clause) {
        if (certificate.witness() != WitnessKind.CONDITION_VIOLATED) {
            return Reason.WITNESS_KIND;
        }
        if (!decidedAtTrigger()) {
            return Reason.DECIDED_NOT_TRIGGER;
        }
        return formulas(clause).holds(clause.formula(), trigger, null) ? Reason.CONDITION_TRUE : null;
    }

    private Reason response(Clause.ClauseR clause) {
        WitnessKind kind = certificate.witness();
        boolean atTrigger = kind == WitnessKind.NO_PENDING_TARGET || kind == WitnessKind.VIOLATION_AT_TRIGGER;
        switch (kind) {
            case NO_PENDING_TARGET, VIOLATION_AT_TRIGGER, LEFT_FAILS_BEFORE_TARGET, TARGET_CONDITION_FAILS,
                    TARGET_OUTSIDE_WINDOW, TARGET_NEVER_OCCURS -> { }
            default -> {
                return Reason.WITNESS_KIND;
            }
        }
        if (atTrigger && !decidedAtTrigger()) {
            return Reason.DECIDED_NOT_TRIGGER;
        }
        StateFormulas formulas = formulas(clause);
        if (!formulas.holds(clause.trigger(), trigger, null)) {
            return Reason.TRIGGER_FALSE;
        }
        if (formulas.holds(clause.skip(), trigger, null)) {
            return Reason.SKIP_TRUE;
        }
        // The clause asks for the occurrence of the second event with this number.
        BigInteger number = trigger.firstCount();
        int pending = number.compareTo(trigger.secondCount());
        if (kind == WitnessKind.NO_PENDING_TARGET) {
            return pending < 0 || pending == 0 && !occurs(false, trigger) ? null : Reason.TARGET_PENDING;
        }
        if (kind == WitnessKind.VIOLATION_AT_TRIGGER) {
            if (pending != 0 || !occurs(false, trigger)) {
                return Reason.MATCH_NOT_AT_TRIGGER;
            }
            return formulas.holds(clause.target(), trigger, null) && Window.contains(clause.within(), Ext.ZERO)
                    ? Reason.MATCH_AT_TRIGGER_ALLOWED : null;
        }
        if (pending <= 0) {
            return Reason.NOTHING_PENDING;
        }
        if (kind == WitnessKind.LEFT_FAILS_BEFORE_TARGET) {
            if (decided.secondCount().compareTo(number) >= 0) {
                return Reason.MATCH_BEFORE_DECIDED;
            }
            return formulas.holds(clause.left(), decided, number) ? Reason.LEFT_TRUE : null;
        }
        if (kind == WitnessKind.TARGET_NEVER_OCCURS) {
            return never(false, number);
        }
        if (!isOccurrence(false, number, decided)) {
            return Reason.NOT_THE_MATCH;
        }
        if (kind == WitnessKind.TARGET_CONDITION_FAILS) {
            return formulas.holds(clause.target(), decided, null) ? Reason.TARGET_TRUE : null;
        }
        return Window.contains(clause.within(), elapsed()) ? Reason.TIME_ALLOWED : null;
    }

    private Reason separation(Clause.ClauseS clause) {
        WitnessKind kind = certificate.witness();
        boolean atTrigger = kind == WitnessKind.VIOLATION_AT_TRIGGER;
        if (!atTrigger && kind != WitnessKind.CANDIDATE_INSIDE_WINDOW) {
            return Reason.WITNESS_KIND;
        }
        if (atTrigger && !decidedAtTrigger()) {
            return Reason.DECIDED_NOT_TRIGGER;
        }
        StateFormulas formulas = formulas(clause);
        if (!formulas.holds(clause.trigger(), trigger, null)) {
            return Reason.TRIGGER_FALSE;
        }
        if (formulas.holds(clause.skip(), trigger, null)) {
            return Reason.SKIP_TRUE;
        }
        // The clause forbids the occurrence of the first event with this number in the window.
        BigInteger number = trigger.secondCount();
        int pending = number.compareTo(trigger.firstCount());
        if (atTrigger) {
            if (pending != 0 || !occurs(true, trigger)) {
                return Reason.MATCH_NOT_AT_TRIGGER;
            }
            return Window.contains(clause.within(), Ext.ZERO) ? null : Reason.MATCH_AT_TRIGGER_ALLOWED;
        }
        if (pending <= 0) {
            return Reason.NOTHING_PENDING;
        }
        if (!isOccurrence(true, number, decided)) {
            return Reason.NOT_THE_MATCH;
        }
        return Window.contains(clause.within(), elapsed()) ? null : Reason.TIME_ALLOWED;
    }

    // ------------------------------------------------------------------ positions

    private boolean decidedAtTrigger() {
        return certificate.path().decided() == certificate.path().trigger();
    }

    /** Checks that an occurrence has not come at the decided position and that the event stops there. */
    private Reason never(boolean first, BigInteger number) {
        if (count(first, decided).compareTo(number) >= 0) {
            return Reason.MATCH_BEFORE_DECIDED;
        }
        return count(first, end).equals(count(first, decided)) ? null : Reason.STILL_OCCURS;
    }

    /** Tells whether the occurrence of an event with a given number is at a boundary. */
    private boolean isOccurrence(boolean first, BigInteger number, Boundary boundary) {
        return occurs(first, boundary) && count(first, boundary).equals(number);
    }

    private boolean occurs(boolean first, Boundary boundary) {
        Dtg graph = model.dtg();
        return graph.labelContains(graph.label(boundary.state()), first ? firstEvent : secondEvent);
    }

    private static BigInteger count(boolean first, Boundary boundary) {
        return first ? boundary.firstCount() : boundary.secondCount();
    }

    /** Returns the time from the trigger to the decided position. */
    private Ext elapsed() {
        return Ext.of(new Arithmetic(storage, meter).difference(decided.time(), trigger.time()));
    }
}
