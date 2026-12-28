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

package io.github.joulook.ctphi.architecture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Checks that the main sources of the modules do not use reflection, method handles, class loaders or
 * services. Together with {@link ModuleDependencyRulesTest} this keeps the independent checker from
 * using a checking back end, which a name in a string could otherwise reach at run time.
 *
 * <p>The test reads the source text, not the class files: the compiler itself makes references to
 * {@code java.lang.invoke} for lambdas, string concatenation and records. Unicode escapes are decoded,
 * and comments and the contents of literals are left out, before the words are looked for.
 *
 * <p>It stops accidents, not intent. A class of the Java library that uses reflection by itself is not
 * seen.
 */
class ReflectionBanTest {

    private static final List<String> WORDS = List.of("ServiceLoader", "ModuleLayer", "MethodHandles", "MethodHandle",
            "VarHandle", "ClassLoader", "URLClassLoader", "Lookup", "forName", "loadClass", "defineClass",
            "getClassLoader", "getContextClassLoader", "addReads", "newInstance", "getMethod", "getMethods",
            "getDeclaredMethod", "getDeclaredMethods", "getConstructor", "getConstructors", "getDeclaredConstructor",
            "getDeclaredConstructors", "getField", "getFields", "getDeclaredField", "getDeclaredFields",
            "setAccessible");

    private static final Pattern BANNED = Pattern.compile("(?<![\\p{javaJavaIdentifierPart}])(?:"
            + String.join("|", WORDS) + "|java\\s*\\.\\s*lang\\s*\\.\\s*(?:reflect|invoke))"
            + "(?![\\p{javaJavaIdentifierPart}])");

    /** Comments, and literals from quote to quote; whichever begins first counts. */
    private static final Pattern NOT_CODE = Pattern.compile("//[^\\n\\r]*|/\\*.*?(?:\\*/|\\z)"
            + "|\"\"\"(?:[^\"\\\\]++|\\\\.|\"(?!\"\"))*+(?:\"\"\"|\\z)|\"(?:[^\"\\\\\\n\\r]++|\\\\.)*+\"?"
            + "|'(?:[^'\\\\\\n\\r]++|\\\\.)*+'?",
            Pattern.DOTALL);

    /** A backslash that no other precedes in an odd number, some u, and four hexadecimal digits. */
    private static final Pattern ESCAPE = Pattern.compile("\\\\(\\\\|u+([0-9a-fA-F]{4}))");

    /** Returns one line per banned word: the file, the line and the word. */
    private static List<String> violations(String file, String source) {
        String decoded = ESCAPE.matcher(source).replaceAll(escape -> Matcher.quoteReplacement(
                escape.group(2) == null ? escape.group() : decoded(escape.group(2))));
        // What is left out keeps its line ends, so that the lines stay as they are.
        String code = NOT_CODE.matcher(decoded).replaceAll(match -> " " + match.group().replaceAll("[^\\n\\r]", "")
                + " ");
        List<String> found = new ArrayList<>();
        Matcher matcher = BANNED.matcher(code);
        while (matcher.find()) {
            long line = 1 + code.substring(0, matcher.start()).chars().filter(c -> c == '\n').count();
            found.add(file + ":" + line + " " + matcher.group().replaceAll("\\s", ""));
        }
        return found;
    }

    private static String decoded(String digits) {
        return String.valueOf((char) Integer.parseInt(digits, 16));
    }

    @Test
    void noMainSourceUsesReflection() throws IOException {
        String projects = System.getProperty("ctphi.projects");
        assertNotNull(projects, "the build passes its projects to the tests");
        List<String> found = new ArrayList<>();
        int modules = 0;
        for (String line : projects.split("\n")) {
            Path directory = Path.of(line.split("\t", 2)[1]);
            Path sources = directory.resolve("src").resolve("main").resolve("java");
            List<Path> files;
            try (Stream<Path> walk = Files.walk(sources)) {
                files = walk.filter(file -> file.toString().endsWith(".java")).sorted().toList();
            }
            assertTrue(!files.isEmpty(), "no source found below " + sources);
            modules++;
            for (Path file : files) {
                found.addAll(violations(directory.getParent().relativize(file).toString(),
                        Files.readString(file, StandardCharsets.UTF_8)));
            }
        }
        assertEquals(13, modules, "the sources of every module are read");
        assertEquals(List.of(), found, "main sources must not use reflection");
    }

    @Test
    void refusesACallOfAMethodByItsName() {
        String source = "package p;\nclass C {\n  Object call() throws Exception {\n"
                + "    return Class.forName(\"io.github.joulook.ctphi.obs.api.Search\")\n"
                + "        .getMethod(\"search\").invoke(null);\n  }\n}\n";
        assertEquals(List.of("C.java:4 forName", "C.java:5 getMethod"), violations("C.java", source));
    }

    @Test
    void refusesServicesHandlesAndLayers() {
        assertEquals(List.of("C.java:1 ServiceLoader"), violations("C.java", "import java.util.ServiceLoader;"));
        assertEquals(List.of("C.java:1 java.lang.invoke", "C.java:1 MethodHandles", "C.java:2 MethodHandles",
                "C.java:2 Lookup"),
                violations("C.java", "import java.lang.invoke.MethodHandles;\nMethodHandles.Lookup l;"));
        assertEquals(List.of("C.java:1 ModuleLayer"), violations("C.java", "ModuleLayer.boot()"));
        assertEquals(List.of("C.java:1 java.lang.reflect"),
                violations("C.java", "java . lang\n\t.reflect.Method m;"));
    }

    /** The words are written out again, so that one that is lost from the list of the ban is missed here. */
    @Test
    void refusesAUseOfEachWord() {
        String uses = """
                ServiceLoader.load(Search.class);
                ModuleLayer.boot();
                MethodHandles.publicLookup();
                MethodHandle handle;
                VarHandle handle;
                ClassLoader loader;
                new URLClassLoader(urls);
                Lookup lookup;
                Class.forName(name);
                loader.loadClass(name);
                lookup.defineClass(bytes);
                type.getClassLoader();
                thread.getContextClassLoader();
                module.addReads(other);
                constructor.newInstance();
                type.getMethod(name);
                type.getMethods();
                type.getDeclaredMethod(name);
                type.getDeclaredMethods();
                type.getConstructor();
                type.getConstructors();
                type.getDeclaredConstructor();
                type.getDeclaredConstructors();
                type.getField(name);
                type.getFields();
                type.getDeclaredField(name);
                type.getDeclaredFields();
                field.setAccessible(true);
                java.lang.reflect.Method method;
                java.lang.invoke.CallSite site;
                """;
        List<String> expected = new ArrayList<>();
        for (String word : List.of("ServiceLoader", "ModuleLayer", "MethodHandles", "MethodHandle", "VarHandle",
                "ClassLoader", "URLClassLoader", "Lookup", "forName", "loadClass", "defineClass", "getClassLoader",
                "getContextClassLoader", "addReads", "newInstance", "getMethod", "getMethods", "getDeclaredMethod",
                "getDeclaredMethods", "getConstructor", "getConstructors", "getDeclaredConstructor",
                "getDeclaredConstructors", "getField", "getFields", "getDeclaredField", "getDeclaredFields",
                "setAccessible", "java.lang.reflect", "java.lang.invoke")) {
            expected.add("C.java:" + (expected.size() + 1) + " " + word);
        }
        assertEquals(expected, violations("C.java", uses));
        // Without the two packages; a new word of the ban needs a line above.
        assertEquals(expected.size() - 2, WORDS.size());
    }

    @Test
    void refusesAWordWrittenWithAnEscape() {
        assertEquals(List.of("C.java:1 forName"), violations("C.java", "Class.f\\u006frName(x)"));
        assertEquals(List.of("C.java:1 forName"), violations("C.java", "Class.\\uuu0066orName(x)"));
        // An escaped line end ends a comment, and an escaped quote a string.
        assertEquals(List.of("C.java:2 forName"), violations("C.java", "// \\u000a Class.forName(x)"));
        assertEquals(List.of("C.java:1 forName"), violations("C.java", "\"a\\u0022 + Class.forName(x) + \"\""));
    }

    @Test
    void acceptsTheWordsInCommentsAndLiterals() {
        for (String text : List.of("// forName", "/* a\n * ServiceLoader\n */", "/** {@link ModuleLayer} */",
                "\"forName\"", "\"\\\"forName\\\\\"", "\"\"\"\n  a \"forName\" \\\"\"\" forName\n  \"\"\"",
                "'\"' + \"forName\" + '\\''", "\"// \" + \"forName\"", "\"/*\" + \"forName\" + \"*/\"",
                "\"\\\\u0022 forName\"")) {
            assertEquals(List.of(), violations("C.java", text), text);
        }
        // What follows a comment or a literal is code again.
        for (String text : List.of("/* a */ forName", "\"a\" + forName", "'\"' + forName", "\"\\\\\" + forName",
                "\"\"\"\n a\"\"\" + forName", "\"\" + forName", "\"/*\" + forName + \"*/\"")) {
            assertEquals(1, violations("C.java", text).size(), text);
        }
    }

    @Test
    void acceptsWordsThatOnlyContainABannedOne() {
        assertEquals(List.of(), violations("C.java",
                "performName(); getFieldsOf(); my_forName(); forName2(); lookup(); X.class; getClass().getName();"));
    }
}
