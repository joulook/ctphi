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

package io.github.joulook.ctphi.testkit;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.frontend.api.ComposedGraph;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests composed graphs by their complete dumps, all derived by hand from the definition. */
class ComposedGraphTest {

    private static final String ONE_CLOCK = "network N { events a, b; clocks x; automaton A { ";

    private static void composes(String text, List<String> expected) {
        assertEquals(expected, Composed.dump(text));
    }

    @Test
    void aHandshakeOfTwoAutomata() {
        composes(Composed.HANDSHAKE, Composed.graph("5/5", "closed", "x=2", "a b l0 l1 m0 m1",
                "l0,m0; 0; {}; T 1",
                "l0,m0; 1; {}; S 2 [0:0+1:0]",
                "l1,m1; 0; {a,b}; T 3",
                "l1,m1; 1; {}; T 4",
                "l1,m1; 2; {}; T 4"));
    }

    @Test
    void twoEdgesWithOneTargetAreOneEdgeAndATickIsAnother() {
        composes(Composed.TWO_ORIGINS, Composed.graph("3/5", "closed", "", "a l m",
                "l; ; {}; T 0, S 1 [0:0 0:1], S 0 [0:2]",
                "m; ; {a}; T 2",
                "m; ; {}; T 2"));
    }

    static final String CYCLE = ONE_CLOCK + "location l0 inv x <= 4; location l1 inv x <= 3; location l2 inv x <= 1;"
            + " location l3 inv x <= 3; init l0; edge l0 -> l1 guard x == 4 reset x emit {a};"
            + " edge l1 -> l2 guard x == 3 reset x emit {a}; edge l2 -> l3 guard x == 1 emit {b};"
            + " edge l3 -> l2 guard x == 3 reset x emit {a}; } }";

    @Test
    void aCycleOfFourLocations() {
        composes(CYCLE, Composed.graph("14/14", "closed", "x=5", "a b l0 l1 l2 l3",
                "l0; 0; {}; T 1",
                "l0; 1; {}; T 2",
                "l0; 2; {}; T 3",
                "l0; 3; {}; T 4",
                "l0; 4; {}; S 5 [0:0]",
                "l1; 0; {a}; T 6",
                "l1; 1; {}; T 7",
                "l1; 2; {}; T 8",
                "l1; 3; {}; S 9 [0:1]",
                "l2; 0; {a}; T 10",
                "l2; 1; {}; S 11 [0:2]",
                "l3; 1; {b}; T 12",
                "l3; 2; {}; T 13",
                "l3; 3; {}; S 9 [0:3]"));
    }

    @Test
    void statesThatDifferInTheirEventsOnly() {
        composes("network N { events a, c, b; clocks x; automaton A { location l0; location l1 inv x <= 1;"
                + " location l2 inv x <= 1; location l3; init l0; edge l0 -> l1 reset x emit {a};"
                + " edge l1 -> l2 emit {c}; edge l2 -> l3 guard x <= 1 emit {b}; } }",
                Composed.graph("12/17", "closed", "x=2", "a c b l0 l1 l2 l3",
                        "l0; 0; {}; T 1, S 2 [0:0]",
                        "l0; 1; {}; T 3, S 2 [0:0]",
                        "l1; 0; {a}; T 4, S 5 [0:1]",
                        "l0; 2; {}; T 3, S 2 [0:0]",
                        "l1; 1; {}; S 6 [0:1]",
                        "l2; 0; {c}; T 7, S 8 [0:2]",
                        "l2; 1; {c}; S 9 [0:2]",
                        "l2; 1; {}; S 9 [0:2]",
                        "l3; 0; {b}; T 10",
                        "l3; 1; {b}; T 11",
                        "l3; 1; {}; T 11",
                        "l3; 2; {}; T 11"));
    }

    @Test
    void aLocationThatIsLeftAtOnce() {
        composes(ONE_CLOCK + "location l0; location l1 inv x <= 0; location l2; init l0;"
                + " edge l0 -> l1 reset x emit {a}; edge l1 -> l2 emit {b}; } }",
                Composed.graph("5/7", "closed", "x=1", "a b l0 l1 l2",
                        "l0; 0; {}; T 1, S 2 [0:0]",
                        "l0; 1; {}; T 1, S 2 [0:0]",
                        "l1; 0; {a}; S 3 [0:1]",
                        "l2; 0; {b}; T 4",
                        "l2; 1; {}; T 4"));
    }

    @Test
    void aStrictGuardHoldsAtTheCap() {
        composes(ONE_CLOCK + "location l0; init l0; edge l0 -> l0 guard x > 1 reset x emit {a}; } }",
                Composed.graph("4/5", "open", "x=2", "a b l0",
                        "l0; 0; {}; T 1",
                        "l0; 1; {}; T 2",
                        "l0; 2; {}; T 2, S 3 [0:0]",
                        "l0; 0; {a}; T 1"));
    }

    @Test
    void aGuardBetweenTwoTicksNeverHolds() {
        composes(ONE_CLOCK + "location l0; location l1 inv x <= 1; location l2; init l0;"
                + " edge l0 -> l1 reset x emit {a}; edge l1 -> l2 guard x > 0 && x < 1 emit {b}; } }",
                Composed.graph("5/7", "open", "x=2", "a b l0 l1 l2",
                        "l0; 0; {}; T 1, S 2 [0:0]",
                        "l0; 1; {}; T 3, S 2 [0:0]",
                        "l1; 0; {a}; T 4",
                        "l0; 2; {}; T 3, S 2 [0:0]",
                        "l1; 1; {};"));
    }

    @Test
    void anInvalidStart() {
        composes(Composed.INVALID_START, List.of("start invalid", "constraints open", "caps x=1",
                "propositions a b l0 l1", "states 1 edges 0", "state 0 invalid"));
    }

    @Test
    void threeAutomataOnOneChannel() {
        composes(Composed.THREE_ON_ONE_CHANNEL, Composed.graph("7/10", "closed", "",
                "a b d e s0 s1 t0 t1 t2 u0 u1",
                "s0,t0,u0; ; {}; T 0, S 1 [0:0+1:1], S 2 [0:0+2:0], S 3 [1:0+2:0]",
                "s1,t2,u0; ; {a,d}; T 4",
                "s1,t0,u1; ; {a,e}; T 5",
                "s0,t1,u1; ; {b,e}; T 6",
                "s1,t2,u0; ; {}; T 4",
                "s1,t0,u1; ; {}; T 5",
                "s0,t1,u1; ; {}; T 6"));
    }

    @Test
    void aHandshakeWithGuardsResetsAndEventsOnBothSides() {
        composes(Composed.TWO_CLOCKS.formatted(1, 2), Composed.graph("5/6", "closed", "x=2 y=3", "a b p q u v",
                "p,u; 0,0; {}; T 1",
                "p,u; 1,1; {}; T 2",
                "p,u; 2,2; {}; T 3, S 4 [0:0+1:0]",
                "p,u; 2,3; {}; T 3, S 4 [0:0+1:0]",
                "q,v; 0,0; {a,b};"));
    }

    @Test
    void aHandshakeThatWaitsForItsSender() {
        composes(Composed.TWO_CLOCKS.formatted(2, 1), Composed.graph("5/6", "closed", "x=3 y=2", "a b p q u v",
                "p,u; 0,0; {}; T 1",
                "p,u; 1,1; {}; T 2",
                "p,u; 2,2; {}; T 3, S 4 [0:0+1:0]",
                "p,u; 3,2; {}; T 3, S 4 [0:0+1:0]",
                "q,v; 0,0; {a,b};"));
    }

    private static void largeConstant(String constant, String cap) {
        composes(ONE_CLOCK + "location l inv x <= 1; init l; edge l -> l guard x == 1 && x < " + constant
                + " reset x emit {a}; edge l -> l guard x > " + constant + " emit {b}; } }",
                Composed.graph("3/3", "open", "x=" + cap, "a b l",
                        "l; 0; {}; T 1",
                        "l; 1; {}; S 2 [0:0]",
                        "l; 0; {a}; T 1"));
    }

    @Test
    void aConstantOfAThousandDigits() {
        largeConstant("1" + "0".repeat(999), "2147483647");
    }

    @Test
    void constantsAroundTheLargestValue() {
        largeConstant("2147483645", "2147483646");
        largeConstant("2147483646", "2147483647");
        largeConstant("2147483647", "2147483647");
        largeConstant("2147483648", "2147483647");
    }

    @Test
    void anAutomatonIsNoPartnerOfItself() {
        composes("network N { events a; clocks ; channels c; automaton A { location l; location m; init l;"
                + " edge l -> m sync c! emit {a}; edge l -> m sync c?; } }",
                Composed.graph("1/1", "closed", "", "a l m", "l; ; {}; T 0"));
    }

    private static final List<String> FIVE_TICKS = Composed.graph("5/5", "closed", "x=4", "l dead",
            "l; 0; {}; T 1",
            "l; 1; {}; T 2",
            "l; 2; {}; T 3",
            "l; 3; {}; T 4",
            "l; 4; {}; T 4");

    @Test
    void anUnreachableGuardSetsTheCap() {
        composes("network N { events ; clocks x; automaton A { location l; location dead; init l;"
                + " edge dead -> dead guard x >= 3; } }", FIVE_TICKS);
    }

    @Test
    void anUnreachableInvariantSetsTheCap() {
        composes("network N { events ; clocks x; automaton A { location l; location dead inv x <= 3; init l; } }",
                FIVE_TICKS);
    }

    @Test
    void aClockThatIsNeverComparedHasTwoValues() {
        composes("network N { events ; clocks x; automaton A { location l; init l; } }",
                Composed.graph("2/2", "closed", "x=1", "l",
                        "l; 0; {}; T 1",
                        "l; 1; {}; T 1"));
    }

    @Test
    void propositionsOfComponentFiles(@TempDir Path directory) throws IOException {
        Path a = Files.writeString(directory.resolve("A.tg"),
                "loc: 0 prop: P Q trans: TRUE => a ; ; goto 1 loc: 1 prop: P");
        Path b = Files.writeString(directory.resolve("B.tg"), "loc: 0 prop: P R");
        try (Composed.Input input = Composed.read(List.of(a, b), Budget.unlimited())) {
            assertEquals(Composed.graph("3/4", "closed", "", "a A@0 A@1 B@0 P Q R",
                    "A@0,B@0; ; {} {A@0,B@0,P,Q,R}; T 0, S 1 [0:0]",
                    "A@1,B@0; ; {a} {A@1,B@0,P,R}; T 2",
                    "A@1,B@0; ; {} {A@1,B@0,P,R}; T 2"), input.dump());
        }
    }

    private static final String[] METRO_A = {"START1", "TRIGGERED1", "PROCESSING1", "OUTPUT1", "SOURCE"};
    private static final String[] METRO_B = {"START2", "TRIGGERED2", "TARGET"};

    /** One state of the example of two components: {@code A,B; X1,Y1,Z1,Y2; {EVENTS}; SUCCESSOR}. */
    private static String metro(String row) {
        int a = row.charAt(0) - '0';
        int b = row.charAt(2) - '0';
        List<String> others = new ArrayList<>(List.of("swcA@" + a, "swcB@" + b, METRO_A[a], METRO_B[b]));
        others.sort(null);
        return "swcA@" + a + ",swcB@" + b + row.substring(3).replaceFirst("}", "} {" + String.join(",", others) + "}");
    }

    @Test
    void theExampleOfTwoComponents() {
        String[] rows = {
            "0,0; 0,0,0,0; {}; T 1",
            "0,0; 1,1,1,1; {}; T 2",
            "0,0; 2,2,1,2; {}; T 3",
            "0,0; 3,3,1,3; {}; T 4",
            "0,0; 4,4,1,4; {}; T 5",
            "0,0; 5,5,1,5; {}; T 6",
            "0,0; 6,5,1,5; {}; T 7",
            "0,0; 7,5,1,5; {}; T 8",
            "0,0; 8,5,1,5; {}; T 9",
            "0,0; 9,5,1,5; {}; T 10",
            "0,0; 10,5,1,5; {}; S 11 [0:0]",
            "1,0; 0,0,1,5; {TAU_A_1}; T 12",
            "1,0; 1,1,1,5; {}; T 13",
            "1,0; 2,2,1,5; {}; T 14",
            "1,0; 3,3,1,5; {}; T 15",
            "1,0; 4,4,1,5; {}; S 16 [0:1]",
            "2,0; 4,0,1,5; {TAU_A_2}; S 17 [0:2+1:1]",
            "3,0; 4,0,0,5; {GETDATA}; S 18 [0:3+1:0]",
            "4,1; 4,0,0,0; {RUNME}; S 19 [0:4]",
            "0,1; 4,0,0,0; {TAU_A_3}; T 20",
            "0,1; 5,1,1,1; {}; T 21",
            "0,1; 6,2,1,2; {}; T 22",
            "0,1; 7,3,1,3; {}; T 23",
            "0,1; 8,4,1,4; {}; S 24 [1:2]",
            "0,2; 8,4,1,0; {TAU_B_1}; S 25 [1:4]",
            "0,0; 8,4,1,0; {TAU_B_2}; T 26",
            "0,0; 9,5,1,1; {}; T 27",
            "0,0; 10,5,1,2; {}; S 28 [0:0]",
            "1,0; 0,0,1,2; {TAU_A_1}; T 29",
            "1,0; 1,1,1,3; {}; T 30",
            "1,0; 2,2,1,4; {}; T 14"
        };
        for (int i = 0; i < rows.length; i++) {
            rows[i] = metro(rows[i]);
        }
        try (Composed.Input input = Composed.read(Composed.METRO_FILES, Budget.unlimited())) {
            assertEquals(Composed.graph("31/31", "closed", "X1=11 Y1=5 Z1=1 Y2=5",
                    "TAU_A_1 TAU_A_2 GETDATA RUNME TAU_A_3 TAU_B_1 TAU_B_2"
                            + " swcA@0 swcA@1 swcA@2 swcA@3 swcA@4 swcB@0 swcB@1 swcB@2"
                            + " START1 TRIGGERED1 PROCESSING1 OUTPUT1 SOURCE START2 TRIGGERED2 TARGET", rows),
                    input.dump());
        }
    }

    @Test
    void aStepWhoseTargetWouldViolateItsInvariant() {
        composes("network N { events ; clocks x; automaton A { location l inv x <= 1; location m inv x <= 0; init l;"
                + " edge l -> m guard x >= 1; } }",
                Composed.graph("2/1", "closed", "x=2", "l m",
                        "l; 0; {}; T 1",
                        "l; 1; {};"));
    }

    @Test
    void theInvariantsOfBothTargetsOfAHandshakeAfterAllResets() {
        String text = "network N { events ; clocks x; channels c; automaton A { location l; location m%s; init l;"
                + " edge l -> m guard x == 1 sync c!; } automaton B { location u; location v%s; init u;"
                + " edge u -> v sync c?%s; } }";
        List<String> refused = Composed.graph("3/3", "closed", "x=2", "l m u v",
                "l,u; 0; {}; T 1",
                "l,u; 1; {}; T 2",
                "l,u; 2; {}; T 2");
        composes(text.formatted(" inv x <= 0", "", ""), refused);
        composes(text.formatted("", " inv x <= 0", ""), refused);
        // The receiver's reset satisfies the invariant of the sender's target.
        composes(text.formatted(" inv x <= 0", "", " reset x"), Composed.graph("4/4", "closed", "x=2", "l m u v",
                "l,u; 0; {}; T 1",
                "l,u; 1; {}; T 2, S 3 [0:0+1:0]",
                "l,u; 2; {}; T 2",
                "m,v; 0; {};"));
    }

    @Test
    void theFirstEdgeOfAStateHasTwoOrigins() {
        composes("network N { events ; clocks x; automaton A { location l inv x <= 0; location m inv x <= 0; init l;"
                + " edge l -> m; edge l -> m; } }",
                Composed.graph("2/1", "closed", "x=1", "l m",
                        "l; 0; {}; S 1 [0:0 0:1]",
                        "m; 0; {};"));
    }

    @Test
    void oneSetOfEventsFromDifferentHandshakes() {
        String successors = "T 0, S 1 [0:0+1:0 0:1+1:1], S 2 [0:2+1:2 0:3+1:3]";
        composes("network N { events a, b; clocks ; channels c, d, e, f; automaton A { location l; init l;"
                + " edge l -> l sync c! emit {a}; edge l -> l sync d!; edge l -> l sync e! emit {a, b};"
                + " edge l -> l sync f! emit {a}; } automaton B { location u; init u; edge u -> u sync c?;"
                + " edge u -> u sync d? emit {a}; edge u -> u sync e? emit {b}; edge u -> u sync f? emit {b}; } }",
                Composed.graph("3/9", "closed", "", "a b l u",
                        "l,u; ; {}; " + successors,
                        "l,u; ; {a}; " + successors,
                        "l,u; ; {a,b}; " + successors));
    }

    @Test
    void aHandshakeAndAnEdgeAloneWithOneTarget() {
        composes("network N { events ; clocks ; channels c; automaton A { location l; init l; edge l -> l sync c!;"
                + " edge l -> l; } automaton B { location u; init u; edge u -> u sync c?; } }",
                Composed.graph("1/2", "closed", "", "l u", "l,u; ; {}; T 0, S 0 [0:0+1:0 0:1]"));
    }

    @Test
    void constantsInGuards() {
        composes(ONE_CLOCK + "location l inv x <= 1; init l;"
                + " edge l -> l guard x >= 1 && true || false reset x emit {a}; edge l -> l guard false emit {b}; } }",
                Composed.graph("3/3", "closed", "x=2", "a b l",
                        "l; 0; {}; T 1",
                        "l; 1; {}; S 2 [0:0]",
                        "l; 0; {a}; T 1"));
    }

    private static final String LOOP = "network N { events a; clocks x; automaton A { location l%s; init l;"
            + " edge l -> l guard %s reset x emit {a}; } }";

    @Test
    void aGuardWithTwoAlternatives() {
        composes(LOOP.formatted(" inv x <= 2", "x <= 0 || x >= 2"), Composed.graph("4/6", "closed", "x=3", "a l",
                "l; 0; {}; T 1, S 2 [0:0]",
                "l; 1; {}; T 3",
                "l; 0; {a}; T 1, S 2 [0:0]",
                "l; 2; {}; S 2 [0:0]"));
    }

    @Test
    void anEqualityHoldsAtOneValueOnly() {
        composes(LOOP.formatted(" inv x <= 2", "x == 1"), Composed.graph("4/4", "closed", "x=3", "a l",
                "l; 0; {}; T 1",
                "l; 1; {}; T 2, S 3 [0:0]",
                "l; 2; {};",
                "l; 0; {a}; T 1"));
    }

    @Test
    void theNegationOfAStrictComparisonIsNotClosed() {
        composes(LOOP.formatted("", "!(x < 3)"), Composed.graph("6/8", "open", "x=4", "a l",
                "l; 0; {}; T 1",
                "l; 1; {}; T 2",
                "l; 2; {}; T 3",
                "l; 3; {}; T 4, S 5 [0:0]",
                "l; 4; {}; T 4, S 5 [0:0]",
                "l; 0; {a}; T 1"));
    }

    @Test
    void theNegationOfAComparisonThatIsNotStrict() {
        composes(LOOP.formatted("", "!(x <= 2)"), Composed.graph("5/6", "open", "x=3", "a l",
                "l; 0; {}; T 1",
                "l; 1; {}; T 2",
                "l; 2; {}; T 3",
                "l; 3; {}; T 3, S 4 [0:0]",
                "l; 0; {a}; T 1"));
    }

    @Test
    void anInvalidStartClaimsOneState() {
        Budget budget = Budget.unlimited();
        try (Composed.Input input = Composed.read(Composed.INVALID_START, budget);
                ComposedGraph composed = input.compose(budget)) {
            assertEquals(1, budget.claimedStates());
            assertEquals(0, composed.graph().labelSize(composed.graph().label(0)));
        }
    }
}
