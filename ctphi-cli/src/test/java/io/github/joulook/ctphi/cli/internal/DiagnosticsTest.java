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

package io.github.joulook.ctphi.cli.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.FileSystemLoopException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** Tests how untrusted text is quoted for one-line diagnostics. */
class DiagnosticsTest {

    @Test
    void printableTextIsQuotedUnchanged() {
        assertEquals("'model.ctm'", Diagnostics.quote("model.ctm"));
        assertEquals("''", Diagnostics.quote(""));
        assertEquals("'caf\u00e9 \u00fcber \uD83D\uDE00'", Diagnostics.quote("caf\u00e9 \u00fcber \uD83D\uDE00"));
    }

    @Test
    void controlAndFormatCharactersAreEscaped() {
        assertEquals("'a\\u0001\\u0002b'", Diagnostics.quote("a\u0001\u0002b"));
        assertEquals("'\\u001b[0m'", Diagnostics.quote("\u001b[0m"));
        assertEquals("'tab\\u0009end'", Diagnostics.quote("tab\tend"));
        assertEquals("'\\u007f\\u0085'", Diagnostics.quote("\u007f\u0085"));
        assertEquals("'x\\u202ey'", Diagnostics.quote("x\u202Ey"));
        assertEquals("'\\u2028\\u2029'", Diagnostics.quote("\u2028\u2029"));
        assertEquals("'\\ud800'", Diagnostics.quote("\uD800"));
        assertEquals("'\\ue000'", Diagnostics.quote("\uE000"));
    }

    @Test
    void quoteCharacterIsEscapedSoTheQuotedTextCannotEndEarly() {
        assertEquals("'ab\\u0027 and \\u0027x'", Diagnostics.quote("ab' and 'x"));
        assertEquals("'x\\u0027... (3 characters)'", Diagnostics.quote("x'... (3 characters)"));
    }

    @Test
    void backslashIsDoubledSoEscapesAreUnambiguous() {
        assertEquals("'C:\\\\dir'", Diagnostics.quote("C:\\dir"));
    }

    @Test
    void aMessageStaysWholeOnItsLine() {
        assertEquals("the file 'a' and \"b\"", Diagnostics.oneLine("the file 'a' and \"b\""));
        assertEquals("x\\u000actphi: forged \\\\u000a \\u202e", Diagnostics.oneLine("x\nctphi: forged \\u000a \u202E"));
        assertEquals("\\ud800caf\u00e9 \uD83D\uDE00", Diagnostics.oneLine("\uD800caf\u00e9 \uD83D\uDE00"));
        assertEquals("y".repeat(1000), Diagnostics.oneLine("y".repeat(1000)));
        assertEquals("", Diagnostics.oneLine(""));
    }

    @Test
    void longTextIsShortenedWithItsLength() {
        String limit = "y".repeat(Diagnostics.MAX_CODE_POINTS);
        assertEquals("'" + limit + "'", Diagnostics.quote(limit));
        assertEquals("'" + limit + "'... (121 characters)", Diagnostics.quote(limit + "z"));
        String emoji = "\uD83D\uDE00".repeat(Diagnostics.MAX_CODE_POINTS + 1);
        assertEquals("'" + "\uD83D\uDE00".repeat(Diagnostics.MAX_CODE_POINTS) + "'... (121 characters)",
                Diagnostics.quote(emoji));
    }

    /** A path is escaped like any text but never shortened, so that the file can be found. */
    @Test
    void pathIsEscapedButNeverShortened() {
        String path = "/" + "d".repeat(4 * Diagnostics.MAX_CODE_POINTS) + "/caf\u00e9'\u0001.json";
        assertEquals("'/" + "d".repeat(4 * Diagnostics.MAX_CODE_POINTS) + "/caf\u00e9\\u0027\\u0001.json'",
                Diagnostics.quotePath(path));
    }

    /**
     * A file-system failure is told by its reason, or by a phrase for its kind when it has none,
     * never by its path alone; the files it names are quoted once.
     */
    @Test
    void fileSystemFailuresAreToldByTheirReason() {
        assertEquals("permission denied", Diagnostics.reasonOf(new AccessDeniedException("/d/r.txt")));
        assertEquals("no such file or directory", Diagnostics.reasonOf(new NoSuchFileException("/d/r.txt")));
        assertEquals("the file exists", Diagnostics.reasonOf(new FileAlreadyExistsException("/d/r.txt")));
        assertEquals("the directory is not empty", Diagnostics.reasonOf(new DirectoryNotEmptyException("/d")));
        assertEquals("not a directory", Diagnostics.reasonOf(new NotDirectoryException("/d")));
        assertEquals("an atomic move is not supported",
                Diagnostics.reasonOf(new AtomicMoveNotSupportedException("/a", "/b", null)));
        assertEquals("a loop of symbolic links", Diagnostics.reasonOf(new FileSystemLoopException("/d")));
        assertEquals(FileSystemException.class.getName(), Diagnostics.reasonOf(new FileSystemException("/d")));
        assertEquals("Read-only file system",
                Diagnostics.reasonOf(new AccessDeniedException("/d/r.txt", null, "Read-only file system")));
        assertEquals("disk full", Diagnostics.reasonOf(new IOException("disk full")));
        assertEquals("'/d/r.txt': 'permission denied'", Diagnostics.describe(new AccessDeniedException("/d/r.txt")));
        assertEquals("'/a' and '/b': 'an atomic move is not supported'",
                Diagnostics.describe(new AtomicMoveNotSupportedException("/a", "/b", null)));
        assertEquals("'permission denied'", Diagnostics.describe(new AccessDeniedException(null)));
        assertEquals("'disk full'", Diagnostics.describe(new IOException("disk full")));
    }

    /** Each reader of a failure names its parameter when it is null. */
    @Test
    void failureReadersRefuseNull() {
        List<Function<Throwable, String>> readers = List.of(Diagnostics::messageOf, Diagnostics::reasonOf,
                Diagnostics::describe);
        for (Function<Throwable, String> reader : readers) {
            assertEquals("failure", assertThrows(NullPointerException.class, () -> reader.apply(null)).getMessage());
        }
    }

    /** A reason or file name that cannot be read leaves a fixed text, and no exception. */
    @Test
    void unreadableReasonsAndFilesAreReplaced() {
        FileSystemException unreadable = new FileSystemException("/d") {
            private static final long serialVersionUID = 1L;

            @Override
            public String getReason() {
                throw new IllegalStateException("unreadable");
            }

            @Override
            public String getFile() {
                throw new IllegalStateException("unreadable");
            }
        };
        assertEquals("(the message could not be read)", Diagnostics.reasonOf(unreadable));
        assertEquals("'(the message could not be read)'", Diagnostics.describe(unreadable));
    }
}
