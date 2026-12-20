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

package io.github.joulook.ctphi.core.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * Tests what the types of the property syntax tree fix: positions, names, kinds of number and
 * bound, non-empty lists, copies, the order of the argument checks, null arguments first, and
 * equality, hashing and text of trees with very deep formulas.
 */
class PropertyTreeTest {

    /** The budget on which the formulas of these tests are built. */
    private static final Budget FREE = Budget.unlimited();
    private static final Position P = new Position(1, 1);
    private static final Literal ZERO = lit(Ext.ZERO);
    private static final Literal ONE = lit(Ext.ONE);
    private static final Literal MINUS_ONE = lit(Ext.of(-1));
    private static final Literal INF = lit(Ext.POS_INF);
    private static final Literal MINUS_INF = lit(Ext.NEG_INF);
    private static final Name A = n("a");
    private static final Name B = n("b");
    private static final Interval J = new Interval.Bounded(P, MINUS_INF, false, ZERO, true);
    private static final Interval EMPTY = new Interval.Empty(P);
    private static final BooleanFormula<StateAtom> TRUE = one(new StateAtom.Constant(P, true));

    /** Returns the formula of one atom, on the free budget. */
    private static <A extends Positioned> BooleanFormula<A> one(A atom) {
        return BooleanFormula.of(atom, FREE.reserve(0), FREE.meter());
    }

    private static Name n(String text) {
        return new Name(text, P);
    }

    private static Literal lit(Ext value) {
        return new Literal(value, P);
    }

    private static void npe(String name, Executable construction) {
        assertEquals(name, assertThrows(NullPointerException.class, construction).getMessage());
    }

    private static void iae(String start, Executable construction) {
        String message = assertThrows(IllegalArgumentException.class, construction).getMessage();
        assertTrue(message.startsWith(start), message);
    }

    @Test
    void nodesWithEqualHashesAndListsOfDifferentSizesAreNotEqual() {
        // Two event lists of sizes one and two with the same list hash, so that the stored hashes of
        // the members collide and only the comparison of the lists tells them apart. The hash of a
        // name grows by an odd step with the column of its position, so every value is reached.
        Literal tolerance = ZERO;
        Name y = new Name("b", new Position(1, 3));
        Name z = new Name("c", new Position(1, 5));
        int wanted = 31 * (31 + y.hashCode()) + z.hashCode() - 31;
        Name base = new Name("a", new Position(1, 1));
        int step = new Name("a", new Position(1, 2)).hashCode() - base.hashCode();
        int inverse = step;
        for (int i = 0; i < 5; i++) {
            inverse *= 2 - step * inverse;
        }
        Name x = new Name("a", new Position(1, 1 + Integer.toUnsignedLong((wanted - base.hashCode()) * inverse)));
        assertEquals(List.of(y, z).hashCode(), List.of(x).hashCode(), "the lists collide");
        Member.StrongSync one = new Member.StrongSync(P, List.of(x), tolerance);
        Member.StrongSync two = new Member.StrongSync(P, List.of(y, z), tolerance);
        assertEquals(one.hashCode(), two.hashCode(), "the members collide");
        assertNotEquals(one, two);
        assertNotEquals(two, one);
    }

    @Test
    void positionsBeyondTheIntRangeAreSaturatedInDiagnostics() {
        Position far = new Position(3_000_000_000L, 5);
        assertEquals(Integer.MAX_VALUE, far.diagnosticLine());
        assertEquals(5, far.diagnosticColumn());
        assertEquals(" (at line 3000000000, column 5)", far.messageSuffix());
        Diagnostic diagnostic = far.error("E-CTP-SYNTAX", "p.ctp", "expected ';', found '}'");
        assertEquals(new Diagnostic(Diagnostic.Severity.ERROR, "E-CTP-SYNTAX", "p.ctp", Integer.MAX_VALUE, 5,
                "expected ';', found '}' (at line 3000000000, column 5)"), diagnostic);
        Position near = new Position(7, 5);
        assertEquals("", near.messageSuffix());
        assertEquals(new Diagnostic(Diagnostic.Severity.ERROR, "E-X", "f", 7, 5, "m"), near.error("E-X", "f", "m"));
        Position wide = new Position(1, Integer.MAX_VALUE + 1L);
        assertEquals(Integer.MAX_VALUE, wide.diagnosticColumn());
        assertEquals(" (at line 1, column 2147483648)", wide.messageSuffix());
        Position edge = new Position(Integer.MAX_VALUE, Integer.MAX_VALUE);
        assertEquals("", edge.messageSuffix());
        assertEquals(Integer.MAX_VALUE, edge.diagnosticLine());
        iae("a position counts from 1", () -> new Position(0, 1));
        iae("a position counts from 1", () -> new Position(1, 0));
        npe("code", () -> near.error(null, null, null));
        npe("file", () -> near.error("E-X", null, null));
        npe("message", () -> near.error("E-X", "f", null));
        assertThrows(IllegalArgumentException.class, () -> near.error("X", "f", "m"));
    }

    @Test
    void namesAreLettersDigitsAndUnderscoresNotBeginningWithADigit() {
        for (String name : List.of("a", "_", "edge", "x_1", "G", "true", "inf", "Z9")) {
            assertEquals(name, n(name).text());
            assertTrue(Name.isName(name));
        }
        for (String notName : List.of("", "1a", "a-b", "a b", "café", "$x", "#a", "a@1", "`", "[", "{", "/")) {
            iae("not a name", () -> n(notName));
        }
        npe("text", () -> new Name(null, null));
        npe("position", () -> new Name("1", null));
        npe("text", () -> Name.isName(null));
        npe("value", () -> new Literal(null, null));
        npe("position", () -> new Literal(Ext.ZERO, null));
        assertEquals(new Position(2, 3), new Literal(Ext.ONE, new Position(2, 3)).position());
    }

    @Test
    void intervalsHaveOpenInfiniteBounds() {
        Interval.Bounded closed = new Interval.Bounded(new Position(4, 2), ZERO, true, lit(Ext.of(5)), false);
        assertEquals(ZERO, closed.lower());
        assertEquals(new Position(4, 2), closed.position());
        new Interval.Bounded(P, lit(Ext.of(3)), false, ONE, true);
        new Interval.Bounded(P, MINUS_INF, false, INF, false);
        iae("an infinite bound is open", () -> new Interval.Bounded(P, MINUS_INF, true, ONE, true));
        iae("an infinite bound is open", () -> new Interval.Bounded(P, ZERO, true, INF, true));
        new Interval.Bounded(P, ZERO, true, ONE, true);
        iae("lower is not", () -> new Interval.Bounded(P, INF, false, INF, false));
        iae("upper is not", () -> new Interval.Bounded(P, ZERO, true, MINUS_INF, false));
        npe("position", () -> new Interval.Bounded(null, null, true, null, true));
        npe("lower", () -> new Interval.Bounded(P, null, true, null, true));
        npe("upper", () -> new Interval.Bounded(P, ZERO, true, null, true));
        npe("position", () -> new Interval.Empty(null));
        assertEquals(EMPTY, new Interval.Empty(new Position(1, 1)));
    }

    @Test
    void stateAtomsCheckTheirParts() {
        npe("position", () -> new StateAtom.Constant(null, true));
        StateAtom.Location location = new StateAtom.Location(new Position(3, 4), "comp", Ext.of(12));
        assertEquals("comp@12", location.text());
        assertEquals(new Position(3, 4), location.position());
        iae("location is not a natural number", () -> new StateAtom.Location(P, "comp", Ext.of(-1)));
        iae("location is not a natural number", () -> new StateAtom.Location(P, "comp", Ext.POS_INF));
        iae("component is not a name", () -> new StateAtom.Location(P, "1", Ext.ZERO));
        npe("position", () -> new StateAtom.Location(null, null, null));
        npe("component", () -> new StateAtom.Location(P, null, null));
        npe("location", () -> new StateAtom.Location(P, "1", null));
        assertEquals(new Position(5, 6), new StateAtom.Proposition(new Name("p", new Position(5, 6))).position());
        npe("name", () -> new StateAtom.Proposition(null));
        assertEquals("<=", new StateAtom.CountComparison(P, A, Comparison.LESS_OR_EQUAL, B).comparison().symbol());
        npe("position", () -> new StateAtom.CountComparison(null, null, null, null));
        npe("left", () -> new StateAtom.CountComparison(P, null, null, null));
        npe("comparison", () -> new StateAtom.CountComparison(P, A, null, B));
        npe("right", () -> new StateAtom.CountComparison(P, A, Comparison.EQUAL, null));
        npe("position", () -> new StateAtom.FreezeComparison(null, null, null));
        npe("event", () -> new StateAtom.FreezeComparison(P, null, null));
        npe("comparison", () -> new StateAtom.FreezeComparison(P, A, null));
        assertEquals(List.of("<", "<=", "==", ">=", ">"),
                Arrays.stream(Comparison.values()).map(Comparison::symbol).toList());
    }

    @Test
    void clausesCheckTheirParts() {
        new Clause.ClauseS(P, A, B, TRUE, TRUE, new Interval.Bounded(P, ZERO, true, INF, false));
        npe("position", () -> new Clause.ClauseI(null, null, null, null));
        npe("e", () -> new Clause.ClauseI(P, null, null, null));
        npe("f", () -> new Clause.ClauseI(P, A, null, null));
        npe("formula", () -> new Clause.ClauseI(P, A, B, null));
        npe("position", () -> new Clause.ClauseR(null, null, null, null, null, null, null, null));
        npe("e", () -> new Clause.ClauseR(P, null, null, null, null, null, null, null));
        npe("f", () -> new Clause.ClauseR(P, A, null, null, null, null, null, null));
        npe("trigger", () -> new Clause.ClauseR(P, A, B, null, null, null, null, null));
        npe("skip", () -> new Clause.ClauseR(P, A, B, TRUE, null, null, null, null));
        npe("left", () -> new Clause.ClauseR(P, A, B, TRUE, TRUE, null, null, null));
        npe("within", () -> new Clause.ClauseR(P, A, B, TRUE, TRUE, TRUE, null, null));
        npe("target", () -> new Clause.ClauseR(P, A, B, TRUE, TRUE, TRUE, EMPTY, null));
        npe("position", () -> new Clause.ClauseS(null, null, null, null, null, null));
        npe("e", () -> new Clause.ClauseS(P, null, null, null, null, null));
        npe("f", () -> new Clause.ClauseS(P, A, null, null, null, null));
        npe("trigger", () -> new Clause.ClauseS(P, A, B, null, null, null));
        npe("skip", () -> new Clause.ClauseS(P, A, B, TRUE, null, null));
        npe("within", () -> new Clause.ClauseS(P, A, B, TRUE, TRUE, null));
        Clause clause = new Clause.ClauseR(P, n("e"), n("f"), TRUE, TRUE, TRUE, EMPTY, TRUE);
        assertEquals("e", clause.e().text());
        assertEquals("f", clause.f().text());
        assertEquals(List.of("clauseI", "clauseR", "clauseS"), List.of(new Clause.ClauseI(P, A, B, TRUE).keyword(),
                clause.keyword(), new Clause.ClauseS(P, A, B, TRUE, TRUE, EMPTY).keyword()));
    }

    @Test
    void membersCheckNullsFirstThenValues() {
        npe("position", () -> new Member.Sd(null, null, null, null, null));
        npe("first", () -> new Member.Sd(P, null, null, null, null));
        npe("second", () -> new Member.Sd(P, A, null, null, null));
        npe("lower", () -> new Member.Sd(P, A, B, null, ONE));
        npe("upper", () -> new Member.Sd(P, A, B, INF, null));
        iae("lower is not", () -> new Member.Sd(P, A, B, INF, ONE));
        iae("upper is not", () -> new Member.Sd(P, A, B, ZERO, MINUS_INF));
        new Member.Sd(P, A, B, MINUS_INF, INF);
        new Member.Sd(P, A, A, lit(Ext.of(5)), MINUS_ONE);
        npe("tolerance", () -> new Member.StrongSync(P, List.of(), null));
        iae("events is empty", () -> new Member.StrongSync(P, List.of(), ZERO));
        iae("tolerance is not a natural number", () -> new Member.StrongSync(P, List.of(A), MINUS_ONE));
        iae("tolerance is not a natural number", () -> new Member.StrongSync(P, List.of(A), MINUS_INF));
        new Member.StrongSync(P, List.of(A), INF);
        npe("events[1]", () -> new Member.StrongSync(P, Arrays.asList(A, null), ZERO));
        npe("upper", () -> new Member.Reaction(P, A, B, ZERO, null));
        iae("upper is not", () -> new Member.Age(P, A, B, ZERO, MINUS_INF));
        iae("lower is not", () -> new Member.ReactionLocal(P, A, B, INF, ONE));
        iae("lower is not", () -> new Member.ReactionIdx(P, A, B, INF, ONE));
        iae("upper is not", () -> new Member.AgeIdx(P, A, B, ZERO, MINUS_INF));
        npe("response", () -> new Member.Ec(P, A, null));
        npe("second", () -> new Member.Order(P, A, null));
        npe("event", () -> new Member.Se(P, null));
        npe("position", () -> new Member.Se(null, null));
        assertEquals("se", new Member.Se(P, A).keyword());
    }

    @Test
    void fixedSpanMembersTakeNaturalNumbers() {
        new Member.Repeat(P, A, ZERO, INF, ONE);
        iae("upper is not a natural number", () -> new Member.Repeat(P, A, ZERO, MINUS_ONE, ONE));
        iae("step is not a natural number", () -> new Member.Repeat(P, A, ZERO, ONE, INF));
        iae("lower is not a natural number", () -> new Member.Repetition0(P, A, INF, INF, ONE));
        iae("lower is not a natural number", () -> new Member.Repeat(P, A, MINUS_ONE, INF, ONE));
        npe("minimumInterArrival", () -> new Member.Sporadic0(P, A, ZERO, ONE, null));
        iae("minimumInterArrival is not a natural number", () -> new Member.Sporadic0(P, A, ZERO, ONE, MINUS_ONE));
        iae("period is not a natural number", () -> new Member.Periodic0(P, A, MINUS_ONE, ONE));
        iae("maximum is not a natural number", () -> new Member.Burst(P, A, ONE, INF, ONE));
        npe("spans[0]", () -> new Member.Arbitrary(P, A, Arrays.asList((Member.Span) null)));
        iae("spans is empty", () -> new Member.Arbitrary(P, A, List.of()));
        iae("max is not a natural number", () -> new Member.Span(P, ZERO, MINUS_ONE));
        npe("position", () -> new Member.Span(null, null, null));
        new Member.Arbitrary(P, A, List.of(new Member.Span(P, ZERO, INF)));
        npe("jitter", () -> new Member.Pattern(P, A, ONE, List.of(), null, ONE));
        iae("offsets is empty", () -> new Member.Pattern(P, A, ONE, List.of(), ZERO, ONE));
        iae("offsets[1] is not a natural number", () -> new Member.Pattern(P, A, ONE, List.of(ZERO, INF), ZERO, ONE));
        new Member.Pattern(P, A, lit(Ext.of(10)), List.of(ZERO, lit(Ext.of(3))), ONE, lit(Ext.of(2)));
    }

    @Test
    void rankItemsAndListMembersAreCopied() {
        List<Member.RankItem> items = new ArrayList<>(List.of(new Member.Rank(P, n("g"), n("e"), n("f"), J),
                new Member.Oblig(P, n("e"), n("f"), J), new Member.Nn(P, n("e"), n("f"), EMPTY),
                new Member.Card(P, n("g"), n("e"))));
        Member.Ranks ranks = new Member.Ranks(P, items);
        items.clear();
        assertEquals(4, ranks.items().size());
        assertThrows(UnsupportedOperationException.class, () -> ranks.items().clear());
        iae("items is empty", () -> new Member.Ranks(P, List.of()));
        npe("interval", () -> new Member.Oblig(P, A, B, null));
        npe("e", () -> new Member.Card(P, A, null));
        npe("response", () -> new Member.InsyncIdx(P, List.of(A), null, ZERO));
        iae("stimuli is empty", () -> new Member.Insync(P, List.of(), A, ZERO));
        iae("responses is empty", () -> new Member.Outsync(P, A, List.of(), ZERO));
        iae("tolerance is not a natural number", () -> new Member.InsyncIdx(P, List.of(A), B, MINUS_INF));
        assertEquals("ranks", ranks.keyword());
        assertEquals("reaction_local", new Member.ReactionLocal(P, A, B, ZERO, ONE).keyword());
    }

    @Test
    void checksAndOptionsCheckTheirParts() {
        BooleanFormula<PropertyTerm> formula = one(new Member.Se(P, n("e")));
        List<CheckOption> options = new ArrayList<>(List.of(new CheckOption.Time(P, CheckOption.Time.Mode.DENSE, P),
                new CheckOption.Backend(P, CheckOption.Backend.Engine.BOTH),
                new CheckOption.LabellingBudget(P, n("e"), n("f"), lit(Ext.of(4))), new CheckOption.Kleene(P),
                new CheckOption.Lms(P), new CheckOption.Reference(P, CheckOption.Reference.Mode.STRICT),
                new CheckOption.Names(P, CheckOption.Names.Mode.RAW),
                new CheckOption.Time(P, CheckOption.Time.Mode.INTEGER, P)));
        Check check = new Check(P, n("c1"), Optional.of(n("D")), options, formula);
        options.clear();
        assertEquals(8, check.options().size(), "options are kept in order, repeats included");
        assertEquals(List.of("time", "backend", "budget", "kleene", "lms", "reference", "names", "time"),
                check.options().stream().map(CheckOption::keyword).toList());
        assertEquals(new Check(P, n("c1"), Optional.of(n("D")), check.options(),
                one(new Member.Se(P, n("e")))), check);
        npe("position", () -> new Check(null, null, null, null, null));
        npe("id", () -> new Check(P, null, null, null, null));
        npe("model", () -> new Check(P, A, null, null, null));
        npe("options", () -> new Check(P, A, Optional.empty(), null, formula));
        npe("formula", () -> new Check(P, A, Optional.empty(), List.of(), null));
        npe("amount", () -> new CheckOption.LabellingBudget(P, A, B, null));
        iae("amount is not a natural number", () -> new CheckOption.LabellingBudget(P, A, B, INF));
        npe("mode", () -> new CheckOption.Time(P, null, null));
        npe("modePosition", () -> new CheckOption.Time(P, CheckOption.Time.Mode.DENSE, null));
        npe("engine", () -> new CheckOption.Backend(P, null));
        npe("mode", () -> new CheckOption.Reference(P, null));
        npe("mode", () -> new CheckOption.Names(P, null));
        npe("position", () -> new CheckOption.Kleene(null));
        npe("position", () -> new CheckOption.Lms(null));
        npe("position", () -> new CheckOption.Names(null, null));
    }

    @Test
    void treesWithDeepFormulasCompareHashAndPrintWithoutDeepRecursion() throws InterruptedException {
        int depth = 1_000_000;
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = new Thread(null, () -> {
            try {
                Check first = deepCheck(depth, 1);
                Check second = deepCheck(depth, 1);
                assertEquals(first, second);
                assertEquals(first.hashCode(), second.hashCode());
                assertNotEquals(first, deepCheck(depth, 2));
                assertEquals("Check[1:1, 2 children]", first.toString(), "the text does not descend");
                assertEquals("BooleanFormula[NOT, 1:1, " + (depth + 1) + " nodes]", first.formula().toString());
            } catch (Throwable e) {
                failure.set(e);
            }
        }, "small-stack", 1 << 18);
        thread.start();
        thread.join();
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
    }

    @Test
    void nodeTypesWithComponentsAreFinalClassesWithAStoredHash() {
        List<Class<?>> nodeTypes = new ArrayList<>(List.of(Check.class, Interval.Bounded.class,
                CheckOption.LabellingBudget.class, StateAtom.Proposition.class, StateAtom.CountComparison.class,
                StateAtom.FreezeComparison.class, Member.Span.class));
        nodeTypes.addAll(List.of(Clause.class.getPermittedSubclasses()));
        for (Class<?> member : Member.class.getPermittedSubclasses()) {
            if (member == Member.RankItem.class) {
                nodeTypes.addAll(List.of(member.getPermittedSubclasses()));
            } else {
                nodeTypes.add(member);
            }
        }
        assertEquals(35, nodeTypes.size());
        for (Class<?> type : nodeTypes) {
            assertTrue(java.lang.reflect.Modifier.isFinal(type.getModifiers()), type.getName());
            assertTrue(!type.isRecord() && TreeNode.class.isAssignableFrom(type), type.getName());
            assertTrue(Arrays.stream(type.getDeclaredFields()).anyMatch(field -> field.getType() == int.class
                    && field.getName().equals("hash")
                    && java.lang.reflect.Modifier.isFinal(field.getModifiers())), type.getName());
        }
    }

    @Test
    void nodesCompareByClassAndComponentsAndPrintWithoutDescending() {
        Member.Oblig oblig = new Member.Oblig(new Position(3, 4), A, B, J);
        assertEquals(oblig, new Member.Oblig(new Position(3, 4), n("a"), n("b"),
                new Interval.Bounded(P, MINUS_INF, false, ZERO, true)));
        assertEquals(oblig.hashCode(), new Member.Oblig(new Position(3, 4), A, B, J).hashCode());
        assertNotEquals(oblig, new Member.Oblig(new Position(3, 5), A, B, J), "positions take part in equality");
        assertNotEquals(oblig, new Member.Oblig(new Position(3, 4), A, B, EMPTY));
        assertNotEquals(new Member.Ec(P, A, B), new Member.Reaction(P, A, B, ZERO, ONE));
        assertNotEquals(new Member.Order(P, A, B), new Member.Ec(P, A, B), "equal components, other class");
        assertNotEquals(new Member.Order(P, A, B), null);
        assertNotEquals(new Member.StrongSync(P, List.of(A, B), ZERO), new Member.StrongSync(P, List.of(A), ZERO));
        assertNotEquals(new Check(P, A, Optional.of(B), List.of(), one(new Member.Se(P, A))),
                new Check(P, A, Optional.empty(), List.of(), one(new Member.Se(P, A))));
        assertEquals("Oblig[3:4, 3 children]", oblig.toString());
        assertEquals("Se[1:1, 1 child]", new Member.Se(P, A).toString());
        assertEquals("StrongSync[1:1, 3 children]", new Member.StrongSync(P, List.of(A, B), ZERO).toString());
        assertEquals("Proposition[5:6, 1 child]", new StateAtom.Proposition(new Name("p", new Position(5, 6)))
                .toString());
    }

    /** A check whose formula is a clause whose state formula holds {@code depth} negations. */
    private static Check deepCheck(int depth, long column) {
        BooleanFormula.Builder<StateAtom> nots = new BooleanFormula.Builder<>(FREE.reserve(0), FREE.meter());
        int node = nots.atom(new StateAtom.Proposition(new Name("p", new Position(2, column))));
        for (int i = 0; i < depth; i++) {
            node = nots.not(node, new Position(2, 1));
        }
        Clause clause = new Clause.ClauseI(P, A, B, nots.build(FREE.reserve(0)));
        BooleanFormula.Builder<PropertyTerm> outer = new BooleanFormula.Builder<>(FREE.reserve(0), FREE.meter());
        int leaf = outer.atom(clause);
        for (int i = 0; i < depth; i++) {
            leaf = outer.not(leaf, P);
        }
        return new Check(P, n("c"), Optional.empty(), List.of(), outer.build(FREE.reserve(0)));
    }
}
