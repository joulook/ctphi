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
import io.github.joulook.ctphi.core.api.Check;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.syntax.api.ModelFile;
import io.github.joulook.ctphi.syntax.api.ModelReader;
import io.github.joulook.ctphi.syntax.api.PropertyFile;
import io.github.joulook.ctphi.syntax.api.PropertyReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** One model and one property file, read, for the replay of certificates. */
final class Inputs {

    private static final DiagnosticSink NO_ERROR = diagnostic -> {
        if (diagnostic.severity() == Diagnostic.Severity.ERROR) {
            throw new AssertionError(diagnostic);
        }
    };

    private final ModelFile model;
    private final PropertyFile property;

    private Inputs(ModelFile model, PropertyFile property) {
        this.model = model;
        this.property = property;
    }

    static Inputs of(Path directory) throws IOException {
        return new Inputs(ModelReader.readCtm(directory.resolve("model.ctm"), Budget.unlimited(), NO_ERROR),
                PropertyReader.readCtp(directory.resolve("property.ctp"), Budget.unlimited(), NO_ERROR));
    }

    /** The body of the one graph, and the formula of the one check, {@code c1}. */
    static Inputs of(Path directory, String graph, String formula) throws IOException {
        Files.writeString(directory.resolve("model.ctm"), "dtg model { " + graph + " }");
        Files.writeString(directory.resolve("property.ctp"), "check c1 { " + formula + "; }");
        return of(directory);
    }

    DtgDeclaration graph() {
        return (DtgDeclaration) model.declarations().get(0);
    }

    Check check(String id) {
        return property.checks().stream().map(declaration -> declaration.check())
                .filter(check -> check.id().text().equals(id)).findFirst().orElseThrow();
    }

    ModelFile model() {
        return model;
    }

    PropertyFile property() {
        return property;
    }

    /** Replays a certificate against the check that it names; the reason, or {@code CONFIRMED}. */
    String replay(CertificateFile certificate) {
        Budget budget = Budget.unlimited();
        Optional<String> reason = Replay.replay(graph(), check(certificate.check()), certificate, budget);
        if (budget.accountedMemory() != 0) {
            throw new AssertionError("bytes stay accounted: " + budget.accountedMemory());
        }
        return reason.orElse("CONFIRMED");
    }
}
