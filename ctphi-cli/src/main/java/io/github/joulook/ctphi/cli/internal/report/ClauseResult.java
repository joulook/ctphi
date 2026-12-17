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

package io.github.joulook.ctphi.cli.internal.report;

import java.util.List;

/**
 * The value of one clause of a completed check, with its certificate when it has one.
 *
 * <p>A certificate is listed only once the independent checker has confirmed it: a certificate it
 * rejects ends the run with an internal error and no report.
 *
 * @param job the id of the job that decided the clause
 * @param value the value of the clause
 * @param decides whether the clause's value decides the verdict of the check
 * @param certificate the file name of the clause's certificate, or {@code null} when it has none;
 *     only a false clause has one, and every false clause that decides the verdict has one
 * @param evidence how the certificate was built and checked, allowed in
 *     {@link Guarantee.Place#EVIDENCE}, each once; not empty exactly when a certificate is given
 */
public record ClauseResult(String job, Value value, boolean decides, String certificate, List<Guarantee> evidence) {

    /** The values of a clause. */
    public enum Value {
        /** The clause is true. */
        TRUE("true"),
        /** The clause is false. */
        FALSE("false"),
        /** The clause's value is unknown. */
        UNKNOWN("?");

        private final String id;

        Value(String id) {
            this.id = id;
        }

        /**
         * Returns the value as reports print it.
         *
         * @return {@code true}, {@code false} or {@code ?}
         */
        public String id() {
            return id;
        }
    }

    /**
     * Checks the components and copies the list.
     *
     * @param job the id of the job that decided the clause
     * @param value the value of the clause
     * @param decides whether the clause's value decides the verdict of the check
     * @param certificate the file name of the clause's certificate, or {@code null} when it has
     *     none; only a false clause has one, and every false clause that decides the verdict has
     *     one
     * @param evidence how the certificate was built and checked, allowed in {@link
     *     Guarantee.Place#EVIDENCE}, each once; not empty exactly when a certificate is given
     * @throws NullPointerException if {@code job}, {@code value}, {@code evidence} or a guarantee is
     *     null
     * @throws IllegalArgumentException if a certificate is given for a clause that is not false, a
     *     false clause that decides the verdict has none, the evidence is not given exactly with a
     *     certificate, a guarantee is not evidence, or a guarantee repeats
     */
    public ClauseResult {
        Args.nonNull(job, "job");
        Args.nonNull(value, "value");
        evidence = Args.copy(evidence, "evidence");
        if (certificate != null && value != Value.FALSE) {
            throw new IllegalArgumentException("only a false clause has a certificate");
        }
        if (certificate == null && decides && value == Value.FALSE) {
            throw new IllegalArgumentException("a false clause that decides the verdict has a certificate");
        }
        if (evidence.isEmpty() != (certificate == null)) {
            throw new IllegalArgumentException("evidence is listed with a certificate, and only with one");
        }
        for (Guarantee guarantee : evidence) {
            if (!guarantee.allowedIn(Guarantee.Place.EVIDENCE)) {
                throw new IllegalArgumentException(guarantee.id() + " is not an evidence guarantee");
            }
        }
        Args.distinct(evidence, "the evidence");
    }
}
