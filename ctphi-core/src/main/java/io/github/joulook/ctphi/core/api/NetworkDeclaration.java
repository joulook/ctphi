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

import java.util.List;
import java.util.function.Consumer;

/**
 * The declaration of a network of timed automata, whose kind is
 * {@link ModelDeclaration.Kind#NETWORK}. {@link #of} makes the network and its declaration together.
 *
 * <p>The network and its automata account their own memory. The declaration accounts in addition
 * {@value #DECLARATION_BYTES} bytes for itself and its name, and the estimate of the text of the
 * name. {@link #close} closes all of them.
 */
public final class NetworkDeclaration implements ModelDeclaration {

    /** The object, its reservation, and the record and position of its name. */
    static final long DECLARATION_BYTES = 48 + 64 + 56;

    /**
     * A test hook, null otherwise: run with {@code "network"} and {@code "network declaration"} just
     * before the object of that name is constructed, so that a test can make the construction fail.
     */
    static volatile Consumer<String> constructionHook;

    /**
     * Names that a network has in addition to those of its automata, for example of a clock that is
     * declared and that no automaton uses. The lists are borrowed, not copied: they belong to their
     * maker, who accounts them and must not change them while {@link NetworkDeclaration#of} runs. The
     * network accounts the text of every name it takes from them, so that they can be given up after it.
     *
     * @param clocks the clocks
     * @param channels the channels
     * @param events the events
     */
    public record ExtraNames(List<String> clocks, List<String> channels, List<String> events) {

        /** No extra names. */
        public static final ExtraNames NONE = new ExtraNames(List.of(), List.of(), List.of());

        /**
         * Checks that the lists are given.
         *
         * @param clocks the clocks
         * @param channels the channels
         * @param events the events
         * @throws NullPointerException if a list is null
         */
        public ExtraNames {
            PropertyArgs.nonNull(clocks, "clocks");
            PropertyArgs.nonNull(channels, "channels");
            PropertyArgs.nonNull(events, "events");
        }
    }

    private final Name name;
    private final String file;
    private final Network network;
    private final Reservation storage;

    private NetworkDeclaration(Name name, String file, Network network, Reservation storage) {
        this.name = name;
        this.file = file;
        this.network = network;
        this.storage = storage;
    }

    /**
     * Makes a network of the given automata, and its declaration.
     *
     * <p>The declaration takes the automata over only when this method returns: from then on closing
     * the declaration closes them, and the caller no longer does. When the method throws, whatever
     * the reason, it has given back everything it reserved and has closed no automaton, so the
     * caller still owns them and may use them again.
     *
     * <p>It polls on entry. Its time is linear in the sizes of the automata's tables, their numbers
     * of edges and the extra names. While it runs it accounts, besides what the network keeps, one
     * map from names to numbers at a time with the table being built, and a mark of one byte per
     * channel. The budget's states are not claimed: a location is no state of a graph.
     *
     * @param name the name of the network, at its position
     * @param file the path of the file that declares it, or of its first automaton
     * @param automata the automata in the order of the network, distinct objects accounted on
     *     {@code budget}
     * @param extra names of the network besides those of its automata; their texts are accounted
     *     with the network
     * @param budget the budget
     * @return the declaration
     * @throws NullPointerException if an argument, an automaton or an extra name is null
     * @throws IllegalArgumentException if there is no automaton, or if edges on one channel do not
     *     say their direction although others do or more than two automata have the channel
     * @throws IllegalStateException if an automaton is closed
     * @throws LimitExceeded if the budget is exhausted
     * @throws Interrupted if the interrupt flag of the budget is set
     */
    public static NetworkDeclaration of(Name name, String file, List<Automaton> automata, ExtraNames extra,
            Budget budget) {
        PropertyArgs.nonNull(name, "name");
        PropertyArgs.nonNull(file, "file");
        PropertyArgs.nonNull(automata, "automata");
        PropertyArgs.nonNull(extra, "extra");
        PropertyArgs.nonNull(budget, "budget");
        Budget.Meter meter = budget.meter();
        if (automata.isEmpty()) {
            throw new IllegalArgumentException("a network needs an automaton");
        }
        for (int i = 0; i < automata.size(); i++) {
            meter.tick();
            if (PropertyArgs.nonNull(automata.get(i), "automata[" + i + "]").isClosed()) {
                throw new IllegalStateException("automaton " + i + " is closed");
            }
        }
        Network network = Network.of(automata, extra, budget, meter);
        Reservation storage = null;
        boolean handedOver = false;
        try {
            storage = budget.reserve(DECLARATION_BYTES + Dtg.nameBytes(name.text()));
            beforeConstruction("network declaration");
            NetworkDeclaration declaration = new NetworkDeclaration(name, file, network, storage);
            handedOver = true;
            return declaration;
        } finally {
            if (!handedOver) {
                if (storage != null) {
                    storage.close();
                }
                network.closeTables();
            }
        }
    }

    /**
     * Runs the test hook, if a test set one.
     *
     * @param what the name of the object about to be constructed
     */
    static void beforeConstruction(String what) {
        Consumer<String> hook = constructionHook;
        if (hook != null) {
            hook.accept(what);
        }
    }

    /**
     * Returns {@link ModelDeclaration.Kind#NETWORK}.
     *
     * @return the kind
     */
    @Override
    public Kind kind() {
        return Kind.NETWORK;
    }

    @Override
    public Name name() {
        return name;
    }

    @Override
    public String file() {
        return file;
    }

    /**
     * Returns the network, which the declaration holds.
     *
     * @return the network
     */
    public Network network() {
        return network;
    }

    /**
     * Returns the bytes of the declaration, of the network and of its automata.
     *
     * @return the accounted bytes; 0 once closed
     */
    @Override
    public long accountedBytes() {
        return storage.accountedBytes() + network.accountedBytes();
    }

    @Override
    public boolean isClosed() {
        return storage.isClosed();
    }

    @Override
    public void close() {
        network.close();
        storage.close();
    }
}
