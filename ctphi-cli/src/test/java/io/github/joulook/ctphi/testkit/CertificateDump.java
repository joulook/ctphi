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

package io.github.joulook.ctphi.testkit;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Check;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.DtgDeclaration;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.replay.api.CertificateFile;
import io.github.joulook.ctphi.replay.api.CertificateReader;
import io.github.joulook.ctphi.replay.api.CertificateStep;
import io.github.joulook.ctphi.replay.api.Replay;
import io.github.joulook.ctphi.syntax.api.ModelFile;
import io.github.joulook.ctphi.syntax.api.ModelReader;
import io.github.joulook.ctphi.syntax.api.PropertyFile;
import io.github.joulook.ctphi.syntax.api.PropertyReader;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

/**
 * The outcome of replaying a certificate, compared with that of the independent checker in
 * {@code oracles/}. Test-only; not part of the tool.
 */
final class CertificateDump {

    private static final DiagnosticSink NO_ERROR = diagnostic -> {
        if (diagnostic.severity() == Diagnostic.Severity.ERROR) {
            throw new IllegalArgumentException(diagnostic.toString());
        }
    };

    private CertificateDump() {
    }

    /**
     * Replays one certificate: reads it, compares it with the other files and replays it against the
     * check that it names. One line results: {@code diag LINE:COLUMN CODE MESSAGE} for each diagnostic
     * of the certificate, or else {@code CONFIRMED} or the reason to reject it. A message names a model
     * file by its number among the files, from 0.
     *
     * @param paths the model files, the property file and the certificate; only the certificate may have
     *     errors
     * @param out where the lines go
     * @throws IOException if a file cannot be read
     */
    static void dump(List<Path> paths, List<String> out) throws IOException {
        Budget budget = Budget.unlimited();
        int models = paths.size() - 2;
        List<ModelDeclaration> declarations = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<String> digests = new ArrayList<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        for (int i = 0; i < models; i++) {
            ModelFile model = ModelReader.readCtm(paths.get(i), budget, NO_ERROR);
            declarations.addAll(model.declarations());
            labels.add(String.valueOf(i));
            digests.add(model.sha256());
        }
        PropertyFile property = PropertyReader.readCtp(paths.get(models), budget, NO_ERROR);
        long before = budget.accountedMemory();
        try (CertificateFile certificate = CertificateReader.readCtc(paths.get(models + 1), "certificate", budget,
                diagnostics::add)) {
            OptionalInt number = certificate.parsed()
                    ? CertificateStep.check(certificate, labels, digests, property, budget, diagnostics::add)
                    : OptionalInt.empty();
            if (number.isPresent()) {
                Check check = property.checks().get(number.getAsInt()).check();
                DtgDeclaration graph = (DtgDeclaration) declarations.stream().filter(declaration -> check.model()
                        .map(name -> name.text().equals(declaration.name().text())).orElse(true)).findFirst()
                        .orElseThrow();
                out.add(Replay.replay(graph, check, certificate, budget).orElse("CONFIRMED"));
            }
        }
        if (budget.accountedMemory() != before) {
            throw new IllegalStateException("bytes stay accounted");
        }
        for (Diagnostic d : diagnostics) {
            out.add("diag " + d.line() + ":" + d.column() + " " + d.code() + " " + d.message());
        }
    }
}
