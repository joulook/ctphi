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

package io.github.joulook.ctphi.replay.internal;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Dtg;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.Ext;
import io.github.joulook.ctphi.core.api.Reservation;
import java.math.BigInteger;
import java.util.Arrays;

/**
 * Checks that the path of a certificate is a path of the model from its initial state whose last
 * section can be repeated for ever and takes time. The infinite path that repeats this section is
 * then a run of the model in which time passes every bound.
 *
 * <p>The path is not expanded. Each node is summarised once by its first and last state, its duration
 * and the numbers of occurrences of two events at the states that its steps enter; the state in which
 * it starts is not counted. The parts then add up these summaries.
 */
final class PathReplay {

    /**
     * What is known at a boundary between parts.
     *
     * @param state the state
     * @param time the time since the start of the path
     * @param firstCount the number of occurrences of the first event so far, this state and the first
     *     state of the path included
     * @param secondCount the same for the second event
     * @param bytes the bytes accounted for the three numbers
     */
    record Boundary(int state, BigInteger time, BigInteger firstCount, BigInteger secondCount, long bytes) {
    }

    private final DtgDeclaration model;
    private final Dtg graph;
    private final int firstEvent;
    private final int secondEvent;
    private final Certificate certificate;
    private final Certificate.Path path;
    private final Reservation storage;
    private final Budget.Meter meter;
    private final Arithmetic arithmetic;

    /** Per state name of the certificate, the state, or -1. */
    private final int[] states;
    /** The summaries: per node, from 0. */
    private final int[] sources;
    private final int[] targets;
    private final BigInteger[] durations;
    private final BigInteger[] firstCounts;
    private final BigInteger[] secondCounts;

    private Boundary trigger;
    private Boundary decided;
    private Boundary loop;
    private Boundary end;

    /**
     * Creates the check, with the storage of its tables.
     *
     * @param model the model
     * @param firstEvent the number of the first event to count
     * @param secondEvent the number of the second event to count
     * @param certificate the certificate
     * @param storage takes the bytes of everything made here; the caller closes it
     * @param meter counts the work
     */
    PathReplay(DtgDeclaration model, int firstEvent, int secondEvent, Certificate certificate, Reservation storage,
            Budget.Meter meter) {
        this.model = model;
        this.graph = model.dtg();
        this.firstEvent = firstEvent;
        this.secondEvent = secondEvent;
        this.certificate = certificate;
        this.path = certificate.path();
        this.storage = storage;
        this.meter = meter;
        this.arithmetic = new Arithmetic(storage, meter);
        int names = certificate.stateNameCount();
        int nodes = path.nodeCount();
        storage.add(Sizes.ARRAY + 4L * names + 2 * (Sizes.ARRAY + 4L * nodes) + 3 * (Sizes.ARRAY + Sizes.SLOT * nodes));
        states = new int[names];
        sources = new int[nodes];
        targets = new int[nodes];
        durations = new BigInteger[nodes];
        firstCounts = new BigInteger[nodes];
        secondCounts = new BigInteger[nodes];
    }

    /**
     * Checks the start state, the nodes, the parts and the loop, in this order.
     *
     * @return the reason for which the path is refused, or null if it is right
     */
    String check() {
        findStates();
        int start = states[certificate.start()];
        if (start < 0) {
            return Reason.START_UNKNOWN.text();
        }
        if (start != graph.initialState().getAsInt()) {
            return Reason.START_NOT_INITIAL.text();
        }
        for (int node = 0; node < path.nodeCount(); node++) {
            meter.tick();
            Reason reason = switch (path.forms()[node]) {
                case Certificate.STEP -> step(node);
                case Certificate.CAT -> sequence(node);
                default -> repetition(node);
            };
            if (reason != null) {
                return reason.text(node + 1);
            }
        }
        return parts(start);
    }

    /**
     * Returns what is known at the position of the trigger.
     *
     * @return the boundary, after a successful check
     */
    Boundary trigger() {
        return trigger;
    }

    /**
     * Returns what is known at the decided position.
     *
     * @return the boundary, after a successful check
     */
    Boundary decided() {
        return decided;
    }

    /**
     * Returns what is known at the end of the path.
     *
     * @return the boundary, after a successful check
     */
    Boundary end() {
        return end;
    }

    private void findStates() {
        meter.add(states.length);
        Arrays.fill(states, -1);
        for (int state = 0; state < graph.stateCount(); state++) {
            meter.tick();
            int name = certificate.stateNameIndex(model.stateName(state));
            if (name >= 0) {
                states[name] = state;
            }
        }
    }

    private Reason step(int node) {
        int source = states[path.first()[node]];
        if (source < 0) {
            return Reason.SOURCE_UNKNOWN;
        }
        int number = path.second()[node];
        if (number > graph.edgeEnd(source) - graph.edgeStart(source)) {
            return Reason.EDGE_UNKNOWN;
        }
        int edge = graph.edgeStart(source) + (number - 1);
        BigInteger duration = path.numbers()[path.third()[node]];
        Ext elapsed = Ext.of(duration);
        if (elapsed.compareTo(graph.lower(edge)) < 0 || elapsed.compareTo(graph.upper(edge)) > 0) {
            return Reason.DURATION;
        }
        int target = graph.target(edge);
        summary(node, source, target, duration, occurrences(target, firstEvent), occurrences(target, secondEvent));
        return null;
    }

    private Reason sequence(int node) {
        int before = path.first()[node] - 1;
        int after = path.second()[node] - 1;
        if (targets[before] != sources[after]) {
            return Reason.SEQUENCE;
        }
        summary(node, sources[before], targets[after],
                arithmetic.sum(durations[before], durations[after]),
                arithmetic.sum(firstCounts[before], firstCounts[after]),
                arithmetic.sum(secondCounts[before], secondCounts[after]));
        return null;
    }

    private Reason repetition(int node) {
        int repeated = path.first()[node] - 1;
        if (targets[repeated] != sources[repeated]) {
            return Reason.REPETITION;
        }
        BigInteger exponent = path.numbers()[path.second()[node]];
        summary(node, sources[repeated], targets[repeated],
                arithmetic.product(durations[repeated], exponent),
                arithmetic.product(firstCounts[repeated], exponent),
                arithmetic.product(secondCounts[repeated], exponent));
        return null;
    }

    private void summary(int node, int source, int target, BigInteger duration, BigInteger first, BigInteger second) {
        sources[node] = source;
        targets[node] = target;
        durations[node] = duration;
        firstCounts[node] = first;
        secondCounts[node] = second;
    }

    /** Goes along the parts and keeps what is known at the three positions and at the end. */
    private String parts(int start) {
        Boundary current = new Boundary(start, BigInteger.ZERO, occurrences(start, firstEvent),
                occurrences(start, secondEvent), 0);
        keep(0, current);
        for (int part = 0; part < path.partCount(); part++) {
            meter.tick();
            int node = path.parts()[part] - 1;
            if (sources[node] != current.state()) {
                return Reason.PART.text(part + 1);
            }
            long before = storage.accountedBytes();
            BigInteger time = arithmetic.sum(current.time(), durations[node]);
            BigInteger first = arithmetic.sum(current.firstCount(), firstCounts[node]);
            BigInteger second = arithmetic.sum(current.secondCount(), secondCounts[node]);
            long bytes = storage.accountedBytes() - before;
            if (current != trigger && current != decided && current != loop) {
                storage.remove(current.bytes());
            }
            current = new Boundary(targets[node], time, first, second, bytes);
            keep(part + 1, current);
        }
        end = current;
        if (loop.state() != end.state()) {
            return Reason.LOOP_OPEN.text();
        }
        if (loop.time().compareTo(end.time()) >= 0) {
            return Reason.LOOP_WITHOUT_TIME.text();
        }
        return null;
    }

    private void keep(int index, Boundary boundary) {
        if (index == path.trigger()) {
            trigger = boundary;
        }
        if (index == path.decided()) {
            decided = boundary;
        }
        if (index == path.loop()) {
            loop = boundary;
        }
    }

    private BigInteger occurrences(int state, int event) {
        return graph.labelContains(graph.label(state), event) ? BigInteger.ONE : BigInteger.ZERO;
    }
}
