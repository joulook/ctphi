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

import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.FileSystemLoopException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;

/**
 * Makes untrusted text, such as a command-line argument or an exception message, safe to print in
 * a one-line diagnostic.
 */
public final class Diagnostics {

    /** The number of code points of the original text that a diagnostic shows at most. */
    static final int MAX_CODE_POINTS = 120;

    private Diagnostics() {
    }

    /**
     * Returns {@code text} in single quotes, made safe for a one-line diagnostic.
     *
     * <p>A backslash is doubled, the quote character is written as {@code \}{@code u0027} so that
     * the quoted text cannot end early, and every character that is not printable (control characters,
     * format characters such as bidirectional overrides, line and paragraph separators, unpaired
     * surrogates, private-use and unassigned code points) is written as {@code \}{@code uXXXX}, one
     * escape per UTF-16 unit. Text longer than {@link #MAX_CODE_POINTS} code points is cut there and
     * followed by {@code ...} and its full length in code points. The result is therefore a single
     * line of bounded length. A file path is quoted with {@link #quotePath} instead.
     *
     * @param text the text to quote
     * @return the quoted, escaped and possibly shortened text
     */
    public static String quote(String text) {
        return quote(text, MAX_CODE_POINTS);
    }

    /**
     * Returns the file path {@code path} in single quotes, escaped as {@link #quote} does but never
     * shortened: a diagnostic names a file whole, so that the file can be found.
     *
     * @param path the path to quote
     * @return the quoted and escaped path
     */
    public static String quotePath(String path) {
        return quote(path, Integer.MAX_VALUE);
    }

    /**
     * Returns the detail message of {@code failure} for a diagnostic, or {@code "null"} when it has
     * none. Reading the message runs code of the failure's class, which may itself fail; the
     * result is then a fixed text, so that a report of a failure never fails for its message.
     *
     * @param failure the failure
     * @return its message, {@code "null"}, or {@code "(the message could not be read)"}
     * @throws NullPointerException if {@code failure} is null
     */
    public static String messageOf(Throwable failure) {
        if (failure == null) {
            throw new NullPointerException("failure");
        }
        try {
            return String.valueOf(failure.getMessage());
        } catch (Throwable unreadable) {
            return "(the message could not be read)";
        }
    }

    /**
     * Returns why {@code failure} happened, without the files it names: for a file-system failure,
     * the reason the file system gave, or, when it gave none, a phrase for the kind of failure,
     * such as {@code "permission denied"}; for any other failure, its message as
     * {@link #messageOf} reads it. Reading the reason is guarded as reading a message is.
     *
     * @param failure the failure
     * @return the reason
     * @throws NullPointerException if {@code failure} is null
     */
    public static String reasonOf(Throwable failure) {
        if (failure == null) {
            throw new NullPointerException("failure");
        }
        if (!(failure instanceof FileSystemException fileSystem)) {
            return messageOf(failure);
        }
        try {
            String reason = fileSystem.getReason();
            if (reason != null) {
                return reason;
            }
        } catch (Throwable unreadable) {
            return "(the message could not be read)";
        }
        if (failure instanceof AccessDeniedException) {
            return "permission denied";
        } else if (failure instanceof NoSuchFileException) {
            return "no such file or directory";
        } else if (failure instanceof FileAlreadyExistsException) {
            return "the file exists";
        } else if (failure instanceof DirectoryNotEmptyException) {
            return "the directory is not empty";
        } else if (failure instanceof NotDirectoryException) {
            return "not a directory";
        } else if (failure instanceof AtomicMoveNotSupportedException) {
            return "an atomic move is not supported";
        } else if (failure instanceof FileSystemLoopException) {
            return "a loop of symbolic links";
        }
        return failure.getClass().getName();
    }

    /**
     * Describes {@code failure} for a message that does not name its files otherwise: for a
     * file-system failure, each file it names, quoted, then its reason as {@link #reasonOf} gives
     * it, quoted; for any other failure, its message, quoted. Reading them is guarded as reading a
     * message is.
     *
     * @param failure the failure
     * @return the description
     * @throws NullPointerException if {@code failure} is null
     */
    public static String describe(Throwable failure) {
        if (failure == null) {
            throw new NullPointerException("failure");
        }
        String reason = quotePath(reasonOf(failure));
        if (!(failure instanceof FileSystemException fileSystem)) {
            return reason;
        }
        String files;
        try {
            String file = fileSystem.getFile();
            String other = fileSystem.getOtherFile();
            files = (file == null ? "" : quotePath(file) + (other == null ? "" : " and "))
                    + (other == null ? "" : quotePath(other));
        } catch (Throwable unreadable) {
            files = "";
        }
        return files.isEmpty() ? reason : files + ": " + reason;
    }

    /**
     * Returns the message {@code text} for a line of its own: escaped as {@link #quote} does, but whole,
     * without quotation marks around it and with every apostrophe as itself. A message may hold text of
     * an input, such as a path; no such text can end the line or change how it is shown.
     *
     * @param text the message
     * @return the message on one line
     */
    public static String oneLine(String text) {
        StringBuilder line = new StringBuilder(text.length() + 16);
        escape(text, text.length(), false, line);
        return line.toString();
    }

    private static String quote(String text, int maxCodePoints) {
        int length = text.codePointCount(0, text.length());
        int end = length > maxCodePoints ? text.offsetByCodePoints(0, maxCodePoints) : text.length();
        StringBuilder quoted = new StringBuilder(end + 16).append('\'');
        escape(text, end, true, quoted);
        quoted.append('\'');
        if (end < text.length()) {
            quoted.append("... (").append(length).append(" characters)");
        }
        return quoted.toString();
    }

    /** Appends the first {@code end} UTF-16 units of {@code text}, escaped, to {@code quoted}. */
    private static void escape(String text, int end, boolean escapeApostrophe, StringBuilder quoted) {
        int i = 0;
        while (i < end) {
            int codePoint = text.codePointAt(i);
            int units = Character.charCount(codePoint);
            if (codePoint == '\\') {
                quoted.append("\\\\");
            } else if (!(escapeApostrophe && codePoint == '\'') && isPrintable(codePoint)) {
                quoted.appendCodePoint(codePoint);
            } else {
                for (int k = i; k < i + units; k++) {
                    quoted.append(String.format("\\u%04x", (int) text.charAt(k)));
                }
            }
            i += units;
        }
    }

    /** Returns whether {@code codePoint} can be printed as itself in a one-line diagnostic. */
    private static boolean isPrintable(int codePoint) {
        if (Character.isISOControl(codePoint)) {
            return false;
        }
        switch (Character.getType(codePoint)) {
            case Character.FORMAT:
            case Character.LINE_SEPARATOR:
            case Character.PARAGRAPH_SEPARATOR:
            case Character.SURROGATE:
            case Character.PRIVATE_USE:
            case Character.UNASSIGNED:
                return false;
            default:
                return true;
        }
    }
}
