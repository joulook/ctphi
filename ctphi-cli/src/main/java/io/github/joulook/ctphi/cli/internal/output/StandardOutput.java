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

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

/**
 * Delivery to standard output: bytes written there cannot be withdrawn. The stream must report
 * errors, as a raw file stream does, rather than swallow them as a {@code PrintStream} does.
 */
final class StandardOutput implements Delivery {

    private final OutputStream stream;

    /**
     * Creates the delivery.
     *
     * @param stream the raw standard output stream
     */
    StandardOutput(OutputStream stream) {
        this.stream = stream;
    }

    @Override
    public OutputStream stream() {
        return stream;
    }

    @Override
    public void complete() throws IOException {
        stream.flush();
    }

    @Override
    public List<String> abort() {
        return List.of();
    }

    @Override
    public boolean isFile() {
        return false;
    }
}
