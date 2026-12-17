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

import io.github.joulook.ctphi.cli.api.ExitCode;
import io.github.joulook.ctphi.core.api.Diagnostic;

/**
 * The exit-code rule of a report command, computed from the report body alone: the exit code is
 * the largest of 0 and the codes that apply. An error diagnostic with the code
 * {@link DiagnosticCodes#FEATURE_UNAVAILABLE} gives 6, any other error diagnostic 4; a stop by a
 * resource limit gives 3; a completed check gives 0 if it holds, 1 if it fails and 2 if it is
 * UNKNOWN or has no dense verdict; a check or certificate record with the status LIMIT gives 3; a
 * rejected certificate gives 1. A report whose run was interrupted has no exit code; this rule is
 * then not used.
 */
public final class ExitRule {

    private ExitRule() {
    }

    /**
     * Returns the exit code of a run that was not interrupted.
     *
     * @param report the report body
     * @return the exit code
     * @throws NullPointerException if {@code report} is null
     */
    public static ExitCode of(Report report) {
        Args.nonNull(report, "report");
        int code = 0;
        for (Diagnostic diagnostic : report.diagnostics()) {
            if (diagnostic.severity() == Diagnostic.Severity.ERROR) {
                code = Math.max(code, diagnostic.code().equals(DiagnosticCodes.FEATURE_UNAVAILABLE) ? 6 : 4);
            }
        }
        if (report.stop() != null && report.stop().status() == OperationalStatus.LIMIT) {
            code = Math.max(code, 3);
        }
        for (CheckRecord check : report.checks()) {
            code = Math.max(code, codeOf(check));
        }
        for (CertificateRecord certificate : report.certificates()) {
            code = Math.max(code, switch (certificate.outcome()) {
                case CONFIRMED, INTERRUPTED -> 0;
                case REJECTED -> 1;
                case LIMIT -> 3;
            });
        }
        for (ExitCode exit : ExitCode.values()) {
            if (exit.code() == code) {
                return exit;
            }
        }
        throw new AssertionError(code);
    }

    private static int codeOf(CheckRecord check) {
        if (check instanceof CompletedCheck completed) {
            int code = switch (completed.verdict()) {
                case HOLDS -> 0;
                case FAILS -> 1;
                case UNKNOWN -> 2;
            };
            return completed.dense().status() == DenseResult.Status.NONE ? Math.max(code, 2) : code;
        }
        OperationalStatus status = check instanceof StartedCheck started
                ? started.status() : ((UnevaluatedCheck) check).status();
        return status == OperationalStatus.LIMIT ? 3 : 0;
    }
}
