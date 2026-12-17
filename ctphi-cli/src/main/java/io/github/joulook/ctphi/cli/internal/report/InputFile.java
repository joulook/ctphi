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

import java.util.regex.Pattern;

/**
 * An input file of a run, as a report lists it.
 *
 * @param path the path as given on the command line, not empty
 * @param kind the kind of the file
 * @param sha256 the SHA-256 digest of the complete bytes of the file as 64 lower-case hexadecimal
 *     digits, or {@code null} when the run did not read the complete file
 */
public record InputFile(String path, InputKind kind, String sha256) {

    private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");

    /**
     * Checks the components.
     *
     * @param path the path as given on the command line, not empty
     * @param kind the kind of the file
     * @param sha256 the SHA-256 digest of the complete bytes of the file as 64 lower-case
     *     hexadecimal digits, or {@code null} when the run did not read the complete file
     * @throws NullPointerException if {@code path} or {@code kind} is null
     * @throws IllegalArgumentException if {@code path} is empty, or {@code sha256} is neither null
     *     nor 64 lower-case hexadecimal digits
     */
    public InputFile {
        Args.nonNull(path, "path");
        Args.nonNull(kind, "kind");
        if (path.isEmpty()) {
            throw new IllegalArgumentException("an input path is not empty");
        }
        if (sha256 != null) {
            requireDigest(sha256);
        }
    }

    /**
     * Checks that {@code sha256} is 64 lower-case hexadecimal digits.
     *
     * @param sha256 the text to check
     * @throws IllegalArgumentException if it is not
     */
    static void requireDigest(String sha256) {
        if (!DIGEST.matcher(sha256).matches()) {
            throw new IllegalArgumentException("not a SHA-256 digest in lower-case hexadecimal");
        }
    }

    /**
     * Returns this input with the digest of its complete bytes.
     *
     * @param digest 64 lower-case hexadecimal digits
     * @return the input with the digest
     * @throws NullPointerException if {@code digest} is null
     * @throws IllegalArgumentException if {@code digest} is not of that form
     */
    public InputFile withSha256(String digest) {
        if (digest == null) {
            throw new NullPointerException("digest");
        }
        return new InputFile(path, kind, digest);
    }
}
