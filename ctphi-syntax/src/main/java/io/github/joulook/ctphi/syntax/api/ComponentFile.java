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

import io.github.joulook.ctphi.core.api.Accounted;
import io.github.joulook.ctphi.core.api.Automaton;
import io.github.joulook.ctphi.core.api.Name;
import io.github.joulook.ctphi.syntax.internal.FileReading;
import java.util.List;
import java.util.Optional;

/**
 * The result of reading one component file ({@code .tg}) with {@link TgReader}: one timed automaton
 * of a network, or, for a file with an error, what the checks across files still use.
 *
 * <p>The result holds its names and its automaton, whose accounting {@link #close} gives back. The
 * network step takes the automaton out of the result when it makes a network, which then holds it;
 * the names stay with the result.
 */
public final class ComponentFile implements Accounted {

    private final FileReading.Component read;
    /** The automaton while the result holds it; null for a file with an error and once it is taken. */
    private Automaton automaton;

    /**
     * Creates the result, which takes over what was read.
     *
     * @param read what was read
     */
    ComponentFile(FileReading.Component read) {
        this.read = read;
        this.automaton = read.automaton();
    }

    /**
     * Returns the path of the file, as given to the reader.
     *
     * @return the path
     */
    public String file() {
        return read.file();
    }

    /**
     * Returns the name of the component: the name of the file without {@code .tg}. It need not be an
     * identifier; if it is none, the file has an error.
     *
     * @return the name
     */
    public String component() {
        return read.component();
    }

    /**
     * Tells whether the file was read to its end without an error that ends it: an encoding error, a
     * syntax error, a number that is too long, or a mark of a file that Kronos generated.
     *
     * @return whether the names of the file are known
     */
    public boolean parsed() {
        return read.parsed();
    }

    /**
     * Tells whether the file has an error, of reading or of the checks that need this file only.
     * Warnings are no errors.
     *
     * @return whether the file gives no automaton
     */
    public boolean hasError() {
        return read.failed();
    }

    /**
     * Returns the clocks that the file declares, each at its first occurrence, in file order.
     * Reserved words are left out here and in the other lists of names.
     *
     * @return the clocks; empty if the file was not {@link #parsed}
     */
    public List<Name> clocks() {
        return read.clocks();
    }

    /**
     * Returns the labels that the file declares in {@code #sync}, each at its first occurrence, in
     * file order.
     *
     * @return the labels; empty if the file was not {@link #parsed}
     */
    public List<Name> syncLabels() {
        return read.syncLabels();
    }

    /**
     * Returns the labels on the edges, each at its first occurrence on an edge, in file order.
     *
     * @return the labels; empty if the file was not {@link #parsed}
     */
    public List<Name> edgeLabels() {
        return read.edgeLabels();
    }

    /**
     * Returns the propositions of the locations, each at its first occurrence, in file order. The
     * mark {@code init} is none.
     *
     * @return the propositions; empty if the file was not {@link #parsed}
     */
    public List<Name> propositions() {
        return read.propositions();
    }

    /**
     * Returns the automaton that the result holds.
     *
     * @return the automaton; empty if the file has an error, and once a network has taken it
     */
    public Optional<Automaton> automaton() {
        return Optional.ofNullable(automaton);
    }

    /**
     * Returns what was read, for the checks across files.
     *
     * @return what was read
     */
    FileReading.Component read() {
        return read;
    }

    /** Gives up the automaton, which a network holds from now on. Cannot fail. */
    void releaseAutomaton() {
        automaton = null;
    }

    /**
     * Returns the SHA-256 digest of all bytes of the file.
     *
     * @return the digest, 64 lower-case hexadecimal digits
     */
    public String sha256() {
        return read.sha256();
    }

    /**
     * Returns the bytes of the result, its names, and the automaton if it still holds it.
     *
     * @return the accounted bytes; 0 once closed
     */
    @Override
    public long accountedBytes() {
        return read.storage().accountedBytes() + (automaton == null ? 0 : automaton.accountedBytes());
    }

    @Override
    public boolean isClosed() {
        return read.storage().isClosed();
    }

    /** Closes the automaton if the result still holds it, and gives back the accounting of the names. */
    @Override
    public void close() {
        if (automaton != null) {
            automaton.close();
        }
        read.storage().close();
    }
}
