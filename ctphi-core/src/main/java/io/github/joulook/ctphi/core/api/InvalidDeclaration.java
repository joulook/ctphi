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

/**
 * A declaration that was read to its end but has a fault of its own: its kind, its name and its
 * vocabulary, and no graph. Checks on it are still checked against its vocabulary, but no check
 * is run on it.
 *
 * <p>The vocabulary is the events in the order of their declaration, then the other
 * propositions in theirs, so a number denotes an event exactly when it is below
 * {@link #eventCount}. It is accounted at 16 bytes for its array's header and
 * {@link #vocabularyBytes} per name, with a reservation
 * that the reader made while it read the names and hands over to the declaration; {@link #close}
 * closes it.
 */
public final class InvalidDeclaration implements ModelDeclaration {

    private final Kind kind;
    private final String file;
    private final Name name;
    private final String[] vocabulary;
    private final int eventCount;
    private final Reservation storage;

    /**
     * Creates the declaration, which takes over the array of names and the reservation: the caller
     * no longer uses or closes them.
     *
     * @param kind the kind
     * @param file the path of the file that declares it, as given on the command line
     * @param name the name of the declaration, at its position
     * @param vocabulary the events, then the other propositions
     * @param eventCount the number of events, the first names of the vocabulary
     * @param storage the reservation that accounts the vocabulary
     * @throws NullPointerException if an argument or a name of the vocabulary is null
     * @throws IllegalArgumentException if {@code eventCount} is negative or above the number of names
     * @throws IllegalStateException if the reservation is closed
     */
    public InvalidDeclaration(Kind kind, String file, Name name, String[] vocabulary, int eventCount,
            Reservation storage) {
        PropertyArgs.nonNull(kind, "kind");
        PropertyArgs.nonNull(file, "file");
        PropertyArgs.nonNull(name, "name");
        PropertyArgs.nonNull(vocabulary, "vocabulary");
        PropertyArgs.nonNull(storage, "storage");
        for (int i = 0; i < vocabulary.length; i++) {
            if (vocabulary[i] == null) {
                throw new NullPointerException("vocabulary[" + i + "]");
            }
        }
        if (eventCount < 0 || eventCount > vocabulary.length) {
            throw new IllegalArgumentException("event count " + eventCount + " for " + vocabulary.length + " names");
        }
        if (storage.isClosed()) {
            throw new IllegalStateException("the reservation is closed");
        }
        this.kind = kind;
        this.file = file;
        this.name = name;
        this.vocabulary = vocabulary;
        this.eventCount = eventCount;
        this.storage = storage;
    }

    /**
     * Returns the accounted bytes of one name of the vocabulary: its slot and its text as a graph
     * accounts it. The declaration keeps no index of its names.
     *
     * @param length the number of characters of the name
     * @return the bytes
     * @throws IllegalArgumentException if {@code length} is negative
     */
    public static long vocabularyBytes(int length) {
        return DtgDeclaration.stateNameBytes(length);
    }

    @Override
    public Kind kind() {
        return kind;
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
     * Returns the number of names of the vocabulary.
     *
     * @return the number
     */
    public int vocabularySize() {
        return vocabulary.length;
    }

    /**
     * Returns one name of the vocabulary.
     *
     * @param number its number, from 0
     * @return the name
     * @throws IndexOutOfBoundsException if {@code number} is not below {@link #vocabularySize}
     */
    public String vocabularyName(int number) {
        return vocabulary[number];
    }

    /**
     * Returns the number of events, the first names of the vocabulary.
     *
     * @return the number
     */
    public int eventCount() {
        return eventCount;
    }

    @Override
    public long accountedBytes() {
        return storage.accountedBytes();
    }

    @Override
    public boolean isClosed() {
        return storage.isClosed();
    }

    @Override
    public void close() {
        storage.close();
    }
}
