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

import io.github.joulook.ctphi.replay.api.WitnessKind;
import java.math.BigInteger;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * The content of a certificate file that has the required form: its header, its nodes, its parts and
 * its three positions. Whoever reads the file holds the accounted memory of it. The object does not
 * change after its construction.
 *
 * <p>Nodes are numbered from 1, as in the file, and are kept in arrays: one byte for the form and
 * three numbers, whose meaning depends on the form. Parts are numbered from 0 here. A position is a
 * boundary of the path: 0 is its start, {@code i} the end of its {@code i}-th part.
 */
public final class Certificate {

    /** The form of a node that is one step along an edge. */
    static final byte STEP = 0;
    /** The form of a node that is one node followed by another. */
    static final byte CAT = 1;
    /** The form of a node that is one node repeated. */
    static final byte POW = 2;

    private final List<String> modelDigests;
    private final String propertyDigest;
    private final String check;
    private final String job;
    private final WitnessKind witness;
    private final Map<String, Integer> stateNames;
    private final int start;
    private final Path path;

    /**
     * The nodes, parts and positions. The arrays may be longer than what they hold.
     *
     * @param nodeCount the number of nodes
     * @param forms per node, its form
     * @param first per node: the index of a state name, or a node
     * @param second per node: the number of an edge, a node, or the index of an exponent
     * @param third per node: the index of a duration, for a step only
     * @param numbers the durations and exponents
     * @param partCount the number of parts
     * @param parts per part, its node
     * @param trigger the position of the trigger
     * @param decided the position where the violation is decided
     * @param loop the position from which the path is repeated
     */
    record Path(int nodeCount, byte[] forms, int[] first, int[] second, int[] third, BigInteger[] numbers,
            int partCount, int[] parts, int trigger, int decided, int loop) {
    }

    /**
     * Creates the content, which takes over the collections and arrays.
     *
     * @param modelDigests the digests of the model files, in file order
     * @param propertyDigest the digest of the property file
     * @param check the id of the check
     * @param job the name of the job
     * @param witness the witness kind
     * @param stateNames the distinct names of states, each with its index from 0
     * @param start the index of the name of the start state
     * @param path the nodes, parts and positions
     */
    Certificate(List<String> modelDigests, String propertyDigest, String check, String job, WitnessKind witness,
            Map<String, Integer> stateNames, int start, Path path) {
        this.modelDigests = Collections.unmodifiableList(modelDigests);
        this.propertyDigest = propertyDigest;
        this.check = check;
        this.job = job;
        this.witness = witness;
        this.stateNames = stateNames;
        this.start = start;
        this.path = path;
    }

    /**
     * Returns the digests of the model files.
     *
     * @return the digests, in file order
     */
    public List<String> modelDigests() {
        return modelDigests;
    }

    /**
     * Returns the digest of the property file.
     *
     * @return the digest
     */
    public String propertyDigest() {
        return propertyDigest;
    }

    /**
     * Returns the id of the check.
     *
     * @return the id
     */
    public String check() {
        return check;
    }

    /**
     * Returns the name of the job.
     *
     * @return the name
     */
    public String job() {
        return job;
    }

    /**
     * Returns the witness kind.
     *
     * @return the kind
     */
    public WitnessKind witness() {
        return witness;
    }

    /**
     * Returns the number of distinct state names, whose indices are below it.
     *
     * @return the number
     */
    int stateNameCount() {
        return stateNames.size();
    }

    /**
     * Returns the index of a state name.
     *
     * @param name the name
     * @return its index, or -1 if the certificate does not contain it
     */
    int stateNameIndex(String name) {
        return stateNames.getOrDefault(name, -1);
    }

    /**
     * Returns the index of the name of the start state.
     *
     * @return the index
     */
    int start() {
        return start;
    }

    /**
     * Returns the nodes, parts and positions.
     *
     * @return the path; its arrays are not to be changed
     */
    Path path() {
        return path;
    }
}
