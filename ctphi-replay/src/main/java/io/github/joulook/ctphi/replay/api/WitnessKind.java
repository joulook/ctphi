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

package io.github.joulook.ctphi.replay.api;

/**
 * What a certificate claims to show about its run: the kinds of violation, by the names that a
 * certificate file uses. The first nine are for an event distance {@code sd(a, b, l, u)}, with the
 * source {@code a} and the target {@code b}; the others are for the clauses. The page
 * {@code docs/schema/ctphi-certificate-1.md} gives the conditions of each.
 */
public enum WitnessKind {

    /** Two matching occurrences come at the same time, which the bounds do not allow. */
    SIMULTANEOUS_OCCURRENCES("simultaneous-occurrences"),
    /** A target comes after its source or never, and the bounds allow no distance in this order. */
    SOURCE_BEFORE_TARGET("source-before-target"),
    /** A source comes after its target or never, and the bounds allow no distance in this order. */
    TARGET_BEFORE_SOURCE("target-before-source"),
    /** A target follows its source too early. */
    TARGET_TOO_EARLY("target-too-early"),
    /** When the time allowed after a source is over, its target has not come. */
    TARGET_TOO_LATE("target-too-late"),
    /** The target of a source never comes. */
    TARGET_MISSING("target-missing"),
    /** A source follows its target too early. */
    SOURCE_TOO_EARLY("source-too-early"),
    /** When the time allowed after a target is over, its source has not come. */
    SOURCE_TOO_LATE("source-too-late"),
    /** The source of a target never comes. */
    SOURCE_MISSING("source-missing"),
    /** The condition of a {@code clauseI} does not hold. */
    CONDITION_VIOLATED("condition-violated"),
    /** At the trigger of a {@code clauseR} no matching occurrence is there or can still come. */
    NO_PENDING_TARGET("no-pending-target"),
    /** The matching occurrence at the trigger itself violates a {@code clauseR} or {@code clauseS}. */
    VIOLATION_AT_TRIGGER("violation-at-trigger"),
    /** The left condition of a {@code clauseR} fails before the matching occurrence. */
    LEFT_FAILS_BEFORE_TARGET("left-fails-before-target"),
    /** The matching occurrence of a {@code clauseR} does not satisfy the target condition. */
    TARGET_CONDITION_FAILS("target-condition-fails"),
    /** The matching occurrence of a {@code clauseR} comes at a time outside the window. */
    TARGET_OUTSIDE_WINDOW("target-outside-window"),
    /** The matching occurrence of a {@code clauseR} never comes. */
    TARGET_NEVER_OCCURS("target-never-occurs"),
    /** The matching occurrence of a {@code clauseS} comes at a time inside the forbidden window. */
    CANDIDATE_INSIDE_WINDOW("candidate-inside-window");

    private final String publicName;

    WitnessKind(String publicName) {
        this.publicName = publicName;
    }

    /**
     * Returns the name of the kind in certificate files and messages.
     *
     * @return the name, lower-case words joined with hyphens
     */
    public String publicName() {
        return publicName;
    }
}
