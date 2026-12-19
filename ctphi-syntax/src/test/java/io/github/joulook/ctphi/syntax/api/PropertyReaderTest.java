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

package io.github.joulook.ctphi.syntax.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.BooleanFormula;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Check;
import io.github.joulook.ctphi.core.api.CheckDeclaration;
import io.github.joulook.ctphi.core.api.Clause;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Member;
import io.github.joulook.ctphi.core.api.PropertyTerm;
import io.github.joulook.ctphi.core.api.StateAtom;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests the reading of property files: trees, static checks, positions and accounting. */
class PropertyReaderTest {

    @TempDir
    Path directory;

    /** The diagnostics given to the sink, in the order given. */
    private final List<Diagnostic> found = new ArrayList<>();

    private Path write(String text) throws IOException {
        return write(text.getBytes(StandardCharsets.UTF_8));
    }

    private Path write(byte[] bytes) throws IOException {
        Path path = directory.resolve("p.ctp");
        Files.write(path, bytes);
        return path;
    }

    private PropertyFile read(Path path, Budget budget) throws IOException {
        found.clear();
        return PropertyReader.readCtp(path, budget, found::add);
    }

    /**
     * Lists diagnostics as {@code line:column CODE message} in the order of position, code and
     * message; a syntax message is shortened to what it found, and a warning is marked.
     */
    private List<String> listed() {
        return found.stream().sorted(Comparator.comparingInt(Diagnostic::line).thenComparingInt(Diagnostic::column)
                .thenComparing(Diagnostic::code).thenComparing(Diagnostic::message))
                .map(d -> d.line() + ":" + d.column() + " " + d.code() + " "
                        + (d.code().endsWith("SYNTAX") ? "found " + d.message().substring(
                                d.message().lastIndexOf(", found ") + 8) : d.message())
                        + (d.severity() == Diagnostic.Severity.WARNING ? " (warning)" : ""))
                .toList();
    }

    /** Reads a property file of the given bytes and returns its diagnostics, closing the result. */
    private List<String> diagnostics(byte[] bytes) throws IOException {
        Budget budget = Budget.unlimited();
        read(write(bytes), budget).close();
        assertEquals(0, budget.accountedMemory(), "nothing stays accounted after close");
        return listed();
    }

    private List<String> diagnostics(String text) throws IOException {
        return diagnostics(text.getBytes(StandardCharsets.UTF_8));
    }

    /** Reads one check, which has no diagnostic, and returns its formula. */
    private BooleanFormula<PropertyTerm> formula(String text) throws IOException {
        try (PropertyFile file = read(write(text), Budget.unlimited())) {
            assertEquals(List.of(), listed());
            return file.checks().get(0).check().formula();
        }
    }

    @Test
    void positionsCountCodePointsAfterAByteOrderMarkAndEveryLineEnd() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        bytes.write("check C on M {\r\n\tsd(a,a,0,1);\r}\n".getBytes(StandardCharsets.US_ASCII));
        assertEquals(List.of("2:7 E-CTP-MEMBER-EVENTS sd needs two different events; found 'a' twice"),
                diagnostics(bytes.toByteArray()));
        byte[] encoding = {'/', '/', ' ', (byte) 0xC3, (byte) 0xA9, (byte) 0xFF, '\n', 'c'};
        assertEquals(List.of("1:5 E-CTP-ENCODING the file is not valid UTF-8: byte 0xFF"), diagnostics(encoding));
        assertEquals(List.of("1:8 E-CTP-SYNTAX found character U+00E9"), diagnostics("check Cé { sd(a,b,0,1); }"));
        assertEquals(List.of(), diagnostics("// é\ncheck C { sd(a,b,0,1); }\n// end"));
        assertEquals(List.of("1:1 E-CTP-SYNTAX found '/' (only // comments are supported)"),
                diagnostics("/* c */ check C { sd(a,b,0,1); }"));
        assertEquals(List.of("2:1 E-CTP-SYNTAX found end of file"), diagnostics("check C { sd(a,b,0,1);\n"));
    }

    @Test
    void malformedTokensAreFoundWhole() throws IOException {
        assertEquals(List.of("1:18 E-CTP-SYNTAX found '-'"), diagnostics("check C { sd(a,b,- 1,2); }"));
        assertEquals(List.of("1:18 E-CTP-SYNTAX found '-infx'"), diagnostics("check C { sd(a,b,-infx,1); }"));
        assertEquals(List.of("1:23 E-CTP-SYNTAX found '-3x'"), diagnostics("check C on M { sd(a,b,-3x,1); }"));
        assertEquals(List.of("1:24 E-CTP-SYNTAX found '3x'"), diagnostics("check C { repeat(e,1,2,3x); }"));
        assertEquals(List.of("1:11 E-CTP-SYNTAX found '?'"), diagnostics("check C { ? }"));
        assertEquals(List.of(), diagnostics("check C { sd(a,b,-1,2) && sd(a,b,-inf,inf) && sd(a,b,007,7); }"));
    }

    @Test
    void aLongNameMovesTheColumnAndALongMalformedTokenIsShortenedInTheMessage() throws IOException {
        String letters = "a".repeat(40);
        read(write("check C on M { sd(" + letters + ",b,0,1) $ }"), Budget.unlimited()).close();
        assertEquals(List.of("1:67 E-CTP-SYNTAX expected '&&', ';' or '||', found '$'"),
                ModelReaderTest.listed(found));
        read(write("check C on M { sd(3" + letters + ",b,0,1) $ }"), Budget.unlimited()).close();
        assertEquals(List.of("1:19 E-CTP-SYNTAX expected a name, found '3" + "a".repeat(31) + "...'"),
                ModelReaderTest.listed(found));
        read(write("check C on M { sd(a,b,$y,1); }"), Budget.unlimited()).close();
        assertEquals(List.of("1:23 E-CTP-SYNTAX expected '-inf', a negative integer or a number, found '$y'"),
                ModelReaderTest.listed(found));
        read(write("check C on M { sd(a,b,0,1) & sd(a,b,0,1); }"), Budget.unlimited()).close();
        assertEquals(List.of("1:28 E-CTP-SYNTAX expected '&&', ';' or '||', found '&'"),
                ModelReaderTest.listed(found));
        read(write("check C on M { sd(a,b,0,1); } %"), Budget.unlimited()).close();
        assertEquals(List.of("1:31 E-CTP-SYNTAX expected 'check' or end of file, found character U+0025"),
                ModelReaderTest.listed(found));
    }

    @Test
    void aSyntaxMessageNamesAtMostFiveAlternatives() throws IOException {
        read(write("check C { }"), Budget.unlimited()).close();
        assertEquals("expected '!', '(', 'age', 'age_idx', 'arbitrary', and 25 more, found '}'",
                found.get(0).message());
        read(write("check C on M time x"), Budget.unlimited()).close();
        assertEquals("expected 'dense' or 'integer', found 'x'", found.get(0).message());
    }

    @Test
    void theTreeKeepsTheWrittenStructure() throws IOException {
        BooleanFormula<PropertyTerm> formula = formula(
                "check C { rank(g;e,f;[0,0]) && ranks{nn(e,f,[0,1])} && !card(g <= e); }");
        int root = formula.root();
        assertEquals(BooleanFormula.Operator.AND, formula.operator(root));
        int left = formula.operand(root);
        assertEquals(BooleanFormula.Operator.AND, formula.operator(left));
        assertInstanceOf(Member.Rank.class, formula.atom(formula.operand(left)));
        Member.Ranks ranks = (Member.Ranks) formula.atom(formula.secondOperand(left));
        assertInstanceOf(Member.Nn.class, ranks.items().get(0));
        int not = formula.secondOperand(root);
        assertEquals(BooleanFormula.Operator.NOT, formula.operator(not));
        assertInstanceOf(Member.Card.class, formula.atom(formula.operand(not)));
        assertEquals(1, formula.position(not).line());
        BooleanFormula<PropertyTerm> or = formula("check C { order(a,b) || order(b,a) && !(order(a,c)); }");
        assertEquals(BooleanFormula.Operator.OR, or.operator(or.root()));
        Clause.ClauseI clause = (Clause.ClauseI) formula("check C { clauseI(a,b; true || p || c@07); }").atom(0);
        BooleanFormula<StateAtom> state = clause.formula();
        assertInstanceOf(StateAtom.Constant.class, state.atom(0));
        assertInstanceOf(StateAtom.Proposition.class, state.atom(1));
        assertEquals("c@7", ((StateAtom.Location) state.atom(3)).text());
    }

    @Test
    void aFormulaNestedDeeplyIsReadComparedAndHashedWithoutRecursion() throws IOException {
        int depth = 100_000;
        String deep = "check C { " + "!(".repeat(depth) + "order(a,b)" + ")".repeat(depth) + "; }";
        BooleanFormula<PropertyTerm> first = formula(deep);
        assertEquals(depth + 1, first.size());
        assertEquals(first, formula(deep));
        assertEquals(first.hashCode(), formula(deep).hashCode());
        assertNotEquals(first, formula(deep.replace("order(a,b)", "order(a,c)")));
        assertEquals("BooleanFormula[NOT, 1:11, " + (depth + 1) + " nodes]", first.toString());
        BooleanFormula<PropertyTerm> chain = formula("check C { order(a,b)" + " && order(a,b)".repeat(depth) + "; }");
        assertEquals(BooleanFormula.Operator.AND, chain.operator(chain.root()));
    }

    @Test
    void checkNamesAndOptionsAreGivenOnce() throws IOException {
        assertEquals(List.of("2:7 E-CTP-CHECK-DUP check 'C' is declared twice (first at line 1)"),
                diagnostics("check C { order(a,b); }\ncheck C { order(a,b); }"));
        assertEquals(List.of("1:27 E-CTP-OPTION check C: option 'time' is given twice"),
                diagnostics("check C on M time integer time integer { sd(a,b,0,1); }"));
        assertEquals(List.of("1:29 E-CTP-OPTION check E: 'budget' for 'b' and 'a' is given twice"),
                diagnostics("check E on M budget (a,b) 1 budget (b,a) 2 backend lbl { sd(a,b,0,1); }"));
        assertEquals(List.of("1:14 E-CTP-OPTION check F: 'budget' needs two different events"),
                diagnostics("check F on M budget (a,a) 1 backend lbl { sd(a,b,0,1); }"));
        assertEquals(List.of("1:29 E-CTP-OPTION check D: option 'names' is given twice"),
                diagnostics("check D on X names identity names raw { sd(a,b,0,1); }"));
    }

    @Test
    void optionsThatDependOnAnotherChoiceNeedIt() throws IOException {
        String labelling = "needs 'backend lbl' or 'backend both'";
        assertEquals(List.of("1:14 E-CTP-OPTION-CONTEXT check A: 'budget' " + labelling),
                diagnostics("check A on M budget (a,b) 1 { sd(a,b,0,1); }"));
        assertEquals(List.of("1:14 E-CTP-OPTION-CONTEXT check B: 'lms' " + labelling),
                diagnostics("check B on M lms { sd(a,b,0,1); }"));
        String kleene = "'kleene' has no effect here: it needs 'budget', or 'reference strict' with strongsync,"
                + " repetition0, sporadic0 or periodic0";
        assertEquals(List.of("1:26 E-CTP-OPTION-CONTEXT check C: " + kleene),
                diagnostics("check C on M backend lbl kleene { sd(a,b,0,1); }"));
        assertEquals(List.of(), diagnostics("check J on M backend lbl budget (a,b) 1 kleene { sd(a,b,0,1); }\n"
                + "check I on M reference strict kleene { strongsync(a,b;0); }\n"
                + "check D on M budget (a,b) 1 backend both lms { sd(a,b,0,1); }"));
        assertEquals(List.of("1:26 E-CTP-OPTION check H: option 'backend' is given twice",
                "1:38 E-CTP-OPTION-CONTEXT check H: 'budget' " + labelling),
                diagnostics("check H on M backend obs backend lbl budget (a,b) 1 { sd(a,b,0,1); }"));
        assertEquals(List.of("1:26 E-CTP-OPTION-CONTEXT check K: 'budget' " + labelling,
                "1:41 E-CTP-OPTION-CONTEXT check K: " + kleene),
                diagnostics("check K on M backend obs budget (a,b) 1 kleene { sd(a,b,0,1); }"));
        assertEquals(List.of("1:38 E-CTP-OPTION-CONTEXT check L: " + kleene),
                diagnostics("check L on M reference nondecreasing kleene { strongsync(a,b;0); }"));
    }

    @Test
    void rawNamesAndReactionLocalNeedEachOther() throws IOException {
        String only = "'names raw' applies only to reaction_local";
        assertEquals(List.of("1:14 E-CTP-OPTION-CONTEXT check D: " + only),
                diagnostics("check D on X names raw { ec(s,r); }"));
        assertEquals(List.of("1:14 E-CTP-OPTION-CONTEXT check C: " + only),
                diagnostics("check C on X names raw { sd(a,b,0,1); }"));
        assertEquals(List.of("1:53 E-CTP-OPTION-CONTEXT check E: 'age' needs 'names identity'; " + only),
                diagnostics("check E on X names raw { reaction_local(s,r,0,1) && age(s,r,0,1); }"));
        assertEquals(List.of("1:54 E-CTP-OPTION-CONTEXT check K: 'insync' needs 'names identity'; " + only),
                diagnostics("check K on X names raw { reaction_local(s,r,0,1) || !insync(s,t;r;1); }"),
                "under a negation and a disjunction too");
        assertEquals(List.of("1:16 E-CTP-OPTION-CONTEXT check F: reaction_local needs 'names raw'"),
                diagnostics("check F on X { reaction_local(s,r,0,1); }"));
        assertEquals(List.of("1:31 E-CTP-OPTION-CONTEXT check G: reaction_local needs 'names raw'"),
                diagnostics("check G on X names identity { reaction_local(s,r,0,1); }"));
        assertEquals(List.of("1:17 E-CTP-OPTION-CONTEXT check L: reaction_local needs 'names raw'"),
                diagnostics("check L on X { (reaction_local(s,r,0,1) || !reaction_local(r,s,0,1)) && "
                        + "reaction_local(s,t,0,1); }"), "one diagnostic per check, at its first reaction_local");
        assertEquals(List.of("1:29 E-CTP-OPTION check H: option 'names' is given twice",
                "1:41 E-CTP-OPTION-CONTEXT check H: reaction_local needs 'names raw'"),
                diagnostics("check H on X names identity names raw { reaction_local(s,r,0,1); }"),
                "the first 'names' is the effective one");
        assertEquals(List.of(), diagnostics("check I names raw { reaction_local(s,r,0,1); }\n"
                + "check J names identity { ec(s,r); }"));
    }

    @Test
    void aBudgetWithAnErrorOfItsOwnIsNoSourceForKleene() throws IOException {
        String kleene = "'kleene' has no effect here: it needs 'budget', or 'reference strict' with strongsync,"
                + " repetition0, sporadic0 or periodic0";
        String reserved = "'true' is a reserved word and cannot be a name";
        assertEquals(List.of("1:34 E-CTP-RESERVED " + reserved, "1:44 E-CTP-OPTION-CONTEXT check R: " + kleene),
                diagnostics("check R on M backend lbl budget (true,b) 1 kleene { sd(a,b,0,1); }"));
        assertEquals(List.of("1:36 E-CTP-RESERVED " + reserved, "1:44 E-CTP-OPTION-CONTEXT check R: " + kleene),
                diagnostics("check R on M backend lbl budget (b,true) 1 kleene { sd(a,b,0,1); }"));
        assertEquals(List.of("1:34 E-CTP-RESERVED " + reserved),
                diagnostics("check S on M backend lbl budget (true,b) 1 budget (a,b) 2 kleene { sd(a,b,0,1); }"),
                "a further budget without an error is a source");
        assertEquals(List.of("1:26 E-CTP-OPTION check T: 'budget' needs two different events",
                "1:41 E-CTP-OPTION-CONTEXT check T: " + kleene),
                diagnostics("check T on M backend lbl budget (a,a) 1 kleene { sd(a,b,0,1); }"));
        assertEquals(List.of("1:26 E-CTP-OPTION check U: option 'backend' is given twice",
                "1:38 E-CTP-OPTION-CONTEXT check U: 'budget' needs 'backend lbl' or 'backend both'",
                "1:53 E-CTP-OPTION-CONTEXT check U: " + kleene),
                diagnostics("check U on M backend obs backend lbl budget (a,b) 1 kleene { sd(a,b,0,1); }"),
                "a budget under a refused backend is no source either");
    }

    @Test
    void boundsInTheWrongOrderAreAWarningWithTheirMeaning() throws IOException {
        try (PropertyFile file = read(write("check G on M { sd(a,b,3,2); }"), Budget.unlimited())) {
            assertEquals(List.of("1:23 W-CTP-EMPTY-INTERVAL sd: the lower bound 3 is greater than the upper bound 2,"
                    + " so it holds only on runs without 'a' and 'b' (warning)"), listed());
            assertFalse(file.checks().get(0).hasError(), "a warning is not an error");
        }
        assertEquals(List.of(), diagnostics("check G on M { sd(a,b,2,2) && oblig(a->b,[3,3)) && nn(a,b,(2,3)) && "
                + "clauseR(a,b; trigger true; skip false; left true; within (2,3); target true); }"));
        assertEquals(List.of("1:23 W-CTP-EMPTY-INTERVAL interval (4,-1) is empty: the lower bound 4 is greater than"
                + " the upper bound -1 (warning)"), diagnostics("check G on M { nn(a,b,(4,-1)); }"));
        assertEquals(List.of("1:73 W-CTP-EMPTY-INTERVAL interval (5,3) is empty: the lower bound 5 is greater than"
                + " the upper bound 3 (warning)"), diagnostics("check G on M { clauseR(a,b; trigger true; skip false;"
                + " left true; within (5,3); target true); }"));
        String bound = "the lower bound 2 is greater than the upper bound 1, so ";
        assertEquals(List.of("1:24 W-CTP-EMPTY-INTERVAL reaction: " + bound + "'s' must never occur (warning)",
                "1:44 W-CTP-EMPTY-INTERVAL age_idx: " + bound + "'r' must never occur (warning)"),
                diagnostics("check G { reaction(s,r,2,1) && age_idx(s,r,2,1); }"));
    }

    @Test
    void anIntervalThatCannotBeEmptyDoesNotOfferIt() throws IOException {
        assertEquals(List.of("1:57 E-CTP-SYNTAX expected '(' or '[', found 'empty'"),
                wholeMessages("check C { clauseS(a,b; trigger true; skip false; within empty); }"));
        assertEquals(List.of("1:19 E-CTP-SYNTAX expected '(', '[' or 'empty', found 'x'"),
                wholeMessages("check C { nn(a,b, x); }"), "where 'empty' is allowed it is offered");
        assertEquals(List.of("1:68 E-CTP-SYNTAX expected '(', '[' or 'empty', found '3'"),
                wholeMessages("check C { clauseR(a,b; trigger true; skip false; left true; within 3; target true); }"));
    }

    /** Reads a property file and returns its diagnostics with their whole messages, in the order found. */
    private List<String> wholeMessages(String text) throws IOException {
        diagnostics(text);
        return found.stream().map(d -> d.line() + ":" + d.column() + " " + d.code() + " " + d.message()).toList();
    }

    @Test
    void rawClausesNeedTwoEventsAndTheirAtoms() throws IOException {
        assertEquals(List.of("1:26 E-CTP-CLAUSE clauseI needs two different events; found 'a' twice"),
                diagnostics("check C on M { clauseI(a,a; true); }"));
        assertEquals(List.of("1:62 E-CTP-CLAUSE clauseS: 'within' must start at 0 in this form"),
                diagnostics("check C on M { clauseS(a,b; trigger true; skip false; within [1,3)); }"));
        assertEquals(List.of(), diagnostics("check C on M { clauseS(a,b; trigger #b < #a; skip false; within [0,3)) "
                + "&& clauseS(a,b; trigger true; skip false; within (2,inf)); }"));
        String clauseR = "check C on M { clauseR(a,b; trigger true; skip false; left %s; within [0,1]; target %s); }";
        assertEquals(List.of("1:29 E-CTP-ATOM '#a == #c' is not allowed in clauseI: only #a and #b may be compared"
                + " here"), diagnostics("check C on M { clauseI(a,b; #a == #c); }"));
        assertEquals(List.of("1:60 E-CTP-ATOM '#a == $x' is not allowed in left: only #b may be compared with $x"
                + " here"), diagnostics(clauseR.formatted("#a == $x", "true")));
        assertEquals(List.of("1:29 E-CTP-ATOM '#a == $x' is not allowed in clauseI: $x is allowed only in 'left'"),
                diagnostics("check C on M { clauseI(a,b; #a == $x); }"));
        assertEquals(List.of("1:87 E-CTP-ATOM '#a == #b' is not allowed in target: only propositions are allowed"
                + " here"), diagnostics(clauseR.formatted("true", "#a == #b")));
        assertEquals(List.of(), diagnostics(clauseR.formatted("#b >= $x && p", "p || !c@1")));
    }

    @Test
    void memberArgumentsFollowTheirRules() throws IOException {
        assertEquals(List.of("1:24 E-CTP-REPEAT repeat: the count 0 must be at least 1"),
                diagnostics("check C { repeat(e,1,2,0); }"));
        assertEquals(List.of("1:20 E-CTP-REPEAT repeat: the lower bound 3 is greater than the upper bound 2"),
                diagnostics("check C { repeat(e,3,2,1); }"));
        assertEquals(List.of("1:31 E-CTP-ARBITRARY arbitrary: span 2 has minimum 4 greater than maximum 3"),
                diagnostics("check C { arbitrary(e; (1,2), (4,3)); }"));
        assertEquals(List.of("1:21 E-CTP-BURST burst: the count 0 must be at least 1"),
                diagnostics("check C { burst(e,1,0,1); }"));
        assertEquals(List.of(), diagnostics("check C { repeat(e,2,inf,1) && sporadic0(e,1,1,0) && "
                + "repetition0(e,0,0,1) && periodic0(e,1,0) && pattern(e,4;0,1;0,0) && se(e) && "
                + "arbitrary(e; (0,inf)) && burst(e,1,1,1); }"));
    }

    @Test
    void repeatedEventsFollowTheRuleOfTheirMemberFamily() throws IOException {
        assertEquals(List.of("1:21 E-CTP-MEMBER-EVENTS sd needs two different events; found 'a' twice"),
                diagnostics("check A on M { sd(a,a,0,1); }"));
        assertEquals(List.of("1:24 E-CTP-MEMBER-EVENTS order needs two different events; found 'a' twice"),
                diagnostics("check B on M { order(a,a); }"));
        assertEquals(List.of("1:29 E-CTP-MEMBER-EVENTS strongsync needs at least two different events; 'e' is"
                + " given twice"), diagnostics("check C on M { strongsync(e,e;0); }"));
        assertEquals(List.of("1:16 E-CTP-MEMBER-EVENTS strongsync needs at least two events"),
                diagnostics("check D on M { strongsync(e;0); }"));
        assertEquals(List.of("1:31 E-CTP-MEMBER-EVENTS strongsync needs at least two different events; 'e' is"
                + " given twice"), diagnostics("check F on M { strongsync(e,f,e;0); }"));
        assertEquals(List.of("1:31 E-CTP-MEMBER-EVENTS reaction_idx needs two different events; found 's' twice"),
                diagnostics("check E on M { reaction_idx(s,s,0,1); }"));
        assertEquals(List.of(), diagnostics("check G on M { oblig(e->e,[0,1]) && nn(e,e,[0,0]) && rank(a;e,e;[1,2])"
                + " && card(e <= e) && ranks{oblig(e->e,[1,1]); card(a <= b)} && age_idx(s,s,0,1)"
                + " && insync_idx(a,a;a;3) && ec(s,s) && outsync(s;s;1) && insync(s,s;r;1); }"));
    }

    @Test
    void reservedWordsAreReportedAndGetNoOtherDiagnostic() throws IOException {
        assertEquals(List.of("1:7 E-CTP-RESERVED 'fresh' is a reserved word and cannot be a name",
                "2:7 E-CTP-RESERVED 'fresh' is a reserved word and cannot be a name",
                "2:21 E-CTP-RESERVED 'true' is a reserved word and cannot be a name",
                "2:26 E-CTP-RESERVED 'true' is a reserved word and cannot be a name"),
                diagnostics("check fresh { order(a,b); }\ncheck fresh { order(true,true); }"));
        try (PropertyFile file = read(write("check C on M { clauseI(a,b; true) && clauseI(a,b; p); }\n"
                + "check D { order(fresh,b); }"), Budget.unlimited())) {
            Clause.ClauseI constant = (Clause.ClauseI) file.checks().get(0).check().formula().atom(0);
            assertInstanceOf(StateAtom.Constant.class, constant.formula().atom(0));
            assertFalse(file.checks().get(0).hasError());
            assertTrue(file.checks().get(1).hasError(), "a reserved word is an error of the check");
        }
    }

    @Test
    void aFileThatFailsParsingGivesNoCheckAndIsNotChecked() throws IOException {
        Budget budget = Budget.unlimited();
        try (PropertyFile file = read(write("check C { sd(a,a,0,1); }\ncheck D { %"), budget)) {
            assertFalse(file.parsed());
            assertEquals(List.of(), file.checks());
            assertEquals(List.of("2:11 E-CTP-SYNTAX found character U+0025"), listed());
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void eachCheckAccountsItsTree() throws IOException {
        Budget budget = Budget.unlimited();
        try (PropertyFile file = read(write("check C { order(a,b); }\ncheck D on M { sd(a,b,0,1); }"), budget)) {
            assertTrue(file.parsed());
            CheckDeclaration first = file.checks().get(0);
            Check check = first.check();
            assertEquals("C", check.id().text());
            assertEquals(744, first.accountedBytes(), "112 fixed, 80 for the check, 104 for C, 160 for the formula,"
                    + " 80 for order, 104 each for a and b");
            assertEquals(112 + 80 + 104 + 16 + 104 + 160 + 80 + 2 * 104 + 2 * 88,
                    file.checks().get(1).accountedBytes(), "D, the written model M with its Optional, sd and two numbers");
            assertEquals(file.accountedBytes(), budget.accountedMemory());
            assertEquals(first.accountedBytes() + file.checks().get(1).accountedBytes() + 280 + 40 + 2 * 8,
                    budget.accountedMemory(), "the trees, the result and the list of two entries");
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aFileOfOneCheckAccountsItsCheckTheResultAndTheList() throws IOException {
        Budget budget = Budget.unlimited();
        try (PropertyFile file = read(write("check C { order(a,b); }"), budget)) {
            assertEquals(744, file.checks().get(0).accountedBytes());
            assertEquals(744 + 280 + 48, file.accountedBytes());
            assertEquals(1072, budget.accountedMemory());
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void parenthesesAreNotKeptAndNegationsKeepTheirPositions() throws IOException {
        Budget budget = Budget.unlimited();
        try (PropertyFile file = read(write("check C { ((!se(a))); }"), budget)) {
            assertEquals(112 + 80 + 104 + (40 + 24 + 2 * 24 + 24 + 32) + 32 + 80 + 104,
                    file.checks().get(0).accountedBytes(), "a formula of two nodes and one atom, one negation");
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void aLimitOrAFullSinkEndsTheReadWithNothingAccounted() throws IOException {
        Path path = write("check C { order(a,b) && sd(a,a,0,1); }\n".repeat(200));
        Budget memory = Budget.of(Budget.NO_LIMIT, 20_000, Budget.NO_LIMIT);
        assertEquals(LimitExceeded.Kind.MEMORY,
                assertThrows(LimitExceeded.class, () -> read(path, memory)).kind());
        assertEquals(0, memory.accountedMemory());
        Budget full = Budget.unlimited();
        assertThrows(LimitExceeded.class, () -> PropertyReader.readCtp(path, full, d -> {
            throw new LimitExceeded(LimitExceeded.Kind.MEMORY, "full");
        }));
        assertEquals(0, full.accountedMemory());
    }

    @Test
    void argumentsAreCheckedByName() throws IOException {
        assertEquals("path", assertThrows(NullPointerException.class,
                () -> PropertyReader.readCtp(null, null, null)).getMessage());
        Path path = write("");
        assertEquals("budget", assertThrows(NullPointerException.class,
                () -> PropertyReader.readCtp(path, null, null)).getMessage());
        assertEquals("sink", assertThrows(NullPointerException.class,
                () -> PropertyReader.readCtp(path, Budget.unlimited(), null)).getMessage());
        assertThrows(IOException.class, () -> read(directory.resolve("missing.ctp"), Budget.unlimited()));
        try (PropertyFile empty = read(path, Budget.unlimited())) {
            assertTrue(empty.parsed());
            assertEquals(List.of(), empty.checks());
            assertEquals(path.toString(), empty.file());
        }
    }

    private List<String> sortedMessages(String text) throws IOException {
        return wholeMessages(text).stream().sorted().toList();
    }

    @Test
    void everyRepeatedEventOfStrongsyncIsReported() throws IOException {
        String twice = " E-CTP-MEMBER-EVENTS strongsync needs at least two different events; 'e' is given twice";
        assertEquals(List.of("1:29" + twice, "1:31" + twice), sortedMessages("check G on M { strongsync(e,e,e;1); }"));
    }

    @Test
    void expectedListsNameClassesAndCutFoundTextsKeepTheirQuotes() throws IOException {
        assertEquals(List.of("1:18 E-CTP-SYNTAX expected '-inf', a negative integer or a number, found 'x'"),
                sortedMessages("check C { sd(a,b,x,1); }"));
        assertEquals(List.of("1:18 E-CTP-SYNTAX found '" + "x".repeat(32) + "...'"),
                diagnostics("check C { sd(a,b," + "x".repeat(40) + ",1); }"));
    }

    @Test
    void aRepeatedBudgetPairIsOnlyGivenTwiceAndOtherRulesKeepTheirTokens() throws IOException {
        assertEquals(List.of("1:26 E-CTP-OPTION check C: 'budget' needs two different events",
                "1:41 E-CTP-OPTION check C: 'budget' for 'a' and 'a' is given twice"),
                sortedMessages("check C on M backend lbl budget (a,a) 1 budget (a,a) 2 { se(a); }"));
        assertEquals(List.of("1:26 E-CTP-OPTION check C: 'budget' needs two different events",
                "1:34 E-CTP-RESERVED 'true' is a reserved word and cannot be a name",
                "1:39 E-CTP-RESERVED 'true' is a reserved word and cannot be a name"),
                sortedMessages("check C on M backend lbl budget (true,true) 1 { se(a); }"));
        assertEquals(List.of("1:14 E-CTP-OPTION check C: 'budget' needs two different events",
                "1:14 E-CTP-OPTION-CONTEXT check C: 'budget' needs 'backend lbl' or 'backend both'"),
                sortedMessages("check C on M budget (a,a) 1 { se(a); }"));
    }

    @Test
    void aMemberWithAnErrorOfItsOwnStaysASourceForKleene() throws IOException {
        assertEquals(List.of("1:53 E-CTP-MEMBER-EVENTS strongsync needs at least two different events; "
                + "'a' is given twice"), sortedMessages("check C on M reference strict kleene { strongsync(a,a;0); }"));
    }
}
