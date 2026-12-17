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
 * The diagnostic codes whose meaning the report schema fixes. Other codes may appear; an error
 * with any code other than {@link #FEATURE_UNAVAILABLE} is a rejected input.
 */
public final class DiagnosticCodes {

    /** An input file could not be read completely; the input is rejected, exit code 4. */
    public static final String IO_READ = "E-IO-READ";

    /** A {@code --check} id names no check of the property file; the input is rejected, exit code 4. */
    public static final String CHECK_UNKNOWN = "E-CHECK-UNKNOWN";

    /**
     * An input needs a model kind or feature that this build does not implement; exit code 6.
     */
    public static final String FEATURE_UNAVAILABLE = "E-FEATURE-UNAVAILABLE";

    private DiagnosticCodes() {
    }
}
