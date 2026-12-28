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
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.io.InputStream;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Checks the compiled module descriptors of ctphi against the rules of its module structure.
 *
 * <ul>
 *   <li>The build consists of exactly the projects of the table below, each holding the module of
 *       the same name, and every package of a module lies under the module's own name.
 *   <li>Every module may require {@code java.base} and the ctphi modules listed for it below, and
 *       nothing else.
 *   <li>No module uses or provides services, is open, or opens a package.
 *   <li>A module exports nothing or exactly its {@code api} package, to everyone; the one exception
 *       is the internal package of {@code syntax}, exported to {@code cli} alone for the readers'
 *       accounted estimates.
 * </ul>
 *
 * <p>So the independent checker ({@code replay}) declares no dependency on any checking back end
 * and cannot obtain one through services. These rules concern module declarations only; that the main
 * sources do not use reflection is checked by {@link ReflectionBanTest}.
 *
 * <p>The modules are found through the {@code module-info.class} files on the test class path. The
 * build passes the path and directory of every project in the system property
 * {@code ctphi.projects}, one project per line, path and directory separated by a tab.
 */
class ModuleDependencyRulesTest {

    private static final String PREFIX = "io.github.joulook.ctphi.";

    /** For each ctphi module (without the common prefix), the ctphi modules it may require. */
    private static final Map<String, Set<String>> ALLOWED = Map.ofEntries(
            Map.entry("core", Set.of()),
            Map.entry("syntax", Set.of("core")),
            Map.entry("frontend", Set.of("core")),
            Map.entry("compile", Set.of("core")),
            Map.entry("graph", Set.of("core")),
            Map.entry("obs", Set.of("core", "graph")),
            Map.entry("lbl", Set.of("core", "graph", "obs")),
            Map.entry("span", Set.of("core", "graph")),
            Map.entry("causal", Set.of("core", "graph")),
            Map.entry("combine", Set.of("core")),
            Map.entry("evidence", Set.of("core", "graph")),
            Map.entry("replay", Set.of("core", "syntax", "frontend")),
            Map.entry("cli", Set.of("core", "syntax", "frontend", "compile", "graph", "obs", "lbl", "span",
                    "causal", "combine", "evidence", "replay")));

    private static Map<String, ModuleDescriptor> modules;

    /** For each module name, the class-path entry (directory or jar) holding its descriptor. */
    private static Map<String, Path> locations;

    @BeforeAll
    static void readDescriptors() throws IOException, URISyntaxException {
        modules = new TreeMap<>();
        locations = new TreeMap<>();
        Enumeration<URL> resources = ModuleDependencyRulesTest.class.getClassLoader()
                .getResources("module-info.class");
        while (resources.hasMoreElements()) {
            URL resource = resources.nextElement();
            try (InputStream in = resource.openStream()) {
                ModuleDescriptor descriptor = ModuleDescriptor.read(in);
                if (descriptor.name().startsWith(PREFIX)) {
                    // The descriptor in module-info.class lists only some packages; the module
                    // finder adds the packages actually present in the jar or directory.
                    Path location = location(resource);
                    ModuleDescriptor complete = ModuleFinder.of(location).find(descriptor.name())
                            .orElseThrow().descriptor();
                    assertNull(modules.put(descriptor.name(), complete),
                            "module " + descriptor.name() + " found twice, again at " + resource);
                    locations.put(descriptor.name(), location);
                }
            }
        }
    }

    @Test
    void theProjectsOfTheBuildAreExactlyTheTableModules() throws IOException {
        List<String> paths = new ArrayList<>(projects().keySet());
        Set<String> expected = new TreeSet<>();
        ALLOWED.keySet().forEach(name -> expected.add(":ctphi-" + name));
        assertEquals(expected, new TreeSet<>(paths));
    }

    @Test
    void everyModuleComesFromTheProjectOfTheSameName() throws IOException {
        Map<String, Path> projects = projects();
        List<String> violations = new ArrayList<>();
        for (Map.Entry<String, Path> entry : locations.entrySet()) {
            Path directory = projects.get(":ctphi-" + entry.getKey().substring(PREFIX.length()));
            if (directory == null || !entry.getValue().startsWith(directory)) {
                violations.add(entry.getKey() + " comes from " + entry.getValue());
            }
        }
        assertEquals(List.of(), violations, "modules must come from the project of the same name");
    }

    @Test
    void everyPackageLiesUnderItsModuleName() {
        List<String> violations = new ArrayList<>();
        for (ModuleDescriptor descriptor : modules.values()) {
            for (String pkg : descriptor.packages()) {
                if (!pkg.startsWith(descriptor.name() + ".")) {
                    violations.add(descriptor.name() + " contains package " + pkg);
                }
            }
        }
        assertEquals(List.of(), violations, "packages must lie under the name of their module");
    }

    @Test
    void everyModuleOfTheTableIsOnTheClassPathAndNoOther() {
        Set<String> expected = new TreeSet<>();
        ALLOWED.keySet().forEach(name -> expected.add(PREFIX + name));
        assertEquals(expected, modules.keySet());
    }

    @Test
    void noModuleRequiresAModuleOutsideItsAllowedSet() {
        List<String> violations = new ArrayList<>();
        for (ModuleDescriptor descriptor : modules.values()) {
            Set<String> allowed = new TreeSet<>();
            allowed.add("java.base");
            ALLOWED.getOrDefault(shortName(descriptor), Set.of()).forEach(name -> allowed.add(PREFIX + name));
            for (ModuleDescriptor.Requires requires : descriptor.requires()) {
                if (!allowed.contains(requires.name())) {
                    violations.add(descriptor.name() + " requires " + requires.name());
                }
            }
        }
        assertEquals(List.of(), violations, "requires outside the allowed module dependencies");
    }

    @Test
    void noModuleUsesOrProvidesServicesOrOpensPackages() {
        List<String> violations = new ArrayList<>();
        for (ModuleDescriptor descriptor : modules.values()) {
            String name = descriptor.name();
            if (descriptor.isAutomatic()) {
                violations.add(name + " is an automatic module");
            }
            if (descriptor.isOpen()) {
                violations.add(name + " is an open module");
            }
            descriptor.opens().forEach(opens -> violations.add(name + " opens " + opens.source()));
            descriptor.uses().forEach(service -> violations.add(name + " uses " + service));
            descriptor.provides().forEach(provides -> violations.add(name + " provides " + provides.service()));
        }
        assertEquals(List.of(), violations, "services and reflective access are not allowed");
    }

    @Test
    void everyModuleExportsNothingOrExactlyItsApiPackage() {
        List<String> violations = new ArrayList<>();
        for (ModuleDescriptor descriptor : modules.values()) {
            String api = descriptor.name() + ".api";
            for (ModuleDescriptor.Exports exports : descriptor.exports()) {
                if (isReaderEstimatesExport(descriptor.name(), exports)) {
                    continue;
                }
                if (!exports.source().equals(api)) {
                    violations.add(descriptor.name() + " exports " + exports.source());
                } else if (exports.isQualified()) {
                    violations.add(descriptor.name() + " exports " + api + " only to " + exports.targets());
                }
            }
        }
        assertEquals(List.of(), violations, "only the api package of a module may be exported");
    }

    /**
     * Returns whether an export is the one exception: the accounting package of {@code syntax},
     * which holds only the readers' estimates, their growing list and the cut of names in messages,
     * exported to {@code cli} alone.
     */
    private static boolean isReaderEstimatesExport(String module, ModuleDescriptor.Exports exports) {
        return module.equals(PREFIX + "syntax")
                && exports.source().equals(PREFIX + "syntax.internal.accounting")
                && exports.isQualified() && exports.targets().equals(Set.of(PREFIX + "cli"));
    }

    private static String shortName(ModuleDescriptor descriptor) {
        return descriptor.name().substring(PREFIX.length());
    }

    /**
     * Returns the projects of the build, from project path to the real path of the project
     * directory. A project path given twice fails the test.
     */
    private static Map<String, Path> projects() throws IOException {
        String property = System.getProperty("ctphi.projects");
        assertNotNull(property, "the build passes its projects to the tests");
        Map<String, Path> projects = new TreeMap<>();
        for (String line : property.split("\n")) {
            String[] fields = line.split("\t", 2);
            assertEquals(2, fields.length, "malformed project entry: " + line);
            assertNull(projects.put(fields[0], Path.of(fields[1]).toRealPath()),
                    "project " + fields[0] + " given twice");
        }
        return projects;
    }

    /**
     * Returns the real path of the class-path entry, a directory or a jar file, that holds
     * {@code resource}.
     */
    private static Path location(URL resource) throws IOException, URISyntaxException {
        String url = resource.toString();
        if (url.startsWith("jar:")) {
            return Path.of(new URI(url.substring("jar:".length(), url.indexOf("!/")))).toRealPath();
        }
        // A directory on the class path: module-info.class lies at its top.
        return Path.of(new URI(url)).toRealPath().getParent();
    }
}
