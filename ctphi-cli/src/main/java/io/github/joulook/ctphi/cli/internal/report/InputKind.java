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

import java.util.Optional;

/** The kinds of input file, each recognised by its file name extension. */
public enum InputKind {
    /** A timed automaton in the {@code .tg} format; several of them form one network. */
    TG("tg"),
    /** A model file holding discrete timed graphs and networks. */
    CTM("ctm"),
    /** A property file. */
    CTP("ctp"),
    /** A certificate, which shows a violation of a check. */
    CTC("ctc");

    private final String id;

    InputKind(String id) {
        this.id = id;
    }

    /**
     * Returns the name of the kind as reports print it, which is also its file name extension
     * without the dot.
     *
     * @return {@code tg}, {@code ctm}, {@code ctp} or {@code ctc}
     */
    public String id() {
        return id;
    }

    /**
     * Returns the kind of a file by the extension of its name: the text after its last dot, which
     * must be one of the four extensions exactly, in lower case.
     *
     * @param fileName the name of the file, or a path ending in it
     * @return the kind, or empty if the extension is not one of the four
     * @throws NullPointerException if {@code fileName} is null
     */
    public static Optional<InputKind> ofFileName(String fileName) {
        if (fileName == null) {
            throw new NullPointerException("fileName");
        }
        int dot = fileName.lastIndexOf('.');
        int separator = fileName.lastIndexOf('/');
        if (dot < 0 || dot < separator || dot == separator + 1) {
            return Optional.empty();
        }
        String extension = fileName.substring(dot + 1);
        for (InputKind kind : values()) {
            if (kind.id.equals(extension)) {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }
}
