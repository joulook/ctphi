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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.joulook.ctphi.core.api.Automaton.Direction;
import io.github.joulook.ctphi.core.api.NetworkDeclaration.ExtraNames;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Tests the tables and directions of a network, who owns its automata, and its accounting. */
class NetworkDeclarationTest {

    private static final Name SYSTEM = new Name("system", new Position(1, 1));

    @AfterEach
    void removeTheHook() {
        NetworkDeclaration.constructionHook = null;
    }

    private static NetworkDeclaration network(Budget budget, Automaton... automata) {
        return network(budget, ExtraNames.NONE, automata);
    }

    private static NetworkDeclaration network(Budget budget, ExtraNames extra, Automaton... automata) {
        return NetworkDeclaration.of(SYSTEM, "A.tg", List.of(automata), extra, budget);
    }

    private static <T> List<T> list(int count, IntFunction<T> element) {
        List<T> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(element.apply(i));
        }
        return list;
    }

    /** Returns an automaton with one location and no edge, and the given tables. */
    private static Automaton tables(Budget budget, String name, List<String> clocks, List<String> channels,
            List<String> events, List<String> propositions) {
        try (AutomatonBuilder builder = new AutomatonBuilder(budget)) {
            builder.addLocation();
            return Automata.build(builder, budget, name,
                    new AutomatonBuilder.Tables(clocks, channels, events, propositions, List.of("0")),
                    Automaton.LocationForm.NUMBERED);
        }
    }

    @Test
    void theAccountedBytesAreTheDocumentedOnes() {
        Budget budget = Budget.unlimited();
        Automaton a = Automata.loop(budget, Ext.of(2));
        Automaton b = Automata.partner(budget, "B", Direction.EITHER);
        assertEquals(1184 + 792, budget.accountedMemory());
        NetworkDeclaration declaration = network(budget, a, b);
        assertEquals(560 + 1184 + 792, declaration.network().accountedBytes());
        assertEquals(224 + 560 + 1184 + 792, declaration.accountedBytes());
        assertEquals(declaration.accountedBytes(), budget.accountedMemory(), "nothing else stays");
        declaration.close();
        assertTrue(a.isClosed() && b.isClosed() && declaration.network().isClosed() && declaration.isClosed());
        assertEquals(0, declaration.accountedBytes());
        declaration.close();
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void theDeclarationSaysWhatItWasGivenAndClaimsNoState() {
        Budget budget = new Budget(0, Budget.NO_LIMIT, Budget.NO_LIMIT, () -> 0);
        try (NetworkDeclaration declaration = network(budget, Automata.partner(budget, "A", Direction.EITHER),
                Automata.loop(budget, Ext.ONE))) {
            assertSame(ModelDeclaration.Kind.NETWORK, declaration.kind());
            assertSame(SYSTEM, declaration.name());
            assertEquals("A.tg", declaration.file());
            assertEquals(2, declaration.network().automatonCount());
            assertSame(Direction.SEND, declaration.network().direction(0, 0), "the first automaton sends");
            assertSame(Direction.RECEIVE, declaration.network().direction(1, 0));
            assertEquals(0, budget.claimedStates());
        }
    }

    @Test
    void theTablesFollowTheAutomataAndTheMapsLeadIntoThem() {
        Budget budget = Budget.unlimited();
        Automaton a = tables(budget, "A", List.of("u", "v"), List.of("s"), List.of("m", "s"), List.of("P", "Q"));
        Automaton b = tables(budget, "B", List.of("w"), List.of("t", "s"), List.of("n", "s", "m"),
                List.of("Q", "R"));
        try (NetworkDeclaration declaration = network(budget, a, b)) {
            Network network = declaration.network();
            assertEquals(List.of("u", "v", "w"), list(network.clockCount(), network::clock));
            assertEquals(List.of("s", "t"), list(network.channelCount(), network::channel));
            assertEquals(List.of("m", "s", "n"), list(network.eventCount(), network::event));
            assertEquals(List.of("P", "Q", "R"), list(network.propositionCount(), network::proposition));
            assertEquals(List.of(0, 1), list(2, i -> network.clockNumber(0, i)));
            assertEquals(List.of(0), list(1, i -> network.channelNumber(0, i)));
            assertEquals(List.of(0, 1), list(2, i -> network.eventNumber(0, i)));
            assertEquals(List.of(0, 1), list(2, i -> network.propositionNumber(0, i)));
            assertEquals(List.of(2), list(1, i -> network.clockNumber(1, i)));
            assertEquals(List.of(1, 0), list(2, i -> network.channelNumber(1, i)));
            assertEquals(List.of(2, 1, 0), list(3, i -> network.eventNumber(1, i)));
            assertEquals(List.of(1, 2), list(2, i -> network.propositionNumber(1, i)));
            assertSame(Direction.SEND, network.channelDirection(0, 0));
            assertSame(Direction.SEND, network.channelDirection(1, 0), "a channel on no edge has a direction too");
            assertSame(Direction.RECEIVE, network.channelDirection(1, 1));
        }
    }

    /** One location, a clock x, and two loops that use the channel ch in directions of their own. */
    private static Automaton directed(Budget budget, String name) {
        try (AutomatonBuilder builder = new AutomatonBuilder(budget);
                Reservation accounted = budget.reserve(0);
                Reservation scratch = budget.reserve(0)) {
            builder.addLocation();
            builder.addEdge(0, 0);
            builder.setChannel(0, Direction.RECEIVE);
            BooleanFormula.Builder<GuardAtom> guard = new BooleanFormula.Builder<>(scratch, budget.meter());
            GuardAtom atom = Automata.compare(0, Comparison.LESS, Ext.ONE);
            accounted.add(atom.estimatedBytes());
            guard.not(guard.atom(atom), new Position(1, 1));
            builder.setGuard(guard.build(accounted), accounted);
            builder.addEdge(0, 0);
            builder.setChannel(0, Direction.SEND);
            return Automata.build(builder, budget, name, new AutomatonBuilder.Tables(List.of("x"), List.of("ch"),
                    List.of(), List.of(), List.of("home")), Automaton.LocationForm.NAMED);
        }
    }

    @Test
    void automataWithDirectionsAndExtraNamesMakeANetwork() {
        Budget budget = Budget.unlimited();
        ExtraNames extra = new ExtraNames(List.of("x", "y", "y"), List.of("idle"), List.of("e"));
        List<Automaton> automata = List.of(directed(budget, "A"), directed(budget, "B"), directed(budget, "C"));
        try (NetworkDeclaration declaration = NetworkDeclaration.of(SYSTEM, "m.ctm", automata, extra, budget)) {
            Network network = declaration.network();
            assertEquals(List.of("x", "y"), list(network.clockCount(), network::clock), "one shared clock");
            assertEquals(List.of("ch", "idle"), list(network.channelCount(), network::channel));
            assertEquals(List.of("e"), list(network.eventCount(), network::event));
            for (int i = 0; i < 3; i++) {
                int a = i;
                assertEquals(0, network.clockNumber(a, 0));
                assertSame(Direction.RECEIVE, network.direction(a, 0));
                assertSame(Direction.SEND, network.direction(a, 1));
                assertThrows(IllegalArgumentException.class, () -> network.channelDirection(a, 0),
                        "the edges say their directions");
                assertSame(BooleanFormula.Operator.NOT,
                        network.automaton(a).guard(0).orElseThrow().operator(1));
                assertSame(Automaton.LocationForm.NAMED, network.automaton(a).locationForm());
                assertEquals("home", network.automaton(a).location(0));
            }
            long own = network.accountedBytes();
            for (Automaton automaton : automata) {
                own -= automaton.accountedBytes();
            }
            // 280, three automata of 104 with maps of one clock and one channel, five table slots,
            // the first users of two channels, and the texts y, idle and e.
            assertEquals(280 + 3 * (104 + 8 + 8) + 5 * 8 + 8 + 48 + 48 + 48, own);
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void extraNamesAreBorrowedAndTheirTextsAccountedWithTheNetwork() {
        MemoryFaults recording = MemoryFaults.recording();
        Budget budget = recording.budget();
        List<String> clocks = list(100_000, i -> "z" + i);
        ExtraNames many = new ExtraNames(clocks, clocks, clocks);
        assertEquals(0, budget.accountedMemory());
        assertSame(clocks, many.clocks(), "nothing is copied");
        assertSame(clocks, many.channels());
        assertSame(clocks, many.events());
        NetworkDeclaration large = network(budget, many, Automata.loop(budget, Ext.ONE));
        clocks.clear();
        assertEquals("z99999", large.network().clock(100_000), "the network does not need the lists any more");
        large.close();
        assertEquals(0, budget.accountedMemory());

        ExtraNames two = new ExtraNames(List.of("c", "d"), List.of(), List.of());
        // The producer's own charge for the text of d stays with it.
        Budget shared = Budget.unlimited();
        try (Reservation producer = shared.reserve(Dtg.nameBytes("d"))) {
            try (NetworkDeclaration declaration = network(shared, two, Automata.loop(shared, Ext.ONE),
                    Automata.partner(shared, "B", Direction.EITHER))) {
                assertEquals(616, declaration.network().accountedBytes() - 1184 - 792, "c adds nothing");
                assertEquals(48, producer.accountedBytes());
            }
            assertEquals(48, shared.accountedMemory());
        }
        MemoryFaults plan = MemoryFaults.recording();
        network(plan.budget(), two, Automata.loop(plan.budget(), Ext.ONE)).close();
        MemoryFaults first = MemoryFaults.recording();
        Automata.loop(first.budget(), Ext.ONE).close();
        for (int k = first.requests().size() + 1; k <= plan.requests().size(); k++) {
            MemoryFaults faults = MemoryFaults.failingAt(k);
            Automaton a = Automata.loop(faults.budget(), Ext.ONE);
            assertThrows(LimitExceeded.class, () -> network(faults.budget(), two, a));
            assertEquals(1184, faults.budget().accountedMemory(), "after request " + k);
            a.close();
        }
        Automaton a = Automata.loop(shared, Ext.ONE);
        assertThrows(NullPointerException.class,
                () -> network(shared, new ExtraNames(List.of(), Arrays.asList("ok", null), List.of()), a));
        assertEquals(1184, shared.accountedMemory());
        a.close();
        assertThrows(NullPointerException.class, () -> new ExtraNames(null, List.of(), List.of()));
        assertThrows(NullPointerException.class, () -> new ExtraNames(List.of(), null, List.of()));
        assertThrows(NullPointerException.class, () -> new ExtraNames(List.of(), List.of(), null));
    }

    @Test
    void edgesWithoutADirectionNeedAChannelOfTwoAutomataThatAllLeaveItOpen() {
        Budget budget = Budget.unlimited();
        for (Direction second : Direction.values()) {
            List<Automaton> automata = second == Direction.EITHER
                    ? List.of(Automata.partner(budget, "A", Direction.EITHER),
                            Automata.partner(budget, "B", Direction.EITHER),
                            tables(budget, "C", List.of(), List.of("go"), List.of(), List.of()))
                    : List.of(Automata.partner(budget, "A", Direction.EITHER), Automata.partner(budget, "B", second));
            long before = budget.accountedMemory();
            assertThrows(IllegalArgumentException.class,
                    () -> NetworkDeclaration.of(SYSTEM, "A.tg", automata, ExtraNames.NONE, budget));
            assertEquals(before, budget.accountedMemory());
            for (Automaton automaton : automata) {
                assertFalse(automaton.isClosed());
            }
            network(budget, automata.get(0)).close();
            automata.forEach(Automaton::close);
        }
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void wrongArgumentsAreRefused() {
        Budget budget = Budget.unlimited();
        Automaton a = Automata.loop(budget, Ext.ONE);
        List<Automaton> one = List.of(a);
        assertThrows(NullPointerException.class,
                () -> NetworkDeclaration.of(null, "f", one, ExtraNames.NONE, budget));
        assertThrows(NullPointerException.class,
                () -> NetworkDeclaration.of(SYSTEM, null, one, ExtraNames.NONE, budget));
        assertThrows(NullPointerException.class,
                () -> NetworkDeclaration.of(SYSTEM, "f", null, ExtraNames.NONE, budget));
        assertThrows(NullPointerException.class, () -> NetworkDeclaration.of(SYSTEM, "f", one, null, budget));
        assertThrows(NullPointerException.class,
                () -> NetworkDeclaration.of(SYSTEM, "f", one, ExtraNames.NONE, null));
        assertThrows(NullPointerException.class, () -> NetworkDeclaration.of(SYSTEM, "f",
                Arrays.asList(a, null), ExtraNames.NONE, budget));
        assertThrows(IllegalArgumentException.class, () -> network(budget));
        budget.interrupt();
        assertThrows(Interrupted.class, () -> network(budget, a));
        a.close();
        long[] now = {0};
        Budget expired = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, 1, () -> now[0]);
        Automaton late = Automata.loop(expired, Ext.ONE);
        now[0] = 2;
        assertThrows(LimitExceeded.class, () -> network(expired, late));
        late.close();
        assertEquals(0, expired.accountedMemory());
        Budget other = Budget.unlimited();
        assertThrows(IllegalStateException.class, () -> network(other, a));
        assertEquals(0, budget.accountedMemory());
        assertEquals(0, other.accountedMemory());
    }

    @Test
    void aFailureAtAnyRequestLeavesTheAutomataWithTheirOwner() {
        MemoryFaults recording = MemoryFaults.recording();
        Automaton first = Automata.loop(recording.budget(), Ext.ONE);
        Automaton second = Automata.partner(recording.budget(), "B", Direction.EITHER);
        int before = recording.requests().size();
        network(recording.budget(), first, second).close();
        int requests = recording.requests().size();
        assertTrue(requests - before > 15, "requests: " + (requests - before));
        for (int k = before + 1; k <= requests; k++) {
            MemoryFaults faults = MemoryFaults.failingAt(k);
            Automaton a = Automata.loop(faults.budget(), Ext.ONE);
            Automaton b = Automata.partner(faults.budget(), "B", Direction.EITHER);
            assertThrows(LimitExceeded.class, () -> network(faults.budget(), a, b));
            assertFalse(a.isClosed() || b.isClosed(), "at request " + k);
            assertEquals(1184 + 792, faults.budget().accountedMemory(), "after request " + k);
            network(faults.budget(), a, b).close();
            assertEquals(0, faults.budget().accountedMemory());
        }
    }

    @Test
    void anErrorBeforeAConstructionLeavesTheAutomataWithTheirOwner() {
        for (String object : List.of("network", "network declaration")) {
            Budget budget = Budget.unlimited();
            Automaton a = Automata.loop(budget, Ext.ONE);
            Automaton b = Automata.partner(budget, "B", Direction.EITHER);
            boolean[] reached = {false};
            NetworkDeclaration.constructionHook = what -> {
                if (what.equals(object)) {
                    reached[0] = true;
                    throw new AssertionError("injected");
                }
            };
            assertThrows(AssertionError.class, () -> network(budget, a, b));
            assertTrue(reached[0], object);
            assertFalse(a.isClosed() || b.isClosed());
            assertEquals(1184 + 792, budget.accountedMemory());
            NetworkDeclaration.constructionHook = null;
            network(budget, a, b).close();
            assertEquals(0, budget.accountedMemory());
        }
    }

    @Test
    void theMapsAndTablesAreAccountedWhileTheNetworkIsMade() {
        MemoryFaults recording = MemoryFaults.recording();
        Automaton first = Automata.loop(recording.budget(), Ext.ONE);
        Automaton second = Automata.partner(recording.budget(), "B", Direction.EITHER);
        network(recording.budget(), first, second).close();
        // For each of four tables the allowance of its map; five maps of one name; three names.
        assertEquals(4 * 416 + 5 * 8 + 3 * 8, recording.sumAt("Network.table", 4 * 4));
        assertEquals(3 * 96, recording.sumAt("Network$Numbering.number", 3));
        assertEquals(3 * 8 * 8, recording.sumAt("Network$Numbering.grow", 3));
        // The first automaton of the one channel, and its mark in an array of its own.
        assertEquals(8 + 16 + 8, recording.sumAt("Network.firstUsers", 2));
    }

    @Test
    void largeTablesGrowAndArePolled() {
        long[] polls = {0};
        Budget budget = new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
            polls[0]++;
            return 0;
        });
        int size = 100_000;
        Automaton a = tables(budget, "A", list(size, i -> "x" + i), List.of(), List.of(), List.of());
        Automaton b = tables(budget, "B", list(size, i -> "x" + (i + size / 2)), List.of(), List.of(), List.of());
        long before = polls[0];
        try (NetworkDeclaration declaration = network(budget, a, b)) {
            // Each of the 2 * size names counts two units, and each of the 1.5 * size different ones a third.
            assertTrue(polls[0] - before >= (4 * size + size + size / 2) / 1024, "polls: " + (polls[0] - before));
            assertEquals(size + size / 2, declaration.network().clockCount());
            assertEquals(size - 1, declaration.network().clockNumber(1, size / 2 - 1));
            assertEquals(size, declaration.network().clockNumber(1, size / 2));
        }
        assertEquals(0, budget.accountedMemory());
    }
}
