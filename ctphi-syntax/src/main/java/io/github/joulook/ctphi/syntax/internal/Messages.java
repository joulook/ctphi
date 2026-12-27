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

import io.github.joulook.ctphi.syntax.internal.accounting.MessageNames;

/**
 * The diagnostic codes of model and property files and the text of their messages, in one table.
 * Each method returns the message of one code; the callers choose the position that the code
 * names. Names are quoted with single quotes; numbers are written in decimal. Every name taken
 * from an input (a model, declaration, check, event, proposition, state or label element) is cut
 * by {@link #name(String)} before it enters any text, so a message has a bounded length whatever
 * the input; numbers, paths and fixed texts are never cut.
 */
final class Messages {

    /** Bytes of a model file that are not well-formed UTF-8. */
    static final String CTM_ENCODING = "E-CTM-ENCODING";
    /** Text of a model file outside its grammar. */
    static final String CTM_SYNTAX = "E-CTM-SYNTAX";
    /** A number of a model file with more digits than a number may have. */
    static final String CTM_NUMBER = "E-CTM-NUMBER";
    /** A reserved word where a model file requires a name. */
    static final String CTM_RESERVED = "E-CTM-RESERVED";
    /** An edge interval whose lower bound is above its upper bound. */
    static final String CTM_INTERVAL = "E-CTM-INTERVAL";
    /** A name declared both as an event and as a proposition. */
    static final String CTM_EVENT_PROP = "E-CTM-EVENT-PROP";
    /** A location of a network with the name of an event. */
    static final String CTM_EVENT_LOC = "E-CTM-EVENT-LOC";
    /** A name declared twice within one declaration. */
    static final String CTM_DUP = "E-CTM-DUP";
    /** A name used but not declared within its declaration. */
    static final String CTM_UNDECLARED = "E-CTM-UNDECLARED";
    /** A declaration name given twice. */
    static final String CTM_NAME_DUP = "E-CTM-NAME-DUP";
    /** A property file that is not valid UTF-8. */
    static final String CTP_ENCODING = "E-CTP-ENCODING";
    /** Text of a property file outside the grammar or the lexical rules. */
    static final String CTP_SYNTAX = "E-CTP-SYNTAX";
    /** A number of a property file with more digits than a number may have. */
    static final String CTP_NUMBER = "E-CTP-NUMBER";
    /** A reserved word where a property file requires a name. */
    static final String CTP_RESERVED = "E-CTP-RESERVED";
    /** A check name given twice in a property file. */
    static final String CTP_CHECK_DUP = "E-CTP-CHECK-DUP";
    /** A raw clause over one event twice, or a {@code within} of {@code clauseS} that must start at 0. */
    static final String CTP_CLAUSE = "E-CTP-CLAUSE";
    /** An atom that a part of a raw clause does not allow. */
    static final String CTP_ATOM = "E-CTP-ATOM";
    /** A member whose events must differ and do not, or a {@code strongsync} of one event. */
    static final String CTP_MEMBER_EVENTS = "E-CTP-MEMBER-EVENTS";
    /** A zero count, or bounds in the wrong order, of a repetition member. */
    static final String CTP_REPEAT = "E-CTP-REPEAT";
    /** A span of {@code arbitrary} whose minimum is above its maximum. */
    static final String CTP_ARBITRARY = "E-CTP-ARBITRARY";
    /** A zero count of {@code burst}. */
    static final String CTP_BURST = "E-CTP-BURST";
    /** An option given twice, or a labelling budget for one event twice. */
    static final String CTP_OPTION = "E-CTP-OPTION";
    /** An option that acts only together with another choice that the check does not make. */
    static final String CTP_OPTION_CONTEXT = "E-CTP-OPTION-CONTEXT";
    /** A warning: bounds in the wrong order, which make an interval or a member's window empty. */
    static final String CTP_EMPTY_INTERVAL = "W-CTP-EMPTY-INTERVAL";
    /** A feature that this build does not implement. */
    static final String FEATURE_UNAVAILABLE = "E-FEATURE-UNAVAILABLE";

    /** A check names no model, or a model that no input declares. */
    static final String CTP_ON = "E-CTP-ON";

    /** A name that the model of a check declares neither as an event nor as a proposition. */
    static final String CTP_UNKNOWN_NAME = "E-CTP-UNKNOWN-NAME";

    /** A proposition of the model of a check where an event is required. */
    static final String CTP_NOT_EVENT = "E-CTP-NOT-EVENT";

    /** {@code time dense} on a model that is not a network. */
    static final String CTP_DENSE = "E-CTP-DENSE";

    /** A causal member on a model that cannot carry it. */
    static final String CTP_CAUSAL = "E-CTP-CAUSAL";

    private Messages() {
    }

    /**
     * Returns the message of an encoding error.
     *
     * @param value the first byte of the bad sequence
     * @return the message
     */
    static String encoding(int value) {
        return String.format("the file is not valid UTF-8: byte 0x%02X", value);
    }

    /**
     * Returns a name taken from an input as a message quotes it, cut by
     * {@link MessageNames#cut(String)}. Every builder applies this to each name before it
     * concatenates anything with it, so no text made for a message holds a whole long name.
     *
     * @param name the name as written in the input
     * @return the name, or its cut form
     */
    static String name(String name) {
        return MessageNames.cut(name);
    }

    /** The most items a list in a message names. */
    static final int LIST_LIMIT = 5;

    /**
     * Returns a list of items for a message: all of them, joined with commas and a final "or", if
     * there are at most {@value #LIST_LIMIT}; otherwise the first {@value #LIST_LIMIT}, joined with
     * commas, then ", and n more".
     *
     * @param items the items, in the order to name them
     * @return the list
     */
    static String alternatives(String[] items) {
        return list(items, " or ", false);
    }

    /**
     * Writes a list of items; names are cut by {@link #name(String)} one at a time, before they are
     * appended, and only the items that the list names are read.
     */
    private static String list(String[] items, String last, boolean names) {
        StringBuilder list = new StringBuilder();
        int named = Math.min(items.length, LIST_LIMIT);
        for (int i = 0; i < named; i++) {
            if (i > 0) {
                list.append(i == items.length - 1 ? last : ", ");
            }
            list.append(names ? name(items[i]) : items[i]);
        }
        if (items.length > named) {
            list.append(", and ").append(items.length - named).append(" more");
        }
        return list.toString();
    }

    /**
     * Returns the message of a syntax error.
     *
     * @param expected what the grammar admits there, in the order to print
     * @param found how the tokenizer names what was found
     * @return the message
     */
    static String syntax(String expected, String found) {
        return "expected " + expected + ", found " + found;
    }

    /**
     * Returns the message of a number with more digits than a number may have.
     *
     * @param digits the number of digits of the number, every digit counted
     * @return the message
     */
    static String numberLength(long digits) {
        return "a number may have at most " + Tokenizer.MAX_DIGITS + " digits; this one has " + digits;
    }

    /**
     * Returns the message of a reserved word where a name is required.
     *
     * @param word the word
     * @return the message
     */
    static String reserved(String word) {
        return "'" + word + "' is a reserved word and cannot be a name";
    }

    /**
     * Returns the message of a declaration of a kind that this build does not implement.
     *
     * @param keyword the keyword of the declaration
     * @return the message
     */
    static String unavailableDeclaration(String keyword) {
        return "'" + keyword + "' declarations are not implemented in this build";
    }

    /**
     * Returns the message of an edge interval whose lower bound is above its upper bound.
     *
     * @param lower the lower bound
     * @param upper the upper bound
     * @return the message
     */
    static String edgeInterval(String lower, String upper) {
        return "interval [" + lower + "," + upper + "] is empty: " + lower + " is greater than " + upper;
    }

    /**
     * Returns the message of a name declared both as an event and as a proposition.
     *
     * @param name the name
     * @param model the name of the declaration
     * @return the message
     */
    static String eventAndProposition(String name, String model) {
        return "'" + name(name) + "' is declared both as an event and as a proposition of dtg " + name(model);
    }

    /**
     * Returns the message of a name declared twice within one declaration.
     *
     * @param what what the name names, for example {@code state}
     * @param name the name
     * @param kind the keyword of the declaration
     * @param model the name of the declaration
     * @param firstLine the line of the first declaration of the name
     * @return the message
     */
    static String declaredTwice(String what, String name, String kind, String model, long firstLine) {
        return what + " '" + name(name) + "' is declared twice in " + kind + " " + name(model) + " (first at line "
                + firstLine + ")";
    }

    /**
     * Returns the message of a name used but not declared.
     *
     * @param what what the name should name, for example {@code state}
     * @param name the name
     * @param kind the keyword of the declaration
     * @param model the name of the declaration
     * @return the message
     */
    static String undeclared(String what, String name, String kind, String model) {
        return what + " '" + name(name) + "' is not declared in " + kind + " " + name(model);
    }

    /**
     * Returns the message of a location that has the name of an event.
     *
     * @param name the name
     * @param network the name of the network
     * @return the message
     */
    static String eventAndLocation(String name, String network) {
        return "'" + name(name) + "' is both an event and a location name of network " + name(network);
    }

    /**
     * Returns the message of a location declared twice in one automaton.
     *
     * @param name the name of the location
     * @param automaton the name of the automaton
     * @param network the name of the network
     * @param firstLine the line of the first declaration in this automaton
     * @return the message
     */
    static String locationTwice(String name, String automaton, String network, long firstLine) {
        return "location '" + name(name) + "' is declared twice in automaton " + name(automaton) + " of network "
                + name(network) + " (first at line " + firstLine + ")";
    }

    /**
     * Returns the message of a location that an earlier automaton of the network declares too.
     *
     * @param name the name of the location
     * @param first the name of the first automaton that declares it
     * @param firstLine the line of its first declaration
     * @param later the name of the automaton that declares it again
     * @param network the name of the network
     * @return the message
     */
    static String locationInTwoAutomata(String name, String first, long firstLine, String later, String network) {
        return "location '" + name(name) + "' is declared in automaton " + name(first) + " (line " + firstLine
                + ") and in automaton " + name(later) + " of network " + name(network);
    }

    /**
     * Returns the message of a location that an automaton uses and does not declare.
     *
     * @param name the name of the location
     * @param automaton the name of the automaton
     * @param network the name of the network
     * @return the message
     */
    static String undeclaredLocation(String name, String automaton, String network) {
        return "location '" + name(name) + "' is not declared in automaton " + name(automaton) + " of network "
                + name(network);
    }

    /**
     * Returns the message of a declaration name given twice in one file.
     *
     * @param name the name
     * @param file the file
     * @param firstLine the line of the first declaration
     * @return the message
     */
    static String declarationTwiceInFile(String name, String file, long firstLine) {
        return "declaration '" + name(name) + "' is declared twice in " + file + " (first at line " + firstLine
                + ")";
    }


    /**
     * Returns the message of a check name given twice.
     *
     * @param check the name
     * @param firstLine the line of its first declaration
     * @return the message
     */
    static String checkTwice(String check, long firstLine) {
        return "check '" + name(check) + "' is declared twice (first at line " + firstLine + ")";
    }

    /**
     * Returns the message of a raw clause over one event twice.
     *
     * @param clause the keyword of the clause
     * @param event the event
     * @return the message
     */
    static String clauseEvents(String clause, String event) {
        return clause + " needs two different events; found '" + name(event) + "' twice";
    }

    /**
     * Returns the message of a {@code within} of {@code clauseS} that must start at 0.
     *
     * @return the message
     */
    static String clauseStart() {
        return "clauseS: 'within' must start at 0 in this form";
    }

    /**
     * Returns the message of an atom that a part of a raw clause does not allow.
     *
     * @param atom the atom, as written without spaces inside its names
     * @param field the part: a keyword of {@code clauseR} or {@code clauseS}, or {@code clauseI}
     * @param rule the rule the atom breaks, one of the rule messages here
     * @return the message
     */
    static String atom(String atom, String field, String rule) {
        return "'" + atom + "' is not allowed in " + field + ": " + rule;
    }

    /**
     * Returns the rule of the parts of a raw clause that compare the counts of its two events.
     *
     * @param e the first event of the clause
     * @param f the second event of the clause
     * @return the rule
     */
    static String countRule(String e, String f) {
        return "only #" + name(e) + " and #" + name(f) + " may be compared here";
    }

    /**
     * Returns the rule of the part {@code left}, which compares the count of the second event
     * with {@code $x}.
     *
     * @param f the second event of the clause
     * @return the rule
     */
    static String freezeRule(String f) {
        return "only #" + name(f) + " may be compared with $x here";
    }

    /** The rule that {@code $x} occurs only in {@code left}. */
    static final String FREEZE_ONLY_IN_LEFT = "$x is allowed only in 'left'";

    /** The rule of the part {@code target}, which is propositional. */
    static final String PROPOSITIONS_ONLY = "only propositions are allowed here";

    /**
     * Returns the message of a member of two events given one event twice.
     *
     * @param member the keyword of the member
     * @param event the event
     * @return the message
     */
    static String memberEvents(String member, String event) {
        return member + " needs two different events; found '" + name(event) + "' twice";
    }

    /**
     * Returns the message of a {@code strongsync} that repeats an event.
     *
     * @param event the event
     * @return the message
     */
    static String strongSyncRepeated(String event) {
        return "strongsync needs at least two different events; '" + name(event) + "' is given twice";
    }

    /**
     * Returns the message of a {@code strongsync} of one event.
     *
     * @return the message
     */
    static String strongSyncAlone() {
        return "strongsync needs at least two events";
    }

    /**
     * Returns the message of a zero count of a repetition member.
     *
     * @param member the keyword of the member
     * @param count the count, as written in decimal
     * @return the message
     */
    static String repeatCount(String member, String count) {
        return member + ": the count " + count + " must be at least 1";
    }

    /**
     * Returns the message of a member whose lower bound is above its upper bound.
     *
     * @param member the keyword of the member
     * @param lower the lower bound
     * @param upper the upper bound
     * @return the message
     */
    static String memberBounds(String member, String lower, String upper) {
        return member + ": the lower bound " + lower + " is greater than the upper bound " + upper;
    }

    /**
     * Returns the message of a span of {@code arbitrary} whose minimum is above its maximum.
     *
     * @param span the number of the span, from 1
     * @param min its minimum
     * @param max its maximum
     * @return the message
     */
    static String arbitrarySpan(int span, String min, String max) {
        return "arbitrary: span " + span + " has minimum " + min + " greater than maximum " + max;
    }

    /**
     * Returns the message of a zero count of {@code burst}.
     *
     * @param count the count, as written in decimal
     * @return the message
     */
    static String burstCount(String count) {
        return "burst: the count " + count + " must be at least 1";
    }

    /**
     * Returns the message of an option given twice.
     *
     * @param check the name of the check
     * @param option the keyword of the option
     * @return the message
     */
    static String optionTwice(String check, String option) {
        return "check " + name(check) + ": option '" + option + "' is given twice";
    }

    /**
     * Returns the message of a labelling budget given twice for one pair of events.
     *
     * @param check the name of the check
     * @param first the first event of the repeated budget
     * @param second its second event
     * @return the message
     */
    static String budgetTwice(String check, String first, String second) {
        return "check " + name(check) + ": 'budget' for '" + name(first) + "' and '" + name(second)
                + "' is given twice";
    }

    /**
     * Returns the message of a labelling budget for one event twice.
     *
     * @param check the name of the check
     * @return the message
     */
    static String budgetPair(String check) {
        return "check " + name(check) + ": 'budget' needs two different events";
    }

    /**
     * Returns the message of an option of the labelling backend without that backend.
     *
     * @param check the name of the check
     * @param option the keyword of the option
     * @return the message
     */
    static String needsLabelling(String check, String option) {
        return "check " + name(check) + ": '" + option + "' needs 'backend lbl' or 'backend both'";
    }

    /**
     * Returns the message of {@code kleene} in a check without a source of unknown values.
     *
     * @param check the name of the check
     * @return the message
     */
    static String kleeneWithoutUnknowns(String check) {
        return "check " + name(check) + ": 'kleene' has no effect here: it needs 'budget', or 'reference strict' with"
                + " strongsync, repetition0, sporadic0 or periodic0";
    }

    /**
     * Returns the message of {@code names raw} in a check without a {@code reaction_local} member.
     *
     * @param check the name of the check
     * @return the message
     */
    static String rawNamesOnlyForReactionLocal(String check) {
        return "check " + name(check) + ": 'names raw' applies only to reaction_local";
    }

    /**
     * Returns the message of a causal member other than {@code reaction_local} in a check with
     * {@code names raw}.
     *
     * @param check the name of the check
     * @param member the keyword of the member
     * @return the message
     */
    static String needsIdentityNames(String check, String member) {
        return "check " + name(check) + ": '" + member + "' needs 'names identity'; 'names raw' applies only to"
                + " reaction_local";
    }

    /**
     * Returns the message of {@code reaction_local} in a check without {@code names raw}.
     *
     * @param check the name of the check
     * @return the message
     */
    static String reactionLocalNeedsRawNames(String check) {
        return "check " + name(check) + ": reaction_local needs 'names raw'";
    }

    /**
     * Returns the warning of an interval whose lower bound is above its upper bound.
     *
     * @param interval the interval as written, without spaces
     * @param lower its lower bound
     * @param upper its upper bound
     * @return the message
     */
    static String emptyInterval(String interval, String lower, String upper) {
        return "interval " + interval + " is empty: the lower bound " + lower + " is greater than the upper bound "
                + upper;
    }

    /**
     * Returns the warning of a member whose lower bound is above its upper bound, with what the
     * member then means.
     *
     * @param member the keyword of the member
     * @param lower the lower bound
     * @param upper the upper bound
     * @param meaning what the member then means
     * @return the message
     */
    static String emptyBounds(String member, String lower, String upper, String meaning) {
        return memberBounds(member, lower, upper) + ", so " + meaning;
    }

    /**
     * Returns what an {@code sd} with bounds in the wrong order means.
     *
     * @param a its first event
     * @param b its second event
     * @return the meaning
     */
    static String onlyWithout(String a, String b) {
        return "it holds only on runs without '" + name(a) + "' and '" + name(b) + "'";
    }

    /**
     * Returns what a reaction or age member with bounds in the wrong order means.
     *
     * @param event the event that must not occur
     * @return the meaning
     */
    static String neverOccurs(String event) {
        return "'" + name(event) + "' must never occur";
    }

    /**
     * Returns the message of a declaration whose name an earlier file declares.
     *
     * @param name the name
     * @param first the file of the earliest declaration of the name
     * @param later the file of this declaration
     * @return the message
     */
    static String declarationInTwoFiles(String name, String first, String later) {
        return "declaration '" + name(name) + "' is declared in " + first + " and in " + later;
    }

    /**
     * Returns the message of a check without {@code on} while several models are given.
     *
     * @param check the check's name
     * @return the message
     */
    static String nameTheModel(String check) {
        return "check " + name(check) + ": name the model with 'on'";
    }

    /**
     * Returns the message of a check without {@code on} while no model is given.
     *
     * @param check the check's name
     * @return the message
     */
    static String noModel(String check) {
        return "check " + name(check) + ": no model is given";
    }

    /**
     * Returns the message of a check whose {@code on} names no given model.
     *
     * @param check the check's name
     * @param model the name after {@code on}
     * @param models the names of the given models, in command-line order and then file order
     * @return the message, naming at most {@value #LIST_LIMIT} models
     */
    static String noSuchModel(String check, String model, String[] models) {
        return "check " + name(check) + ": no model named '" + name(model) + "' is given; the models are "
                + list(models, ", ", true);
    }

    /**
     * Returns the message of a name in an event slot that the model does not declare.
     *
     * @param check the check's name
     * @param name the name
     * @param kind the keyword of the model's kind
     * @param model the model's name
     * @return the message
     */
    static String notAnEvent(String check, String name, String kind, String model) {
        return "check " + name(check) + ": '" + name(name) + "' is not an event of " + kind + " " + name(model);
    }

    /**
     * Returns the message of a proposition atom that the model does not declare.
     *
     * @param check the check's name
     * @param name the name
     * @param kind the keyword of the model's kind
     * @param model the model's name
     * @return the message
     */
    static String notAnEventOrProposition(String check, String name, String kind, String model) {
        return "check " + name(check) + ": '" + name(name) + "' is not an event or proposition of " + kind + " "
                + name(model);
    }

    /**
     * Returns the message of a proposition of a dtg in an event slot.
     *
     * @param check the check's name
     * @param name the proposition
     * @param model the dtg's name
     * @return the message
     */
    static String propositionNotEvent(String check, String name, String model) {
        return "check " + name(check) + ": '" + name(name) + "' is a proposition of dtg " + name(model)
                + ", not an event";
    }

    /**
     * Returns the message of {@code time dense} on a model that is not a network.
     *
     * @param check the check's name
     * @param model the model's name
     * @param kind the keyword of the model's kind
     * @return the message
     */
    static String denseNeedsNetwork(String check, String model, String kind) {
        return "check " + name(check) + ": 'time dense' needs a network; " + name(model) + " is a " + kind;
    }

    /**
     * Returns the message of a causal member on a model that is not an rdtg.
     *
     * @param check the check's name
     * @param member the member's keyword
     * @param model the model's name
     * @param kind the keyword of the model's kind
     * @return the message
     */
    static String causalNeedsRdtg(String check, String member, String model, String kind) {
        return "check " + name(check) + ": " + member + " needs an rdtg; " + name(model) + " is a " + kind;
    }

    /**
     * Returns the message of the option {@code names} on a model that is not an rdtg.
     *
     * @param check the check's name
     * @param model the model's name
     * @param kind the keyword of the model's kind
     * @return the message
     */
    static String namesNeedsRdtg(String check, String model, String kind) {
        return "check " + name(check) + ": 'names' applies only to an rdtg; " + name(model) + " is a " + kind;
    }

    /**
     * Returns the message of a feature of a selected check that this build does not implement.
     *
     * @param feature the feature, as a phrase
     * @return the message
     */
    static String featureUnavailable(String feature) {
        return feature + " is not implemented in this build";
    }
}
