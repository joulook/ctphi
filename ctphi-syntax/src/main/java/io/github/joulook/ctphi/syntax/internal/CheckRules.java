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

package io.github.joulook.ctphi.syntax.internal;

import io.github.joulook.ctphi.core.api.BooleanFormula;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Check;
import io.github.joulook.ctphi.core.api.CheckOption;
import io.github.joulook.ctphi.core.api.Clause;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.Interval;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Literal;
import io.github.joulook.ctphi.core.api.Member;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.core.api.Position;
import io.github.joulook.ctphi.core.api.PropertyTerm;
import io.github.joulook.ctphi.core.api.Reservation;
import io.github.joulook.ctphi.core.api.StateAtom;
import io.github.joulook.ctphi.syntax.internal.accounting.Estimates;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The static checks of a property file that need that file only, run on its checks once the file
 * is parsed. Each diagnostic goes to the sink when it is found. The map and the sets these checks
 * keep are accounted by {@link Estimates#MAP_ENTRY} or {@link Estimates#SET_ENTRY} per entry and
 * {@link Estimates#TABLE_ALLOWANCE} once per map or set, each family through one charging method:
 * the check names and the error flags for the whole file, the sets of option names and of budget
 * pairs for one check, and the set of events for one {@code strongsync} member.
 *
 * <p>An occurrence of a reserved word has its diagnostic of reading and gets no other here.
 */
final class CheckRules implements AutoCloseable {

    /**
     * What the members must say about their events, by family: the members whose events must
     * differ, and {@code strongsync}, whose events must be at least two and all different. Every
     * other member accepts a repeated event, with the meaning its definition gives it: the rank
     * items with a self-pair, {@code age_idx} over one event, {@code insync_idx} with a repeated
     * source or the response among the sources, and the causal members. Members of one event
     * have nothing to repeat.
     */
    private enum Family {
        /** Two events that must differ. */
        TWO_DIFFERENT,
        /** At least two events, all different. */
        ALL_DIFFERENT
    }

    /** The members of the families with a rule, by type. */
    private static final Map<Class<?>, Family> FAMILIES = Map.of(
            Member.Sd.class, Family.TWO_DIFFERENT,
            Member.Order.class, Family.TWO_DIFFERENT,
            Member.ReactionIdx.class, Family.TWO_DIFFERENT,
            Member.StrongSync.class, Family.ALL_DIFFERENT);

    private final String file;
    private final DiagnosticSink sink;
    private final Reservation names;
    private final Reservation scratch;
    /** Counts the work of the checks: one unit per check, option, node, event and span. */
    private final Budget.Meter meter;
    private final Map<String, Long> checkLines = new HashMap<>();

    /** The name of the check being checked. */
    private String check;
    /** Whether the check being checked has an error of its own so far. */
    private boolean failed;

    /**
     * Creates the checks of one file.
     *
     * @param file the path of the file, as given on the command line
     * @param budget the budget that accounts the sets
     * @param sink takes the diagnostics
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if the deadline has passed
     */
    CheckRules(String file, Budget budget, DiagnosticSink sink) {
        this.file = file;
        this.sink = sink;
        this.meter = budget.meter();
        Reservation first = budget.reserve(0);
        boolean made = false;
        try {
            chargeCheckNames(first, Estimates.TABLE_ALLOWANCE);
            this.scratch = budget.reserve(0);
            this.names = first;
            made = true;
        } finally {
            if (!made) {
                first.close();
            }
        }
    }

    /**
     * Checks the checks of the file, in file order.
     *
     * @param checks the checks as read
     * @return for each check, whether it has an error: a reserved word as a name, or an error
     *     here; a warning is not one
     * @throws LimitExceeded if the sets exceed the memory limit, or the sink cannot keep a
     *     diagnostic
     */
    boolean[] apply(List<CtpParser.Read> checks) {
        // The array of flags, one byte per check after its header, kept with the check names
        // until the rules are closed.
        names.add(Estimates.ARRAY_HEADER + checks.size());
        boolean[] hasError = new boolean[checks.size()];
        for (int i = 0; i < hasError.length; i++) {
            meter.tick();
            CtpParser.Read read = checks.get(i);
            hasError[i] = !check(read.check()) | read.reserved();
        }
        return hasError;
    }

    /** Gives back the accounting of the sets. */
    @Override
    public void close() {
        names.close();
        scratch.close();
    }

    // ------------------------------------------------------------------ one check

    /** Checks one check; returns whether it has no error here. */
    private boolean check(Check tree) {
        Name id = tree.id();
        check = id.text();
        failed = false;
        Long first = checkLines.get(check);
        if (first != null) {
            error(id, Messages.CTP_CHECK_DUP, Messages.checkTwice(check, first));
        } else {
            chargeCheckNames(names, Estimates.MAP_ENTRY);
            checkLines.put(check, id.position().line());
        }
        try {
            boolean prechecked = false;
            boolean reactionLocal = false;
            BooleanFormula<PropertyTerm> formula = tree.formula();
            for (int node = 0; node < formula.size(); node++) {
                meter.tick();
                if (formula.operator(node) == BooleanFormula.Operator.ATOM) {
                    PropertyTerm term = formula.atom(node);
                    term(term);
                    prechecked |= term instanceof Member.StrongSync || term instanceof Member.Repetition0
                            || term instanceof Member.Sporadic0 || term instanceof Member.Periodic0;
                    reactionLocal |= term instanceof Member.ReactionLocal;
                }
            }
            CheckOption.Names names = options(tree.options(), prechecked);
            names(names, reactionLocal, formula);
        } finally {
            scratch.remove(scratch.accountedBytes());
        }
        return !failed;
    }

    /**
     * Checks the options: each at most once, a budget at most once per unordered pair and over
     * two different events, and the options that act only together with another choice. The first
     * of a repeated option is the effective one, and a refused option is no source of unknown
     * values.
     */
    private CheckOption.Names options(List<CheckOption> options, boolean prechecked) {
        Set<String> given = new HashSet<>();
        CheckOption.Names names = null;
        Set<String> pairs = new HashSet<>();
        chargeOptionSets(2 * Estimates.TABLE_ALLOWANCE);
        CheckOption.Backend backend = null;
        CheckOption.Reference reference = null;
        CheckOption firstBudget = null;
        boolean budgetKept = false;
        CheckOption lms = null;
        CheckOption kleene = null;
        for (CheckOption option : options) {
            meter.tick();
            if (option instanceof CheckOption.LabellingBudget budget) {
                firstBudget = firstBudget == null ? budget : firstBudget;
                String e = budget.e().text();
                String f = budget.f().text();
                // Every written pair is keyed, an equal one included, and the repeat is tested
                // first: a repeated pair gets only that it is given twice. The key is charged from
                // the two lengths before it is made; the sets' charges are given back after the check.
                chargeOptionSets(pairBytes(e.length(), f.length()));
                String key = pairKey(e, f);
                if (!pairs.add(key)) {
                    error(budget.position(), Messages.CTP_OPTION, Messages.budgetTwice(check, e, f));
                } else if (e.equals(f)) {
                    error(budget.position(), Messages.CTP_OPTION, Messages.budgetPair(check));
                } else {
                    // A budget with a reserved word in it has an error of its own: it stays the
                    // effective budget of its pair, but is no source of unknown values.
                    budgetKept |= !Parser.isReserved(budget.e()) && !Parser.isReserved(budget.f());
                }
            } else if (!addOptionName(given, option.keyword())) {
                error(option.position(), Messages.CTP_OPTION, Messages.optionTwice(check, option.keyword()));
            } else if (option instanceof CheckOption.Backend first) {
                backend = first;
            } else if (option instanceof CheckOption.Reference first) {
                reference = first;
            } else if (option instanceof CheckOption.Lms) {
                lms = option;
            } else if (option instanceof CheckOption.Kleene) {
                kleene = option;
            } else if (option instanceof CheckOption.Names first) {
                names = first;
            }
        }
        boolean labelling = backend != null && backend.engine() != CheckOption.Backend.Engine.OBS;
        if (firstBudget != null && !labelling) {
            error(firstBudget.position(), Messages.CTP_OPTION_CONTEXT, Messages.needsLabelling(check, "budget"));
        }
        if (lms != null && !labelling) {
            error(lms.position(), Messages.CTP_OPTION_CONTEXT, Messages.needsLabelling(check, "lms"));
        }
        boolean strict = reference != null && reference.mode() == CheckOption.Reference.Mode.STRICT;
        if (kleene != null && !(budgetKept && labelling) && !(strict && prechecked)) {
            error(kleene.position(), Messages.CTP_OPTION_CONTEXT, Messages.kleeneWithoutUnknowns(check));
        }
        return names;
    }

    /**
     * Checks the raw names: {@code names raw} acts only on {@code reaction_local} and admits no
     * other causal member, and {@code reaction_local} needs {@code names raw}; a check without
     * {@code names raw} gets one diagnostic, at its first {@code reaction_local}. These rules
     * depend only on the text of the check, not on its model.
     *
     * @param names the effective {@code names} option, or null if there is none
     * @param reactionLocal whether the formula has a {@code reaction_local} member
     * @param formula the formula
     */
    private void names(CheckOption.Names names, boolean reactionLocal, BooleanFormula<PropertyTerm> formula) {
        boolean raw = names != null && names.mode() == CheckOption.Names.Mode.RAW;
        if (raw && !reactionLocal) {
            error(names.position(), Messages.CTP_OPTION_CONTEXT, Messages.rawNamesOnlyForReactionLocal(check));
            return;
        }
        if (!reactionLocal) {
            return;
        }
        Position firstLocal = null;
        for (int node = 0; node < formula.size(); node++) {
            meter.tick();
            if (formula.operator(node) != BooleanFormula.Operator.ATOM) {
                continue;
            }
            PropertyTerm term = formula.atom(node);
            boolean local = term instanceof Member.ReactionLocal;
            if (raw && !local && isCausal(term)) {
                error(term.position(), Messages.CTP_OPTION_CONTEXT,
                        Messages.needsIdentityNames(check, ((Member) term).keyword()));
            } else if (!raw && local && (firstLocal == null || before(term.position(), firstLocal))) {
                firstLocal = term.position();
            }
        }
        if (firstLocal != null) {
            error(firstLocal, Messages.CTP_OPTION_CONTEXT, Messages.reactionLocalNeedsRawNames(check));
        }
    }

    /**
     * Returns whether a term is a causal member, which needs an rdtg.
     *
     * @param term the term
     * @return whether it is causal
     */
    private static boolean isCausal(PropertyTerm term) {
        return term instanceof Member.Ec || term instanceof Member.Reaction || term instanceof Member.Age
                || term instanceof Member.Outsync || term instanceof Member.Insync
                || term instanceof Member.ReactionLocal;
    }

    /**
     * Whether a position comes before another in the text.
     *
     * @param a one position
     * @param b the other position
     * @return whether {@code a} is on an earlier line, or on the same line and in an earlier column
     */
    private static boolean before(Position a, Position b) {
        return a.line() < b.line() || a.line() == b.line() && a.column() < b.column();
    }

    /**
     * The key of the unordered pair of the two event names of a budget, equal or not: the same
     * for {@code (e,f)} and {@code (f,e)}.
     *
     * @param e one event name
     * @param f the other event name
     * @return the key
     */
    static String pairKey(String e, String f) {
        return e.compareTo(f) < 0 ? e + ' ' + f : f + ' ' + e;
    }

    /**
     * Returns the bytes accounted for the key of a pair in a set, from the lengths of its two names,
     * so that the key can be charged before it is made: the entry and the characters of the key.
     *
     * @param e the length of one event name
     * @param f the length of the other event name
     * @return the bytes
     * @throws LimitExceeded if the key would be longer than a word may be
     */
    static long pairBytes(int e, int f) {
        long length = (long) e + f + 1;
        if (length > Tokenizer.MAX_LEXEME) {
            throw new LimitExceeded(LimitExceeded.Kind.MEMORY,
                    "the key of a budget pair is longer than " + Tokenizer.MAX_LEXEME + " characters");
        }
        return Estimates.SET_ENTRY + Estimates.string((int) length);
    }

    /** Adds an option name to the set of a check, charged before the insertion it pays for. */
    private boolean addOptionName(Set<String> given, String keyword) {
        chargeOptionSets(Estimates.SET_ENTRY);
        return given.add(keyword);
    }

    /** Charges the map of check names of the file: its allowance, then each entry. */
    private static void chargeCheckNames(Reservation names, long bytes) {
        names.add(bytes);
    }

    /** Charges the two sets of one check, of option names and of budget pairs. */
    private void chargeOptionSets(long bytes) {
        scratch.add(bytes);
    }

    /** Charges the set of events of one {@code strongsync} member. */
    private void chargeEventSet(long bytes) {
        scratch.add(bytes);
    }

    // ------------------------------------------------------------------ members and clauses

    private void term(PropertyTerm term) {
        if (term instanceof Member.Ranks ranks) {
            for (Member.RankItem item : ranks.items()) {
                meter.tick();
                term(item);
            }
            return;
        }
        Family family = FAMILIES.get(term.getClass());
        if (family != null) {
            events(term, family);
        }
        if (term instanceof Member.Sd sd) {
            reversed(sd.keyword(), sd.lower(), sd.upper(), Messages.onlyWithout(sd.first().text(), sd.second().text()));
        } else if (term instanceof Member.ReactionIdx r) {
            reversed(r.keyword(), r.lower(), r.upper(), Messages.neverOccurs(r.stimulus().text()));
        } else if (term instanceof Member.AgeIdx age) {
            reversed(age.keyword(), age.lower(), age.upper(), Messages.neverOccurs(age.response().text()));
        } else if (term instanceof Member.Reaction r) {
            reversed(r.keyword(), r.lower(), r.upper(), Messages.neverOccurs(r.stimulus().text()));
        } else if (term instanceof Member.Age age) {
            reversed(age.keyword(), age.lower(), age.upper(), Messages.neverOccurs(age.response().text()));
        } else if (term instanceof Member.ReactionLocal r) {
            reversed(r.keyword(), r.lower(), r.upper(), Messages.neverOccurs(r.stimulus().text()));
        } else if (term instanceof Member.Rank rank) {
            interval(rank.interval());
        } else if (term instanceof Member.Oblig oblig) {
            interval(oblig.interval());
        } else if (term instanceof Member.Nn nn) {
            interval(nn.interval());
        } else if (term instanceof Member.Repeat r) {
            repetition(r.keyword(), r.lower(), r.upper(), r.step());
        } else if (term instanceof Member.Repetition0 r) {
            repetition(r.keyword(), r.lower(), r.upper(), r.step());
        } else if (term instanceof Member.Sporadic0 sporadic) {
            repetition(sporadic.keyword(), sporadic.lower(), sporadic.upper(), null);
        } else if (term instanceof Member.Arbitrary arbitrary) {
            spans(arbitrary.spans());
        } else if (term instanceof Member.Burst burst) {
            if (burst.maximum().value().equals(Ext.ZERO)) {
                error(burst.maximum().position(), Messages.CTP_BURST, Messages.burstCount("0"));
            }
        } else if (term instanceof Clause clause) {
            clause(clause);
        }
    }

    /** Applies the rule of a member family to the events of a member. */
    private void events(PropertyTerm term, Family family) {
        if (family == Family.TWO_DIFFERENT) {
            Name[] pair;
            if (term instanceof Member.Sd sd) {
                pair = new Name[] {sd.first(), sd.second()};
            } else if (term instanceof Member.Order order) {
                pair = new Name[] {order.first(), order.second()};
            } else {
                Member.ReactionIdx reaction = (Member.ReactionIdx) term;
                pair = new Name[] {reaction.stimulus(), reaction.response()};
            }
            if (pair[0].text().equals(pair[1].text())) {
                error(pair[1], Messages.CTP_MEMBER_EVENTS, Messages.memberEvents(term.keyword(), pair[1].text()));
            }
            return;
        }
        List<Name> events = ((Member.StrongSync) term).events();
        if (events.size() < 2) {
            error(term.position(), Messages.CTP_MEMBER_EVENTS, Messages.strongSyncAlone());
            return;
        }
        // The set is given back after the member: the rest of the check does not use it.
        long charged = 0;
        try {
            Set<String> seen = new HashSet<>();
            chargeEventSet(Estimates.TABLE_ALLOWANCE);
            charged += Estimates.TABLE_ALLOWANCE;
            for (Name event : events) {
                meter.tick();
                chargeEventSet(Estimates.SET_ENTRY);
                charged += Estimates.SET_ENTRY;
                if (!seen.add(event.text())) {
                    error(event, Messages.CTP_MEMBER_EVENTS, Messages.strongSyncRepeated(event.text()));
                }
            }
        } finally {
            scratch.remove(charged);
        }
    }

    /** Checks the count and the bounds of a repetition member; {@code step} is null if it has none. */
    private void repetition(String member, Literal lower, Literal upper, Literal step) {
        if (step != null && step.value().equals(Ext.ZERO)) {
            error(step.position(), Messages.CTP_REPEAT, Messages.repeatCount(member, "0"));
        }
        if (lower.value().compareTo(upper.value()) > 0) {
            error(lower.position(), Messages.CTP_REPEAT,
                    Messages.memberBounds(member, lower.value().toString(), upper.value().toString()));
        }
    }

    private void spans(List<Member.Span> spans) {
        for (int j = 0; j < spans.size(); j++) {
            meter.tick();
            Member.Span span = spans.get(j);
            if (span.min().value().compareTo(span.max().value()) > 0) {
                error(span.position(), Messages.CTP_ARBITRARY, Messages.arbitrarySpan(j + 1,
                        span.min().value().toString(), span.max().value().toString()));
            }
        }
    }

    /** Reports the bounds of a member in the wrong order, with what the member then means. */
    private void reversed(String member, Literal lower, Literal upper, String meaning) {
        if (lower.value().compareTo(upper.value()) > 0) {
            reversedBounds(lower.position(), Messages.emptyBounds(member, lower.value().toString(),
                    upper.value().toString(), meaning));
        }
    }

    /** Reports an interval written with two bounds in the wrong order. */
    private void interval(Interval interval) {
        if (interval instanceof Interval.Bounded bounded
                && bounded.lower().value().compareTo(bounded.upper().value()) > 0) {
            String lower = bounded.lower().value().toString();
            String upper = bounded.upper().value().toString();
            String text = (bounded.lowerClosed() ? "[" : "(") + lower + "," + upper
                    + (bounded.upperClosed() ? "]" : ")");
            reversedBounds(bounded.position(), Messages.emptyInterval(text, lower, upper));
        }
    }

    /**
     * Reports bounds in the wrong order. They are accepted, with the meaning of an empty interval
     * or window, and reported as a warning; this is the one place of that choice.
     */
    private void reversedBounds(Position position, String message) {
        sink.report(new Diagnostic(Diagnostic.Severity.WARNING, Messages.CTP_EMPTY_INTERVAL, file,
                position.diagnosticLine(), position.diagnosticColumn(), message + position.messageSuffix()));
    }

    private void clause(Clause clause) {
        String field = clause.keyword();
        Name e = clause.e();
        Name f = clause.f();
        if (e.text().equals(f.text())) {
            error(f, Messages.CTP_CLAUSE, Messages.clauseEvents(field, f.text()));
        }
        if (clause instanceof Clause.ClauseI i) {
            atoms(i.formula(), field, e, f);
        } else if (clause instanceof Clause.ClauseR r) {
            atoms(r.trigger(), "trigger", e, f);
            atoms(r.skip(), "skip", e, f);
            atoms(r.left(), "left", e, f);
            interval(r.within());
            atoms(r.target(), "target", e, f);
        } else {
            Clause.ClauseS within = (Clause.ClauseS) clause;
            atoms(within.trigger(), "trigger", e, f);
            atoms(within.skip(), "skip", e, f);
            if (within.within() instanceof Interval.Bounded bounded && bounded.lowerClosed()
                    && !bounded.upper().value().isPosInf() && !bounded.lower().value().equals(Ext.ZERO)) {
                error(bounded.position(), Messages.CTP_CLAUSE, Messages.clauseStart());
            }
        }
    }

    /**
     * Checks the atoms of a part of a raw clause: the counts of e and f compared with each other
     * in the trigger, the skip formula and the formula of {@code clauseI}; the count of f compared
     * with {@code $x} in {@code left}; only propositions in {@code target}. {@code $x} is
     * allowed in {@code left} only.
     */
    private void atoms(BooleanFormula<StateAtom> formula, String field, Name e, Name f) {
        for (int node = 0; node < formula.size(); node++) {
            meter.tick();
            if (formula.operator(node) != BooleanFormula.Operator.ATOM) {
                continue;
            }
            StateAtom atom = formula.atom(node);
            String rule = null;
            if (atom instanceof StateAtom.CountComparison count) {
                boolean pair = count.left().text().equals(e.text()) && count.right().text().equals(f.text())
                        || count.left().text().equals(f.text()) && count.right().text().equals(e.text());
                if (field.equals("target")) {
                    rule = Messages.PROPOSITIONS_ONLY;
                } else if (field.equals("left")) {
                    rule = Messages.freezeRule(f.text());
                } else if (!pair) {
                    rule = Messages.countRule(e.text(), f.text());
                }
            } else if (atom instanceof StateAtom.FreezeComparison freeze) {
                if (!field.equals("left")) {
                    rule = Messages.FREEZE_ONLY_IN_LEFT;
                } else if (!freeze.event().text().equals(f.text())) {
                    rule = Messages.freezeRule(f.text());
                }
            }
            if (rule != null) {
                error(atom.position(), Messages.CTP_ATOM, Messages.atom(text(atom), field, rule));
            }
        }
    }

    /**
     * Writes a comparison atom as in a message. Each event name is cut for the message before it
     * is joined with the operator, so the text keeps the operator and both names whatever their
     * lengths.
     */
    private static String text(StateAtom atom) {
        if (atom instanceof StateAtom.CountComparison count) {
            return "#" + Messages.name(count.left().text()) + " " + count.comparison().symbol() + " #"
                    + Messages.name(count.right().text());
        }
        StateAtom.FreezeComparison freeze = (StateAtom.FreezeComparison) atom;
        return "#" + Messages.name(freeze.event().text()) + " " + freeze.comparison().symbol() + " $x";
    }

    // ------------------------------------------------------------------ diagnostics

    /** Reports an error at a name, unless the name is a reserved word, which has its diagnostic. */
    private void error(Name at, String code, String message) {
        if (!Parser.isReserved(at)) {
            error(at.position(), code, message);
        }
    }

    private void error(Position position, String code, String message) {
        failed = true;
        sink.report(position.error(code, file, message));
    }
}
