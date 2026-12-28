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
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Network;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** Tests what the numbers of a composed graph depend on: the order of the automata and edges, and nothing else. */
class ComposedOrderTest {

    private static void sameTwentyTimes(Composed.Input input) {
        List<String> first = input.dump();
        for (int i = 1; i < 20; i++) {
            assertEquals(first, input.dump());
        }
    }

    /** Returns a network of two or three automata with random locations, edges, guards and resets. */
    private static String random(Random random) {
        StringBuilder text = new StringBuilder("network N { events a, b, d; clocks x, y; channels c;");
        int automata = 2 + random.nextInt(2);
        for (int a = 0; a < automata; a++) {
            text.append(" automaton A").append(a).append(" {");
            for (int l = 0; l < 3; l++) {
                text.append(" location l").append(a).append(l)
                        .append(List.of("", " inv x <= 2", " inv y <= 3").get(random.nextInt(3))).append(';');
            }
            text.append(" init l").append(a).append("0;");
            for (int e = 0; e < 5; e++) {
                text.append(" edge l").append(a).append(random.nextInt(3)).append(" -> l").append(a)
                        .append(random.nextInt(3))
                        .append(List.of("", " guard x >= 1", " guard y == 2").get(random.nextInt(3)))
                        .append(List.of("", " sync c!", " sync c?").get(random.nextInt(3)))
                        .append(List.of("", " reset x", " reset y").get(random.nextInt(3)))
                        .append(List.of("", " emit {a}", " emit {b, d}").get(random.nextInt(3))).append(';');
            }
            text.append(" }");
        }
        return text.append(" }").toString();
    }

    @Test
    void theSameNetworkGivesTheSameGraph() {
        Budget budget = Budget.unlimited();
        try (Composed.Input three = Composed.read(Composed.THREE_ON_ONE_CHANNEL, budget);
                Composed.Input metro = Composed.read(Composed.METRO_FILES, budget)) {
            sameTwentyTimes(three);
            sameTwentyTimes(metro);
        }
        int states = 0;
        for (int seed = 0; seed < 20; seed++) {
            try (Composed.Input input = Composed.read(random(new Random(seed)), budget)) {
                sameTwentyTimes(input);
                states += input.dump().stream().filter(line -> line.startsWith("state ")).count();
            }
        }
        assertEquals(0, budget.accountedMemory());
        assertNotEquals(0, states / 100, "the random networks have " + states + " states");
    }

    /**
     * Returns the states and edges of a graph without their numbers: a state as its locations and
     * clocks by names and its label, an edge as its two states and its origins, each with the names of its
     * automata in the order of these names.
     */
    private static TreeSet<String> byNames(Composed.Input input) {
        Network network = input.network();
        List<String> states = new ArrayList<>();
        TreeSet<String> all = ComposedDump.sorted();
        for (String line : input.dump()) {
            String[] words = line.split(" ");
            if (words[0].equals("state")) {
                List<String> values = new ArrayList<>();
                String[] numbers = words[3].substring(1, words[3].length() - 1).split(",");
                for (int clock = 0; clock < network.clockCount(); clock++) {
                    values.add(network.clock(clock) + "=" + numbers[clock]);
                }
                values.sort(null);
                // The locations are in the label.
                states.add(values + " " + words[4] + " " + words[5]);
            } else if (words[0].equals("edge")) {
                TreeSet<String> origins = ComposedDump.sorted();
                for (int i = 4; i < words.length; i++) {
                    List<String> sides = new ArrayList<>();
                    for (String side : words[i].split("\\+")) {
                        Automaton automaton = network.automaton(Integer.parseInt(side.split(":")[0]));
                        sides.add(automaton.name() + side.substring(side.indexOf(':')));
                    }
                    sides.sort(null);
                    origins.add(String.join("+", sides));
                }
                all.add("edge " + states.get(Integer.parseInt(words[1])) + " -> "
                        + states.get(Integer.parseInt(words[2])) + " " + words[3] + " " + origins);
            }
        }
        all.addAll(states);
        return all;
    }

    private static List<String> starting(String prefix, List<String> lines) {
        return lines.stream().filter(line -> line.startsWith(prefix)).toList();
    }

    @Test
    void anotherOrderOfTheAutomataChangesTheNumbersOnly() {
        try (Composed.Input before = Composed.read(Composed.THREE_ON_ONE_CHANNEL, Budget.unlimited());
                Composed.Input after = Composed.read(Composed.THREE_HEAD + Composed.RECEIVER_C + Composed.SENDER_A
                        + Composed.SENDER_B + " }", Budget.unlimited())) {
            List<String> lines = after.dump();
            assertEquals(List.of("edge 0 0 tick", "edge 0 1 step 1:0+0:0", "edge 0 2 step 1:0+2:1",
                    "edge 0 3 step 2:0+0:0", "edge 1 4 tick", "edge 2 5 tick", "edge 3 6 tick", "edge 4 4 tick",
                    "edge 5 5 tick", "edge 6 6 tick"), starting("edge ", lines));
            assertEquals("state 1 (u1,s1,t0) () {a,e} {s1,t0,u1}", starting("state 1 ", lines).get(0));
            assertEquals("state 2 (u0,s1,t2) () {a,d} {s1,t2,u0}", starting("state 2 ", lines).get(0));
            assertEquals(byNames(before), byNames(after));
        }
    }

    @Test
    void anotherOrderOfTheComponentsChangesTheSenderOnly() {
        try (Composed.Input before = Composed.read(Composed.METRO_FILES, Budget.unlimited());
                Composed.Input after = Composed.read(List.of(Composed.METRO_FILES.get(1),
                        Composed.METRO_FILES.get(0)), Budget.unlimited())) {
            List<String> lines = after.dump();
            assertEquals(List.of("states 31 edges 31"), starting("states ", lines));
            assertEquals(List.of("edge 16 17 step 0:1+1:2"), starting("edge 16 ", lines));
            assertEquals(byNames(before), byNames(after));
        }
    }

    @Test
    void anotherOrderOfTheEdges() {
        assertEquals(Composed.graph("3/5", "closed", "", "a l m",
                "l; ; {}; T 0, S 0 [0:0], S 1 [0:1 0:2]",
                "m; ; {a}; T 2",
                "m; ; {}; T 2"),
                Composed.dump("network N { events a; clocks ; automaton A { location l; location m; init l;"
                        + " edge l -> l; edge l -> m emit {a}; edge l -> m emit {a}; } }"));
    }

    @Test
    void theOrderOfTheLocationsAndAllNamesDoNotMatter() {
        List<String> before = Composed.dump(ComposedGraphTest.CYCLE);
        List<String> after = Composed.dump("network M { events g, h; clocks z; automaton B {"
                + " location k3 inv z <= 3; location k2 inv z <= 1; location k1 inv z <= 3; location k0 inv z <= 4;"
                + " init k0; edge k0 -> k1 guard z == 4 reset z emit {g}; edge k1 -> k2 guard z == 3 reset z emit {g};"
                + " edge k2 -> k3 guard z == 1 emit {h}; edge k3 -> k2 guard z == 3 reset z emit {g}; } }");
        assertEquals(before.stream().map(line -> line.startsWith("propositions") ? "propositions g h k3 k2 k1 k0"
                : line.startsWith("edge") ? line : line.replace('l', 'k').replace("{a}", "{g}").replace("{b}", "{h}")
                        .replace("x=", "z=").replace("constraints ckosed", "constraints closed")
                        .replace("start vakid", "start valid")).toList(), after);
    }
}
