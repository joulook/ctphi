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

/**
 * A distinct-timestamps precheck of a completed check: whether distinct occurrences of one event
 * have distinct timestamps on every divergent run. The precheck is decided exactly, so its result
 * has two values; it never decides the check by itself and has no certificate.
 *
 * @param job the job of the precheck, one of the check's compiled jobs
 * @param event the event it is about
 * @param result its result
 */
public record Precheck(String job, String event, Result result) {

    /** The results of a precheck. */
    public enum Result {
        /** Distinct occurrences of the event have distinct timestamps on every divergent run. */
        PASSED("passed"),
        /** Some divergent run has two occurrences of the event at one timestamp. */
        FAILED("failed");

        private final String id;

        Result(String id) {
            this.id = id;
        }

        /**
         * Returns the name of the result in reports.
         *
         * @return {@code passed} or {@code failed}
         */
        public String id() {
            return id;
        }
    }

    /**
     * Checks the components.
     *
     * @param job the job of the precheck
     * @param event the event it is about
     * @param result its result
     * @throws NullPointerException if a component is null
     */
    public Precheck {
        Args.nonNull(job, "job");
        Args.nonNull(event, "event");
        Args.nonNull(result, "result");
    }
}
