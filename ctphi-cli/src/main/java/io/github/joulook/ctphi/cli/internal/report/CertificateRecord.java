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

import io.github.joulook.ctphi.core.api.LimitExceeded;

/**
 * The record of one replayed certificate in a {@code replay} report. The outcome is a replay
 * verdict, CONFIRMED or REJECTED, or one of the two operational statuses, which are no verdict.
 *
 * @param file the path of the certificate as given on the command line; not empty
 * @param sha256 the SHA-256 digest of the certificate, 64 lower-case hexadecimal digits
 * @param check the id of the check the certificate records; not empty
 * @param job the id of the job the certificate records; not empty
 * @param outcome the outcome
 * @param reason why the certificate was rejected; given exactly for {@link Outcome#REJECTED}
 * @param started for an operational outcome, whether the replay of the certificate had started;
 *     {@code null} for a replay verdict
 * @param limit the kind of limit for {@link Outcome#LIMIT}; {@code null} otherwise
 */
public record CertificateRecord(String file, String sha256, String check, String job, Outcome outcome, String reason,
        Boolean started, LimitExceeded.Kind limit) {

    /** The outcomes of a replayed certificate. */
    public enum Outcome {
        /** The certificate was confirmed. */
        CONFIRMED,
        /** The certificate was rejected. */
        REJECTED,
        /** A resource limit ended or prevented the replay. */
        LIMIT,
        /** An interrupt ended or prevented the replay. */
        INTERRUPTED
    }

    /**
     * Checks the components.
     *
     * @param file the path of the certificate as given on the command line; not empty
     * @param sha256 the SHA-256 digest of the certificate, 64 lower-case hexadecimal digits
     * @param check the id of the check the certificate records; not empty
     * @param job the id of the job the certificate records; not empty
     * @param outcome the outcome
     * @param reason why the certificate was rejected; given exactly for {@link Outcome#REJECTED}
     * @param started for an operational outcome, whether the replay of the certificate had started;
     *     {@code null} for a replay verdict
     * @param limit the kind of limit for {@link Outcome#LIMIT}; {@code null} otherwise
     * @throws NullPointerException if {@code file}, {@code sha256}, {@code check}, {@code job} or
     *     {@code outcome} is null
     * @throws IllegalArgumentException if {@code file}, {@code check} or {@code job} is empty,
     *     {@code sha256} is not a digest, or {@code reason},
     *     {@code started} or {@code limit} is not given exactly for the outcomes above
     */
    public CertificateRecord {
        Args.nonNull(file, "file");
        Args.nonNull(sha256, "sha256");
        Args.nonNull(check, "check");
        Args.nonNull(job, "job");
        Args.nonNull(outcome, "outcome");
        if (file.isEmpty() || check.isEmpty() || job.isEmpty()) {
            throw new IllegalArgumentException("a certificate record names a file, a check and a job");
        }
        InputFile.requireDigest(sha256);
        if ((reason != null) != (outcome == Outcome.REJECTED)) {
            throw new IllegalArgumentException("a reason is given for a rejection, and only for it");
        }
        boolean operational = outcome == Outcome.LIMIT || outcome == Outcome.INTERRUPTED;
        if ((started != null) != operational) {
            throw new IllegalArgumentException("an operational outcome states whether the replay had started");
        }
        if ((limit != null) != (outcome == Outcome.LIMIT)) {
            throw new IllegalArgumentException("a limit kind is given for a limit, and only for it");
        }
    }

    /**
     * Returns whether the outcome is operational, LIMIT or INTERRUPTED, rather than a replay verdict.
     *
     * @return {@code true} for LIMIT and INTERRUPTED
     */
    public boolean operational() {
        return started != null;
    }
}
