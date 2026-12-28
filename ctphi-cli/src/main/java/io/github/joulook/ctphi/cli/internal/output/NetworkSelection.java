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

package io.github.joulook.ctphi.cli.internal.output;

import io.github.joulook.ctphi.core.api.Budget;
import io.github.joulook.ctphi.core.api.Diagnostic;
import io.github.joulook.ctphi.core.api.DiagnosticSink;
import io.github.joulook.ctphi.core.api.ModelDeclaration;
import io.github.joulook.ctphi.core.api.NetworkDeclaration;
import io.github.joulook.ctphi.syntax.api.ModelFile;
import io.github.joulook.ctphi.syntax.internal.accounting.MessageNames;
import java.util.List;

/**
 * The choice of the network to compose among the declarations of the model files: the one with the given
 * name, or without a name the only one. If there is none, the diagnostic {@value #CODE}, which names no
 * file, says why.
 */
final class NetworkSelection {

    /** The code of the diagnostic. */
    static final String CODE = "E-MODEL-SELECT";

    /** The most names of networks that the message lists. */
    private static final int LISTED = 5;

    private NetworkSelection() {
    }

    /**
     * Chooses the network. The files have no error, so no two declarations have one name.
     *
     * @param files the model files, in command-line order
     * @param name the name given, or null
     * @param meter counts the declarations
     * @param sink where the diagnostic goes
     * @return the network, or null if the diagnostic was reported
     */
    static NetworkDeclaration select(List<ModelFile> files, String name, Budget.Meter meter, DiagnosticSink sink) {
        NetworkDeclaration selected = null;
        ModelDeclaration named = null;
        long networks = 0;
        StringBuilder list = new StringBuilder();
        for (ModelFile file : files) {
            for (ModelDeclaration declaration : file.declarations()) {
                meter.tick();
                String own = declaration.name().text();
                if (name != null && !name.equals(own)) {
                    continue;
                }
                named = declaration;
                if (declaration instanceof NetworkDeclaration network) {
                    selected = network;
                    if (++networks <= LISTED) {
                        list.append(networks == 1 ? "'" : ", '").append(MessageNames.cut(own)).append('\'');
                    }
                }
            }
        }
        if (networks == 1) {
            return selected;
        }
        String message;
        if (name != null) {
            message = named == null ? "the model files declare no network named '" + MessageNames.cut(name) + "'"
                    : "the model '" + MessageNames.cut(name) + "' is a " + named.kind().keyword() + ", not a network";
        } else if (networks == 0) {
            message = "the model files declare no network";
        } else {
            message = "the model files declare " + networks + " networks: " + list
                    + (networks > LISTED ? ", and " + (networks - LISTED) + " more" : "") + "; choose one with --model";
        }
        sink.report(new Diagnostic(Diagnostic.Severity.ERROR, CODE, null, 0, 0, message));
        return null;
    }
}
