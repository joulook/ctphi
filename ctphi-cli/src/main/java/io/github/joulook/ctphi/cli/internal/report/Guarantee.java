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

import java.util.EnumSet;
import java.util.Set;

/**
 * The stated guarantees and caveats that a report names, each by a stable identifier with a
 * one-sentence plain description.
 *
 * <p>A <em>basis</em> identifier states why a verdict is correct; an <em>evidence</em> identifier
 * states how the certificate of a false clause was built and checked; a <em>caveat</em> qualifies
 * the reading of a result; a <em>dense basis</em> states why a dense-time verdict follows. A
 * guarantee whose argument is not yet part of the published record is <em>pending</em>; reports
 * mark it as such. Each constant lists the places of a report in which it may appear; a constant
 * with none is defined for messages and other outputs, and a report of this schema version never
 * names it.
 */
public enum Guarantee {

    /** See {@link #description()}. */
    DTG_INPUT_EXACT("dtg-input-exact", false, Use.BASIS,
            "For the supported checks, a finite discrete timed graph given as input is checked with its own "
            + "semantics, with events on edges converted to zero-duration steps."),
    /** See {@link #description()}. */
    NETWORK_MODEL("network-model", false, null,
            "ctphi's networks: diagonal-free timed automata with natural-number constants, resets to 0, "
            + "upper-bound invariants, one initial location per component, binary handshakes and shared clocks."),
    /** See {@link #description()}. */
    NETWORK_INTEGER_EXACT("network-integer-exact", false, Use.BASIS,
            "On a network, integer-time verdicts for event-distance constraints and simple clauses are computed "
            + "exactly on its discrete timed graph."),
    /** See {@link #description()}. */
    NETWORK_MEMBER_INTEGER_EXACT("network-member-integer-exact", true, Use.BASIS,
            "On a network with a valid initial state, the class members the tool supports are checked exactly on "
            + "its discrete timed graph; for StrongSync and the zero-jitter members under `reference strict` "
            + "only, such a member's value is unknown when two distinct occurrences of one of its events can "
            + "share a timestamp on a divergent run."),
    /** See {@link #description()}. */
    NETWORK_TICK_SEMANTICS("network-tick-semantics", false, Use.BASIS,
            "A `clauseS` written directly in the property (raw, not generated from a member) on a network is "
            + "decided in the tick semantics only, not in the integer or event-trace semantics."),
    /** See {@link #description()}. */
    COMPOSED_GRAPH_NO_DENSE_VERDICT("composed-graph-no-dense-verdict", false, null,
            "A graph written by `compose` is checked as a graph, so it gets no dense-time verdict even where its "
            + "source network would."),
    /** See {@link #description()}. */
    INVALID_INITIALISATION_CONVENTION("invalid-initialisation-convention", false, Use.BASIS,
            "When no initial state is valid the model has no run; event-trace properties and simple clauses then "
            + "hold, by the stated convention."),
    /** See {@link #description()}. */
    DENSE_CLOSED_NETWORK_EXACT("dense-closed-network-exact", false, Use.BASIS_AND_DENSE,
            "On a closed network, the integer verdict of an event-distance constraint, or of a conjunction of "
            + "them, is also the dense-time verdict."),
    /** See {@link #description()}. */
    DENSE_BOOLEAN_COMBINATION("dense-boolean-combination", true, Use.BASIS_AND_DENSE,
            "On a closed network, a Boolean combination, at system level, of event-distance verdicts has the "
            + "same verdict in dense time as in integer time."),
    /** See {@link #description()}. */
    INTEGER_FAILS_IS_DENSE_FAILS("integer-fails-is-dense-fails", true, Use.BASIS_AND_DENSE,
            "On a network with a valid initial state, if a combination built with only conjunction and "
            + "disjunction from supported event-trace members and simple clauses (not raw `clauseS` in tick "
            + "semantics) fails in integer time, it also fails in dense time."),
    /** See {@link #description()}. */
    SD_OBSERVER_EXACT("sd-observer-exact", false, Use.BASIS,
            "Event-distance constraints are decided exactly by a one-counter observer and weighted grammar "
            + "queries."),
    /** See {@link #description()}. */
    SD_CONJUNCTION("sd-conjunction", false, Use.BASIS,
            "A conjunction of event-distance constraints holds exactly when each of them holds."),
    /** See {@link #description()}. */
    SIMPLE_CLAUSE_OBSERVER_EXACT("simple-clause-observer-exact", false, Use.BASIS,
            "`clauseI` and `clauseR`, and Boolean combinations of them, are decided exactly by the observer."),
    /** See {@link #description()}. */
    ONE_SIDED_S_CLAUSE_OBSERVER_EXACT("one-sided-s-clause-observer-exact", false, Use.BASIS,
            "A `clauseS` whose window is one-sided is decided exactly by the observer."),
    /** See {@link #description()}. */
    OBSERVER_COUNTEREXAMPLE_CERTIFICATE("observer-counterexample-certificate", true, Use.EVIDENCE,
            "For a clause or event-distance constraint found false by the observer, including the exact "
            + "labelling route, which runs the observer to obtain its evidence, the tool builds a counterexample "
            + "run in compressed form."),
    /** See {@link #description()}. */
    COMPRESSED_CERTIFICATE_CHECKING("compressed-certificate-checking", true, Use.EVIDENCE,
            "The independent checker confirms a compressed counterexample run, including its repeated segments, "
            + "without expanding it."),
    /** See {@link #description()}. */
    LAG_BOUNDED_LABELLING_EXACT("lag-bounded-labelling-exact", false, Use.BASIS,
            "For `clauseI` and `clauseR`, labelling with the exact lag bound of each event pair decides the "
            + "clause exactly; when no finite bound exists the observer decides it."),
    /** See {@link #description()}. */
    BUDGETED_LABELLING_THREE_VALUED("budgeted-labelling-three-valued", true, Use.BASIS,
            "For `clauseI` and `clauseR` with a user budget below the exact lag bound, labelling gives true, "
            + "false or unknown, and unknown is never reported as true or false."),
    /** See {@link #description()}. */
    BUDGETED_LABELLING_CERTIFICATE("budgeted-labelling-certificate", true, Use.EVIDENCE,
            "For a clause found false under a user budget, the counterexample is a path of the bounded-lag "
            + "witness graph, projected to the model, closed by a divergent tail and written in compressed "
            + "form."),
    /** See {@link #description()}. */
    NETWORK_CERTIFICATE_REPLAY("network-certificate-replay", false, Use.EVIDENCE,
            "A counterexample on the composed graph of a network is replayed on the network with exact clock "
            + "values; checking one iteration of its loop shows that the loop can be repeated forever."),
    /** See {@link #description()}. */
    KLEENE_COMBINATION("kleene-combination", false, Use.BASIS,
            "With `kleene`, or above the limit on unknown clause values, the Boolean combination is evaluated in "
            + "three-valued logic; it may give unknown where an exhaustive evaluation would decide."),
    /** See {@link #description()}. */
    DECIDED_FOR_ALL_UNKNOWN_VALUES("decided-for-all-unknown-values", false, Use.BASIS,
            "Some parts of the property have unknown values, and the verdict is the same for every value those "
            + "parts could take."),
    /** See {@link #description()}. */
    ALL_RUNS_LABELLING_PROBE("all-runs-labelling-probe", false, null,
            "All-runs labelling that relies on a cited external result; reported as a probe."),
    /** See {@link #description()}. */
    RANK_OBLIGATION_REWRITING("rank-obligation-rewriting", false, Use.BASIS,
            "Conjunctions of rank obligations within the supported fragment (no three-stream conjuncts) are "
            + "rewritten into equivalent `clauseI`, `clauseR` and `clauseS` clauses, which are then decided."),
    /** See {@link #description()}. */
    ORDER_AS_CLAUSE("order-as-clause", false, Use.BASIS, "Order(a,b) is checked as an equivalent clause."),
    /** See {@link #description()}. */
    STRONG_SYNC_AS_CLAUSE("strong-sync-as-clause", false, Use.BASIS,
            "StrongSync is checked as an equivalent clause; under `reference strict` this needs distinct "
            + "timestamps for distinct occurrences."),
    /** See {@link #description()}. */
    ONE_SIDED_OBLIGATION_AS_CLAUSE("one-sided-obligation-as-clause", false, Use.BASIS,
            "A one-sided obligation `oblig(e->f,J)` is checked as an equivalent clause."),
    /** See {@link #description()}. */
    REACTION_AS_CLAUSE("reaction-as-clause", false, Use.BASIS,
            "Reaction with its index form is checked as one equivalent clause."),
    /** See {@link #description()}. */
    CARDINALITY_AS_OBLIGATION("cardinality-as-obligation", false, Use.BASIS,
            "A cardinality constraint is checked as a one-sided obligation over all times."),
    /** See {@link #description()}. */
    INSYNC_INDEX_CARDINALITIES("insync-index-cardinalities", false, Use.BASIS,
            "InSync with unbounded tolerance or one stream reduces to cardinality constraints."),
    /** See {@link #description()}. */
    DISTINCT_EVENT_TIMESTAMPS_REQUIRED("distinct-event-timestamps-required", false, Use.CAVEAT,
            "For StrongSync and the zero-jitter members under `reference strict`, distinct occurrences of each of "
            + "their events must have distinct timestamps; the tool checks this first, once per event; where the "
            + "check fails, each member that needs it has an unknown value, and the property is unknown unless "
            + "the rest of it decides the answer. No other check has this condition. Parameter: the event."),
    /** See {@link #description()}. */
    FIXED_SPAN_REPEATED_SQUARING("fixed-span-repeated-squaring", false, Use.BASIS,
            "Repeat, Arbitrary and Burst are decided exactly by repeated squaring over min-plus and max-plus "
            + "matrices."),
    /** See {@link #description()}. */
    FIXED_SPAN_CERTIFICATE("fixed-span-certificate", true, Use.EVIDENCE,
            "For a fixed-span constraint found false, the counterexample run is given in compressed form, for "
            + "the independent checker to confirm."),
    /** See {@link #description()}. */
    ZERO_JITTER_MEMBERS("zero-jitter-members", false, Use.BASIS,
            "Zero-jitter Repetition, Sporadic and Periodic are checked as equivalent fixed-span constraints; "
            + "under `reference strict` this needs distinct timestamps for distinct occurrences."),
    /** See {@link #description()}. */
    PATTERN_FORMAL_READING("pattern-formal-reading", false, Use.BASIS_AND_CAVEAT,
            "Pattern is decided in its formal reading as a repetition, which is vacuous in the reference; the "
            + "intended reading is open."),
    /** See {@link #description()}. */
    CAUSAL_FIXED_K("causal-fixed-k", false, Use.BASIS,
            "On register graphs in the global mode, with a fixed number of registers, the supported causal "
            + "checks (EC alone or with Reaction, Age, OutSync or InSync) are decided exactly in identity "
            + "semantics."),
    /** See {@link #description()}. */
    CAUSAL_CERTIFICATE("causal-certificate", true, Use.EVIDENCE,
            "For a causal clause found false, the counterexample is an abstract run with a recipe for concrete "
            + "register values, which the independent checker realises and confirms."),
    /** See {@link #description()}. */
    CAUSAL_IDENTITY_VIA_GLOBAL("causal-identity-via-global", false, Use.BASIS,
            "In pool mode with at least 2k values, and in local mode, causal checks in identity semantics are "
            + "decided through the global mode (k registers)."),
    /** See {@link #description()}. */
    RAW_NAME_REACTION("raw-name-reaction", false, Use.BASIS,
            "Name-local Reaction on raw register names is decided in local mode, or in pool mode with at least "
            + "2k+1 values (k registers)."),
    /** See {@link #description()}. */
    INCARNATION_REACTION_PROBE("incarnation-reaction-probe", false, null,
            "Incarnation-aware Reaction, decided by a pseudo-polynomial procedure; reported as a probe."),
    /** See {@link #description()}. */
    RD_LOGIC_PROBE("rd-logic-probe", false, null,
            "The general logic on register graphs, decided by a pseudo-polynomial procedure; reported as a "
            + "probe."),
    /** See {@link #description()}. */
    TG_NOT_KRONOS_PRODUCT("tg-not-kronos-product", false, Use.CAVEAT,
            "A `.tg` input is read as a network of the network model, not as Kronos's product composition.");

    /** The places of a report in which a guarantee may appear. */
    public enum Place {
        /** The basis of a verdict. */
        BASIS,
        /** The basis of a dense-time verdict. */
        DENSE_BASIS,
        /** The evidence of a certified false clause. */
        EVIDENCE,
        /** The caveats of a check. */
        CAVEAT
    }

    /** The combinations of places used by the constants above. */
    private enum Use {
        BASIS(Place.BASIS),
        BASIS_AND_DENSE(Place.BASIS, Place.DENSE_BASIS),
        BASIS_AND_CAVEAT(Place.BASIS, Place.CAVEAT),
        EVIDENCE(Place.EVIDENCE),
        CAVEAT(Place.CAVEAT);

        private final Set<Place> places;

        Use(Place first, Place... rest) {
            this.places = EnumSet.of(first, rest);
        }
    }

    private final String id;
    private final boolean pending;
    private final Set<Place> places;
    private final String description;

    Guarantee(String id, boolean pending, Use use, String description) {
        this.id = id;
        this.pending = pending;
        this.places = use == null ? EnumSet.noneOf(Place.class) : use.places;
        this.description = description;
    }

    /**
     * Returns the identifier, as printed in reports.
     *
     * @return lower-case words joined by hyphens
     */
    public String id() {
        return id;
    }

    /**
     * Returns whether the guarantee is pending; reports mark a pending guarantee wherever they name it.
     *
     * @return {@code true} if pending
     */
    public boolean pending() {
        return pending;
    }

    /**
     * Returns whether a report of this schema version may name this guarantee in {@code place}.
     *
     * @param place a place of a report
     * @return {@code true} if allowed there
     * @throws NullPointerException if {@code place} is null
     */
    public boolean allowedIn(Place place) {
        if (place == null) {
            throw new NullPointerException("place");
        }
        return places.contains(place);
    }

    /**
     * Returns the one-sentence plain description.
     *
     * @return the description
     */
    public String description() {
        return description;
    }
}
