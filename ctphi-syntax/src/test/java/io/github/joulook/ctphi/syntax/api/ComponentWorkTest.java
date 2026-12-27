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

package io.github.joulook.ctphi.syntax.api;

import static io.github.joulook.ctphi.syntax.api.ComponentTexts.raw;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.joulook.ctphi.core.api.Budget;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;

/**
 * Tests how many units of work the reading of component files and the checks across them count for
 * each element of a list, exactly, so that a loop or a copy that stops counting is seen. A budget is
 * polled once per 1024 units, so the units per element follow from the polls of a long list.
 */
class ComponentWorkTest {

    private static final int ELEMENTS = 1 << 17;
    private static final int COMPONENTS = 1 << 14;

    private static Budget counting(long[] polls) {
        return new Budget(Budget.NO_LIMIT, Budget.NO_LIMIT, Budget.NO_LIMIT - 1, () -> {
            polls[0]++;
            return 0;
        });
    }

    private static String list(int count, IntFunction<String> element) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) {
            text.append(element.apply(i));
        }
        return text.toString();
    }

    private static ComponentFile read(String file, String text, Budget budget) {
        try {
            return TgReader.readTg(new ByteArrayInputStream(raw(text)), file, budget, found -> { });
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /**
     * Checks the polls that a list of {@link #ELEMENTS} elements causes besides those of its bytes.
     *
     * @param units the units that each element counts
     * @param rest the further polls: a copy counts its whole length at once, which polls once, and the
     *     units left at the end of a computation are not polled for
     */
    private static void check(long units, long rest, String before, IntFunction<String> element, String after) {
        String elements = list(ELEMENTS, element);
        long[] polls = {0};
        read("A.tg", before + elements + after, counting(polls)).close();
        long[] bytes = {0};
        read("A.tg", before + "/*" + "c".repeat(elements.length() - 4) + "*/" + after, counting(bytes)).close();
        assertEquals(units * (ELEMENTS / 1024) + rest, polls[0] - bytes[0],
                () -> before + element.apply(0) + element.apply(1) + "..." + after);
    }

    /** Checks the polls of the network step as {@link #check} does; the lists have {@code elements} elements. */
    private static void checkStep(int elements, long units, long rest, String... texts) {
        long[] polls = {0};
        Budget budget = counting(polls);
        List<ComponentFile> files = new ArrayList<>();
        for (int i = 0; i < texts.length; i++) {
            files.add(read("C" + i + ".tg", texts[i], budget));
        }
        long before = polls[0];
        NetworkStep.run(files, "system", budget, found -> { }).close();
        assertEquals(units * (elements / 1024) + rest, polls[0] - before);
        files.forEach(ComponentFile::close);
        assertEquals(0, budget.accountedMemory());
    }

    @Test
    void headersCountEveryName() {
        check(1, 0, "#foo", i -> " w", " loc: 0");
        // The name, its lookup and its entry; the copy of the table and of the texts of the automaton.
        check(5, 24, "#clocks", i -> " x" + i, " loc: 0");
        // The same; the search for the label among those of the edges, two; its warning.
        check(8, 31, "#sync", i -> " x" + i, " loc: 0");
        check(1, -1, "#sync", i -> " fresh", " loc: 0");
    }

    @Test
    void locationsCountEveryElement() {
        // The location, its lookup, its entry, its place in the builder; two copies.
        check(6, 40, "", i -> " loc: " + i, " ");
        // The proposition, its lookup, its warning; init is not looked up.
        check(3, 7, "loc: 0 prop: P", i -> " P", "");
        check(2, 7, "loc: 0 prop: init", i -> " init", "");
        // The proposition, its lookup, its entry, its use in the builder; two copies.
        check(6, 33, "loc: 0 prop:", i -> " P" + i, "");
        check(1, -1, "loc: 0 prop:", i -> " fresh", "");
        check(1, 0, "loc: 0 invar: TRUE", i -> " and TRUE", "");
        // The atom, the lookup of the clock, the bound in the builder.
        check(3, 10, "#clocks x loc: 0 invar: TRUE", i -> " and x < 1", "");
        // The atom and its two parentheses.
        check(3, 0, "loc: 0 invar: TRUE", i -> " and (TRUE)", "");
    }

    @Test
    void edgesCountEveryElement() {
        // Every edge polls once, when its formula is begun. Besides: the edge, its atom, the lookup of its
        // target, its place in the builder, and the check that it has a target.
        int poll = 1024;
        check(poll + 5, 15, "loc: 0 trans:", i -> " TRUE => ; ; goto 0", "");
        // The held target, its second lookup and its place in the builder.
        check(poll + 5 + 3, 23, "loc: 0 trans:", i -> " TRUE => ; ; goto 1", " loc: 1");
        // The label, its lookups among labels and channels, its check and its copy in the builder.
        check(poll + 5 + 5, 19, "loc: 0 trans:", i -> " TRUE => a ; ; goto 0", "");
        // The assignment, the lookup of its clock, its check and its copy in the builder.
        check(poll + 5 + 4, 19, "#clocks x loc: 0 trans:", i -> " TRUE => ; x := 0 ; goto 0", "");
    }

    @Test
    void guardsCountEveryElement() {
        // The atom and the lookup of its clock; two nodes in the builder.
        check(4, 22, "#clocks x loc: 0 trans: x < 1", i -> " or x < 1", " => ; ; goto 0");
        check(6, 13, "#clocks x loc: 0 trans: x < 1", i -> " or (x < 1)", " => ; ; goto 0");
        // After an error there is no builder.
        check(4, 0, "#clocks x x loc: 0 trans: x < 1", i -> " or (x < 1)", " => ; ; goto 0");
    }

    @Test
    void openParenthesesCountWithTheCopiesOfTheirStacks() {
        String start = "#clocks x loc: 0 trans: x < 1 ";
        String nested = "or (x < 1 ".repeat(ELEMENTS) + ")".repeat(ELEMENTS);
        long[] polls = {0};
        read("A.tg", start + nested + " => ; ; goto 0", counting(polls)).close();
        long[] bytes = {0};
        read("A.tg", start + "/*" + "c".repeat(nested.length() - 4) + "*/" + " => ; ; goto 0", counting(bytes))
                .close();
        // The atom, the lookup of its clock, its two parentheses, and its two nodes in the builder.
        // The rest are the copies of the growing stacks and of the formula.
        assertEquals(6 * (ELEMENTS / 1024) + 40, polls[0] - bytes[0]);
    }

    @Test
    void labelsAndResetsCountEveryElement() {
        // The label, its lookup, its warning.
        check(3, 7, "loc: 0 trans: TRUE => a", i -> " a", " ; ; goto 0");
        // The label, its lookup, its entry, its lookup among the channels, its use in the builder; two copies.
        check(7, 33, "loc: 0 trans: TRUE =>", i -> " a" + i, " ; ; goto 0");
        check(1, -1, "loc: 0 trans: TRUE =>", i -> " fresh", " ; ; goto 0");
        // The reset, the lookup of its clock, its warning.
        check(3, 7, "#clocks x loc: 0 trans: TRUE => ; RESET{ x", i -> " x", " } ; goto 0");
        check(1, -1, "loc: 0 trans: TRUE => ; RESET{", i -> " fresh", " } ; goto 0");
        check(3, 7, "#clocks x loc: 0 trans: TRUE => ; x := 0", i -> ", x := 0", " ; goto 0");
        check(1, 0, "loc: 0 trans: TRUE => ; fresh := 0", i -> ", fresh := 0", " ; goto 0");
    }

    @Test
    void theNetworkStepCountsEveryComponentInEachPass() {
        String[] files = new String[COMPONENTS];
        Arrays.fill(files, "loc: 0");
        // Three passes over the files and one over the sizes of their lists; the name of the component,
        // three; the passes for clocks, labels and propositions. For the network one pass over the files,
        // one over the automata, one for each of the four tables, and one for the channels.
        checkStep(COMPONENTS, 3 + 1 + 3 + 3 + 7, 2, files);
        // The channel of every edge is looked at once.
        checkStep(ELEMENTS, 1, 2, "loc: 0 trans:" + " TRUE => ; ; goto 0".repeat(ELEMENTS));
        files[COMPONENTS - 1] = "#clocks x x loc: 0";
        checkStep(COMPONENTS, 3 + 1 + 3 + 3, 0, files);
    }

    @Test
    void theNetworkStepCountsEveryNameInEachPass() {
        String names = list(ELEMENTS, i -> " x" + i);
        String clocks = "#clocks" + names + " loc: 0";
        String sync = "#sync" + names + " loc: 0";
        String used = "loc: 0 trans: TRUE =>" + names + " ; ; goto 0";
        // A name is counted with its lookup, two, and one more when it is new: by a check, and by a table.
        checkStep(ELEMENTS, 3 + 3, 2, clocks);
        checkStep(ELEMENTS, 3 + 2, 0, clocks, clocks);
        checkStep(ELEMENTS, 2 + 3, 4, "loc: 0 prop:" + names);
        // The rules of the label; the channel in its automaton and in the network.
        checkStep(ELEMENTS, 3 + 1 + 3 + 2, 44, sync);
        checkStep(ELEMENTS, 3 + 2 + 1 + 3 + 2 + 3, 45, sync, sync);
        // Two steps to the third component, and three names for the message.
        checkStep(ELEMENTS, 3 + 2 + 2 + 1 + 2 + 3, 41, sync, sync, sync);
        checkStep(ELEMENTS, 3 + 1 + 3, 44, used);
        // One step to the second component, and two names for the message.
        checkStep(ELEMENTS, 3 + 2 + 1 + 1 + 2 + 3 + 2, 44, used, used);
        // One step along the uses of the label.
        checkStep(ELEMENTS, 3 + 2 + 1 + 1, 41, sync, used);
    }
}
