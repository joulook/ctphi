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

import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.Position;

/**
 * The diagnostic codes of component files and networks and the text of their messages, in one
 * table. Each method returns the message of one code; the callers choose the position that the code
 * names.
 *
 * <p>A valid number, of at most {@value Lexer#MAX_DIGITS} digits, is written whole, as its value
 * without leading zeros. Every other text taken from an input (names, labels, component names, and
 * a refused constant or value as it was written) is cut by {@link Messages#name(String)} before it
 * is joined to anything, so a message has a bounded length whatever the input. A list names at most
 * {@value Messages#LIST_LIMIT} items. Paths are never cut.
 */
final class TgMessages {

    /** Bytes that are not well-formed UTF-8. */
    static final String ENCODING = "E-TG-ENCODING";
    /** Text outside the grammar or the lexical rules. */
    static final String SYNTAX = "E-TG-SYNTAX";
    /** A number with more digits than a number may have. */
    static final String NUMBER = "E-TG-NUMBER";
    /** A file that Kronos generated. */
    static final String PRODUCT = "E-TG-PRODUCT";
    /** A reserved word taken as a name. */
    static final String RESERVED = "E-TG-RESERVED";
    /** A component name that is not an identifier, or that two files have. */
    static final String NAME = "E-TG-NAME";
    /** A directive that is not supported, or given again. */
    static final String DIRECTIVE = "E-TG-DIRECTIVE";
    /** A name written again in a list of clocks or labels of a header. */
    static final String DUP = "E-TG-DUP";
    /** A constraint on the difference of two clocks. */
    static final String DIAGONAL = "E-TG-DIAGONAL";
    /** A signed or decimal constant. */
    static final String CONST = "E-TG-CONST";
    /** An assignment other than a reset to 0. */
    static final String ASSIGN = "E-TG-ASSIGN";
    /** An invariant that is not a conjunction of upper bounds. */
    static final String INVARIANT = "E-TG-INVARIANT";
    /** A clock that its file does not declare. */
    static final String CLOCK_UNDECLARED = "E-TG-CLOCK-UNDECLARED";
    /** A location defined twice, or not defined. */
    static final String LOC = "E-TG-LOC";
    /** A file without locations. */
    static final String EMPTY = "E-TG-EMPTY";
    /** Not exactly one initial location. */
    static final String INIT = "E-TG-INIT";
    /** An edge with several synchronisation labels. */
    static final String SYNC_MULTI = "E-TG-SYNC-MULTI";
    /** A warning: a count of a header that is not the number in the file. */
    static final String COUNT = "W-TG-COUNT";
    /** A warning: a synchronisation label on no edge of its file. */
    static final String SYNC_UNUSED = "W-TG-SYNC-UNUSED";
    /** A warning: a clock reset twice on one edge. */
    static final String RESET_DUP = "W-TG-RESET-DUP";
    /** A warning: a label or proposition written twice in one list. */
    static final String LIST_DUP = "W-TG-LIST-DUP";

    /** A clock that two components declare. */
    static final String CLOCK_DUP = "E-TG-CLOCK-DUP";
    /** A label that three or more components synchronise on. */
    static final String SYNC_ARITY = "E-TG-SYNC-ARITY";
    /** A label that one component synchronises on and another uses without declaring it. */
    static final String SYNC_MIXED = "E-TG-SYNC-MIXED";
    /** A label that only one component synchronises on, and uses. */
    static final String SYNC_ALONE = "E-TG-SYNC-ALONE";
    /** A warning: a label of several components that none synchronises on. */
    static final String LOCAL_SHARED = "W-TG-LOCAL-SHARED";
    /** A name that is a proposition and a label. */
    static final String NAME_CLASH = "E-TG-NAME-CLASH";

    private TgMessages() {
    }

    /**
     * Returns a warning about a position in a file.
     *
     * @param position the position
     * @param code the code
     * @param file the path of the file
     * @param message the message
     * @return the diagnostic
     */
    static Diagnostic warning(Position position, String code, String file, String message) {
        return new Diagnostic(Diagnostic.Severity.WARNING, code, file, position.diagnosticLine(),
                position.diagnosticColumn(), message + position.messageSuffix());
    }

    /**
     * Returns the message of a syntax error.
     *
     * @param expected the admissible tokens
     * @param found what stands there
     * @return the message
     */
    static String syntax(String expected, String found) {
        return Messages.syntax(expected, found) + " (ctphi reads the Kronos .tg subset of its manual)";
    }

    /**
     * Returns the message of a file that Kronos generated.
     *
     * @return the message
     */
    static String product() {
        return "this is a Kronos-generated product file; give the component .tg files instead";
    }

    /**
     * Returns the message of a component name that is not an identifier.
     *
     * @param component the name
     * @return the message
     */
    static String notAnIdentifier(String component) {
        return "component name '" + Messages.name(component) + "' is not an identifier";
    }

    /**
     * Returns the message of a directive that is not supported.
     *
     * @param found the directive in quotes, cut, as the tokenizer names it
     * @return the message
     */
    static String unsupportedDirective(String found) {
        return "unsupported directive " + found;
    }

    /**
     * Returns the message of a directive given again.
     *
     * @param directive the directive with its {@code #}
     * @return the message
     */
    static String directiveTwice(String directive) {
        return "directive '" + directive + "' given twice";
    }

    /**
     * Returns the message of the two spellings of the count of locations given both.
     *
     * @return the message
     */
    static String twoSpellings() {
        return "directives '#locs' and '#states' are two spellings of one header; give one of them";
    }

    /**
     * Returns the message of a name written again in a list of a header.
     *
     * @param what {@code clock} or {@code label}
     * @param name the name
     * @param directive the directive with its {@code #}
     * @return the message
     */
    static String listedTwice(String what, String name, String directive) {
        return what + " '" + Messages.name(name) + "' is listed twice in " + directive;
    }

    /**
     * Returns the message of a constraint on the difference of two clocks.
     *
     * @param atom the constraint, its names cut
     * @return the message
     */
    static String diagonal(String atom) {
        return "diagonal constraint '" + atom
                + "': ctphi checks networks with diagonal-free guards only (network-model)";
    }

    /**
     * Returns the message of a signed or decimal constant.
     *
     * @param constant the constant as written, cut
     * @return the message
     */
    static String constant(String constant) {
        return "constant '" + constant + "' is not written as a natural number, in digits only (network-model)";
    }

    /**
     * Returns the message of an assignment other than a reset to 0.
     *
     * @param clock the clock
     * @param value the value: a number, or another text already cut
     * @return the message
     */
    static String assignment(String clock, String value) {
        String cut = Messages.name(clock);
        return "assignment '" + cut + " := " + value + "': an edge may only reset clocks to 0, written '" + cut
                + " := 0' (network-model)";
    }

    /**
     * Returns the message of a part of an invariant that is not allowed there.
     *
     * @param atom the part, its names cut
     * @return the message
     */
    static String invariant(String atom) {
        return "'" + atom + "' is not allowed in an invariant; an invariant is a conjunction of upper bounds"
                + " x <= c, x < c (network-model)";
    }

    /**
     * Returns the message of a clock that is not declared.
     *
     * @param clock the clock
     * @return the message
     */
    static String clockUndeclared(String clock) {
        return "clock '" + Messages.name(clock) + "' is not declared in #clocks";
    }

    /**
     * Returns the message of a location defined again.
     *
     * @param location the number of the location
     * @param firstLine the line of its first definition
     * @return the message
     */
    static String locationTwice(String location, long firstLine) {
        return "location " + location + " is defined twice (first at line " + firstLine + ")";
    }

    /**
     * Returns the message of a target that is not defined.
     *
     * @param location the number of the location
     * @param component the name of the component
     * @return the message
     */
    static String locationMissing(String location, String component) {
        return "goto " + location + ": component " + Messages.name(component) + " has no location " + location;
    }

    /**
     * Returns the message of a file without locations.
     *
     * @return the message
     */
    static String empty() {
        return "no location";
    }

    /**
     * Returns the message of several initial locations.
     *
     * @param component the name of the component
     * @param locations the numbers of the first of them, at most {@value Messages#LIST_LIMIT}
     * @param more how many there are besides
     * @return the message
     */
    static String severalInitial(String component, String[] locations, long more) {
        return "component " + Messages.name(component) + " has initial locations " + list(locations, more)
                + "; ctphi needs exactly one (network-model)";
    }

    /**
     * Returns the message of a component without an initial location.
     *
     * @param component the name of the component
     * @return the message
     */
    static String noInitial(String component) {
        return "component " + Messages.name(component) + " has no location 0 and no init";
    }

    /**
     * Returns the message of an edge with several synchronisation labels.
     *
     * @param labels the first of them, at most {@value Messages#LIST_LIMIT}, cut
     * @param more how many there are besides
     * @return the message
     */
    static String severalSynchronisations(String[] labels, long more) {
        return "edge carries synchronisation labels " + list(labels, more)
                + "; an edge may synchronise on one label only (network-model)";
    }

    /**
     * Returns the message of a count that is not the number in the file.
     *
     * @param directive the directive with its {@code #}
     * @param given the count it gives
     * @param found the number in the file
     * @return the message
     */
    static String count(String directive, String given, long found) {
        return "'" + directive + "' gives " + given + ", but the file has " + found;
    }

    /**
     * Returns the message of a synchronisation label on no edge.
     *
     * @param label the label
     * @param component the name of the component
     * @return the message
     */
    static String syncUnused(String label, String component) {
        return "label '" + Messages.name(label) + "' of #sync is on no edge of component "
                + Messages.name(component);
    }

    /**
     * Returns the message of a clock reset twice on one edge.
     *
     * @param clock the clock
     * @return the message
     */
    static String resetTwice(String clock) {
        return "clock '" + Messages.name(clock) + "' is listed twice in this reset";
    }

    /**
     * Returns the message of a label written twice on one edge.
     *
     * @param label the label
     * @return the message
     */
    static String labelTwice(String label) {
        return "label '" + Messages.name(label) + "' is written twice on this edge";
    }

    /**
     * Returns the message of a proposition written twice at one location.
     *
     * @param proposition the proposition
     * @return the message
     */
    static String propositionTwice(String proposition) {
        return "'" + Messages.name(proposition) + "' is written twice in this prop: list";
    }

    /**
     * Returns the message of a component name that an earlier file has.
     *
     * @param component the name
     * @param firstFile the path of the earlier file, written whole
     * @return the message
     */
    static String componentTwice(String component, String firstFile) {
        return "component name '" + Messages.name(component) + "' is used twice; the first file is " + firstFile;
    }

    /**
     * Returns the message of a clock that an earlier component declares.
     *
     * @param clock the clock
     * @param first the name of the first component that declares it
     * @param later the name of the later one
     * @return the message
     */
    static String clockTwice(String clock, String first, String later) {
        return "clock '" + Messages.name(clock) + "' is declared by components " + Messages.name(first) + " and "
                + Messages.name(later)
                + "; Kronos clocks are private and ctphi does not rename them; rename one";
    }

    /**
     * Returns the message of a label that three or more components synchronise on.
     *
     * @param label the label
     * @param components the first of them, at most {@value Messages#LIST_LIMIT}, cut
     * @param more how many there are besides
     * @return the message
     */
    static String syncArity(String label, String[] components, long more) {
        return "label '" + Messages.name(label) + "' is declared in #sync by " + list(components, more)
                + "; ctphi supports synchronisation of exactly two components (binary handshake, network-model)";
    }

    /**
     * Returns the message of a label that a component uses and only others declare.
     *
     * @param label the label
     * @param declarer the name of the first component that declares it
     * @param user the name of the component that uses it
     * @return the message
     */
    static String syncMixed(String label, String declarer, String user) {
        String cut = Messages.name(user);
        return "label '" + Messages.name(label) + "' is declared in #sync by " + Messages.name(declarer)
                + " but used without declaration in " + cut + "; declare it in #sync of " + cut + " or rename it";
    }

    /**
     * Returns the message of a label that only one component synchronises on, and uses.
     *
     * @param label the label
     * @param component the name of the component
     * @return the message
     */
    static String syncAlone(String label, String component) {
        String cut = Messages.name(label);
        return "label '" + cut + "' is declared in #sync only by " + Messages.name(component)
                + " and is used on an edge; Kronos's prose description would block the edge, its formal product"
                + " definition would let it move alone; declare a partner or remove " + cut + " from #sync";
    }

    /**
     * Returns the message of a label of several components that none synchronises on.
     *
     * @param label the label
     * @param components the first of them, at most {@value Messages#LIST_LIMIT}, cut
     * @param more how many there are besides
     * @return the message
     */
    static String localShared(String label, String[] components, long more) {
        return "label '" + Messages.name(label) + "' is used in components " + list(components, more)
                + " and declared in no #sync; it is one event of the network";
    }

    /**
     * Returns the message of a name that is a proposition and a label.
     *
     * @param name the name
     * @param proposer the name of the first component with a location that has it
     * @param user the name of the first component with an edge that has it
     * @return the message
     */
    static String nameClash(String name, String proposer, String user) {
        return "'" + Messages.name(name) + "' is used as a location proposition in component "
                + Messages.name(proposer) + " and as an edge label in component " + Messages.name(user);
    }

    /** Returns the items, joined with commas, and the number of the others if there are any. */
    private static String list(String[] items, long more) {
        String named = String.join(", ", items);
        return more == 0 ? named : named + ", and " + more + " more";
    }
}
