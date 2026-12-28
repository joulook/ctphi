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

package io.github.joulook.ctphi.replay.api;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.CheckDeclaration;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.Interrupted;
import io.github.joulook.ctphi.core.api.LimitExceeded;
import io.github.joulook.ctphi.core.api.Position;
import io.github.joulook.ctphi.replay.internal.Texts;
import io.github.joulook.ctphi.syntax.api.PropertyFile;
import java.util.List;
import java.util.OptionalInt;

/**
 * Compares a certificate with the files that it is replayed against: they must be the ones for which
 * it was made, byte for byte and in the same order, and the property file must have its check.
 */
public final class CertificateStep {

    /** The line of the first model digest in every certificate file. */
    private static final int FIRST_MODEL_LINE = 3;

    private CertificateStep() {
    }

    /**
     * Compares a certificate with the files given. The first difference is reported, no other.
     *
     * @param certificate the certificate, which was parsed
     * @param modelPaths the path of each model file as given on the command line, in this order
     * @param modelDigests the SHA-256 digest of each model file, in the same order, in lower-case
     *     hexadecimal digits
     * @param property the property file, which was parsed
     * @param budget counts the work
     * @param sink takes the diagnostic
     * @return the number of the check that the certificate names among the checks of the property
     *     file, from 0; empty after a diagnostic
     * @throws NullPointerException if an argument or an element of a list is null
     * @throws IllegalArgumentException if the two lists differ in their length
     * @throws IllegalStateException if the certificate or the property file is closed or was not parsed
     * @throws Interrupted if the budget is interrupted
     * @throws LimitExceeded if the time limit is reached, or the sink cannot keep the diagnostic
     */
    public static OptionalInt check(CertificateFile certificate, List<String> modelPaths, List<String> modelDigests,
            PropertyFile property, Budget budget, DiagnosticSink sink) {
        if (certificate == null) {
            throw new NullPointerException("certificate");
        }
        requireElements(modelPaths, "modelPaths");
        requireElements(modelDigests, "modelDigests");
        if (property == null) {
            throw new NullPointerException("property");
        }
        if (budget == null) {
            throw new NullPointerException("budget");
        }
        if (sink == null) {
            throw new NullPointerException("sink");
        }
        if (modelPaths.size() != modelDigests.size()) {
            throw new IllegalArgumentException(modelPaths.size() + " paths of model files, but "
                    + modelDigests.size() + " digests");
        }
        if (certificate.isClosed()) {
            throw new IllegalStateException("the certificate is closed");
        }
        if (property.isClosed()) {
            throw new IllegalStateException("the property file is closed");
        }
        List<String> expected = certificate.modelDigests();
        if (!property.parsed()) {
            throw new IllegalStateException("the property file was not parsed");
        }
        Budget.Meter meter = budget.meter();
        int count = expected.size();
        if (count != modelDigests.size()) {
            return refuse(certificate, FIRST_MODEL_LINE, 1, "E-CTC-INPUTS", "the certificate is for " + count
                    + " model files, but " + modelDigests.size() + " are given", sink);
        }
        for (int i = 0; i < count; i++) {
            meter.tick();
            if (!expected.get(i).equals(modelDigests.get(i))) {
                return refuse(certificate, (long) FIRST_MODEL_LINE + i, 7, "E-CTC-INPUTS",
                        "the certificate was made for another content of this model file: "
                                + Texts.quotePath(modelPaths.get(i)), sink);
            }
        }
        long propertyLine = (long) FIRST_MODEL_LINE + count;
        if (!certificate.propertyDigest().equals(property.sha256())) {
            return refuse(certificate, propertyLine, 10, "E-CTC-INPUTS",
                    "the certificate was made for another content of the property file", sink);
        }
        List<CheckDeclaration> checks = property.checks();
        for (int i = 0; i < checks.size(); i++) {
            meter.tick();
            if (checks.get(i).check().id().text().equals(certificate.check())) {
                return OptionalInt.of(i);
            }
        }
        return refuse(certificate, propertyLine + 1, 7, "E-CTC-CHECK",
                "no check named '" + Texts.cut(certificate.check()) + "' in the property file", sink);
    }

    private static OptionalInt refuse(CertificateFile certificate, long line, long column, String code,
            String message, DiagnosticSink sink) {
        sink.report(new Position(line, column).error(code, certificate.file(), message));
        return OptionalInt.empty();
    }

    private static void requireElements(List<String> list, String name) {
        if (list == null) {
            throw new NullPointerException(name);
        }
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == null) {
                throw new NullPointerException(name + "[" + i + "]");
            }
        }
    }
}
