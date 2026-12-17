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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Checks that the tool's own text never uses research notation, reference labels or bibliography
 * keys, which have public names instead: the string literals of every main Java source and every
 * main resource of every module, at any depth, every fixture and golden file, and the schema
 * documents. Build output is skipped: a directory named {@code build} directly in a module, that is
 * next to a {@code build.gradle} or {@code build.gradle.kts}, and the hidden directories at the
 * repository root. A Java literal is matched as the text it denotes: its Unicode escapes and its
 * escape sequences are decoded first, and string and text-block literals separated only by
 * {@code +} and white space are joined into one text.
 *
 * <p>The check is a spelling check and does not catch everything. It misses a spelling that
 * differs in case from a pattern where the pattern is case-sensitive, a look-alike character in
 * place of a letter (for example a Cyrillic or full-width letter), text joined with a character
 * literal, a variable, a constant or a comment between the parts, and text built at run time.
 */
class RepositoryNotationTest {

    private static final Path ROOT = Path.of(System.getProperty("ctphi.repository"));

    /** The forbidden patterns. */
    private static final List<Pattern> PATTERNS = Stream.of(
            "\\((I|R|S)\\)",
            "(?<![A-Za-z_])O\\(",
            "\\bU[0-4]\\b|U3_now|\\bC0\\b",
            "\\bW[elm0]\\b|W_empty|\\bVl\\b",
            "\\bSe\\b",
            "Lambda|OK_K|\\bD_K\\b",
            "\\bM([1-9]|1[01])\\b",
            "\\bDiv\\b",
            "\\b[a-z]+:[a-z]+:[a-z]+\\b",
            "\\bAD-\\d+|\\bP\\d\\.[A-Z]",
            "D\\(N\\)",
            "\\[Y97",
            "q_bot",
            "\\bUnf\\b",
            "theta|pi_M",
            "TCTL",
            "\\bT_1\\b",
            "\\bG_[0-9xV]",
            "\\[[A-Z][A-Za-z+]*\\d\\d[a-z]?\\]").map(Pattern::compile).toList();

    /** Places where a match is intended, as {@code path:line} relative to the repository root. */
    private static final Set<String> ALLOWED = Set.of();

    @Test
    void patternsFindWhatTheyForbid() {
        for (String sample : List.of("clause (R)", "O(n)", "U3", "W0", "Se(e)", "Lambda_p", "D_K", "M11", "Div",
                "aa:bb:cc", "AD-0", "P0.X", "D(N)", "[Y97]", "q_bot", "Unf", "pi_M", "TCTL", "T_1", "G_x",
                "[Ab00]")) {
            assertTrue(PATTERNS.stream().anyMatch(p -> p.matcher(sample).find()), sample);
        }
        for (String sample : List.of("Order(a,b)", "clauseR", "--max-memory 8M", "D_ex", "U+00e9", "Win")) {
            assertTrue(PATTERNS.stream().noneMatch(p -> p.matcher(sample).find()), sample);
        }
    }

    @Test
    void noNotationInTheToolsText() throws IOException {
        List<String> findings = new ArrayList<>();
        List<Path> files = scannedFiles(ROOT);
        assertTrue(files.stream().anyMatch(f -> f.toString().endsWith(".java")), "main sources are scanned");
        assertTrue(files.stream().anyMatch(f -> f.startsWith(ROOT.resolve("fixtures"))), "fixtures are scanned");
        for (Path file : files) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            List<Fragment> fragments = file.toString().endsWith(".java") ? literals(unicodeEscapes(text)) : lines(text);
            for (Fragment fragment : fragments) {
                for (Pattern pattern : PATTERNS) {
                    Matcher matcher = pattern.matcher(fragment.text());
                    String place = ROOT.relativize(file) + ":" + fragment.line();
                    if (matcher.find() && !ALLOWED.contains(place)) {
                        findings.add(place + ": " + matcher.group() + " in " + fragment.text());
                    }
                }
            }
        }
        assertEquals(List.of(), findings);
    }

    /**
     * Returns the scanned files below {@code root}, sorted: the fixtures, the schema documents, and
     * the main sources and resources of every module, skipping build output.
     */
    static List<Path> scannedFiles(Path root) throws IOException {
        List<Path> files = new ArrayList<>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                return isBuildOutput(root, dir) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (attributes.isRegularFile() && scanned(root.relativize(file).toString().replace('\\', '/'))) {
                    files.add(file);
                }
                return FileVisitResult.CONTINUE;
            }
        });
        files.sort(null);
        return files;
    }

    /** Whether {@code dir} is skipped: a hidden directory at the root, or a module's build directory. */
    private static boolean isBuildOutput(Path root, Path dir) {
        Path parent = dir.getParent();
        String name = dir.getFileName() == null ? "" : dir.getFileName().toString();
        if (dir.equals(root) || parent == null) {
            return false;
        }
        if (parent.equals(root) && name.startsWith(".")) {
            return true;
        }
        return name.equals("build") && (Files.isRegularFile(parent.resolve("build.gradle"))
                || Files.isRegularFile(parent.resolve("build.gradle.kts")));
    }

    /** Whether the file at {@code path}, relative to the root with {@code /} separators, is scanned. */
    private static boolean scanned(String path) {
        return path.startsWith("fixtures/") || path.startsWith("docs/schema/")
                || path.matches("(.*/)?src/main/java/.*\\.java") || path.matches("(.*/)?src/main/resources/.*");
    }

    /** A piece of text and the line it starts on. */
    record Fragment(String text, int line) {
    }

    private static List<Fragment> lines(String text) {
        List<Fragment> fragments = new ArrayList<>();
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            fragments.add(new Fragment(lines[i], i + 1));
        }
        return fragments;
    }

    /**
     * Returns the source with its Unicode escapes translated, as the Java compiler does before it
     * reads tokens: a backslash preceded by an even number of backslashes, one or more {@code u}
     * and four hexadecimal digits.
     */
    static String unicodeEscapes(String source) {
        StringBuilder text = new StringBuilder(source.length());
        int backslashes = 0;
        int i = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (c == '\\' && backslashes % 2 == 0 && i + 1 < source.length() && source.charAt(i + 1) == 'u') {
                int at = i + 1;
                while (at < source.length() && source.charAt(at) == 'u') {
                    at++;
                }
                if (at + 4 <= source.length() && source.substring(at, at + 4).matches("[0-9A-Fa-f]{4}")) {
                    text.append((char) Integer.parseInt(source.substring(at, at + 4), 16));
                    i = at + 4;
                    backslashes = 0;
                    continue;
                }
            }
            backslashes = c == '\\' ? backslashes + 1 : 0;
            text.append(c);
            i++;
        }
        return text.toString();
    }

    /**
     * Returns the text that the body of a string or text-block literal denotes: its escape
     * sequences, including octal escapes and a line continuation, decoded.
     */
    static String decode(String body) {
        StringBuilder text = new StringBuilder(body.length());
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c != '\\' || i + 1 == body.length()) {
                text.append(c);
                continue;
            }
            char next = body.charAt(++i);
            switch (next) {
                case 'b' -> text.append('\b');
                case 't' -> text.append('\t');
                case 'n' -> text.append('\n');
                case 'f' -> text.append('\f');
                case 'r' -> text.append('\r');
                case 's' -> text.append(' ');
                case '\n' -> {
                    // A line continuation in a text block denotes nothing.
                }
                default -> {
                    if (next >= '0' && next <= '7') {
                        int end = i + 1;
                        int max = Math.min(next <= '3' ? i + 3 : i + 2, body.length());
                        while (end < max && body.charAt(end) >= '0' && body.charAt(end) <= '7') {
                            end++;
                        }
                        text.append((char) Integer.parseInt(body.substring(i, end), 8));
                        i = end - 1;
                    } else {
                        text.append(next);
                    }
                }
            }
        }
        return text.toString();
    }

    /**
     * Returns the decoded string and text-block literals of a Java source whose Unicode escapes are
     * already translated, skipping comments and character literals. Literals separated only by
     * {@code +} and white space are joined into one fragment, on the line of the first.
     */
    static List<Fragment> literals(String source) {
        List<Fragment> fragments = new ArrayList<>();
        int line = 1;
        int i = 0;
        int lastEnd = -1;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (source.startsWith("//", i)) {
                while (i < source.length() && source.charAt(i) != '\n') {
                    i++;
                }
            } else if (source.startsWith("/*", i)) {
                int end = source.indexOf("*/", i + 2);
                end = end < 0 ? source.length() : end + 2;
                line += count(source, i, end);
                i = end;
            } else if (source.startsWith("\"\"\"", i)) {
                int end = source.indexOf("\"\"\"", i + 3);
                end = end < 0 ? source.length() : end + 3;
                add(fragments, source, lastEnd, i, decode(source.substring(i + 3, Math.max(i + 3, end - 3))), line);
                line += count(source, i, end);
                i = end;
                lastEnd = end;
            } else if (c == '"' || c == '\'') {
                int end = i + 1;
                while (end < source.length() && source.charAt(end) != c && source.charAt(end) != '\n') {
                    end += source.charAt(end) == '\\' ? 2 : 1;
                }
                if (c == '"') {
                    add(fragments, source, lastEnd, i, decode(source.substring(i + 1, Math.min(end, source.length()))),
                            line);
                    lastEnd = end + 1;
                }
                i = end + 1;
            } else {
                if (c == '\n') {
                    line++;
                }
                i++;
            }
        }
        return fragments;
    }

    /**
     * Adds the literal {@code text} that starts at {@code start}: joined to the previous fragment
     * if only {@code +} and white space lie between the previous literal's end and this start.
     */
    private static void add(List<Fragment> fragments, String source, int lastEnd, int start, String text, int line) {
        if (lastEnd >= 0 && !fragments.isEmpty() && source.substring(lastEnd, start).matches("\\s*\\+\\s*")) {
            Fragment previous = fragments.remove(fragments.size() - 1);
            fragments.add(new Fragment(previous.text() + text, previous.line()));
        } else {
            fragments.add(new Fragment(text, line));
        }
    }

    private static int count(String text, int from, int to) {
        int lines = 0;
        for (int i = from; i < to; i++) {
            if (text.charAt(i) == '\n') {
                lines++;
            }
        }
        return lines;
    }

    @Test
    void literalsAreFoundOutsideComments() {
        String source = "// \"comment\"\n/* \"block\" */ String a = \"one\\\"two\"; char q = '\"';\n"
                + "String b = \"\"\"\n    three\n    \"\"\"; String c = \"four\";";
        assertEquals(List.of(new Fragment("one\"two", 2), new Fragment("\n    three\n    ", 3),
                new Fragment("four", 5)), literals(source));
    }

    /** A forbidden spelling hidden behind escapes is found in the text the literal denotes. */
    @Test
    void escapedLiteralsAreDecodedBeforeMatching() {
        String source = "String a = \"\\u004d11\"; String b = \"\\uu0044iv\"; String c = \"\\115\\61\\61\";\n"
                + "String d = \"\\\\u004d11\"; String e = \"a\\tb\\sc\\\\\";";
        List<String> texts = literals(unicodeEscapes(source)).stream().map(Fragment::text).toList();
        assertEquals(List.of("M11", "Div", "M11", "\\u004d11", "a\tb c\\"), texts);
        for (String forbidden : texts.subList(0, 3)) {
            assertTrue(PATTERNS.stream().anyMatch(p -> p.matcher(forbidden).find()), forbidden);
        }
    }

    /** A forbidden spelling split into constant parts is found in the joined text. */
    @Test
    void constantConcatenationsAreJoinedBeforeMatching() {
        String source = "String a = \"Lamb\" + \"da\";\nString b = \"M\"\n        +   \"11\" + x + \"Div\";\n"
                + "String c = \"D\" /* no */ + \"iv\";";
        assertEquals(List.of(new Fragment("Lambda", 1), new Fragment("M11", 2), new Fragment("Div", 3),
                new Fragment("D", 4), new Fragment("iv", 4)), literals(source));
    }

    /**
     * Main sources of a nested module are scanned, and fixtures named {@code build}; only a build
     * directory next to a module's build script, hidden directories at the root and test sources are
     * skipped.
     */
    @Test
    void scannedFilesAreFoundAtAnyDepth(@TempDir Path root) throws IOException {
        List<String> scanned = List.of("a/b/src/main/java/B.java", "a/b/src/main/resources/r.txt",
                "src/main/java/R.java", "fixtures/build/x.txt", "docs/schema/d.md", "a/build/src/main/java/N.java");
        List<String> skipped = List.of("build/gen/src/main/java/A.java", "a/b/build/src/main/java/C.java",
                ".gradle/src/main/java/G.java", "a/b/src/test/java/T.java", "README.md");
        Files.writeString(root.resolve("build.gradle"), "");
        Files.createDirectories(root.resolve("a/b"));
        Files.writeString(root.resolve("a/b/build.gradle.kts"), "");
        for (String file : Stream.concat(scanned.stream(), skipped.stream()).toList()) {
            Files.createDirectories(root.resolve(file).getParent());
            Files.writeString(root.resolve(file), "");
        }
        assertEquals(scanned.stream().map(root::resolve).sorted().toList(), scannedFiles(root));
    }
}
