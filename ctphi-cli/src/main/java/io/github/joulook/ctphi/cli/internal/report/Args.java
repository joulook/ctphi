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

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Argument checks shared by the report model and the run that builds it: null checks by parameter
 * name, list copies and uniqueness.
 *
 * <p>Every constructor and method of these packages checks its arguments in one order: first that
 * no argument and no list element is null, in parameter order; then the state of the object, for
 * a method; then the values of the arguments.
 */
public final class Args {

    private Args() {
    }

    /**
     * Throws a {@link NullPointerException} with the message {@code name} if {@code value} is null.
     *
     * @param <T> the type of the value
     * @param value the argument
     * @param name the parameter name
     * @return {@code value}
     * @throws NullPointerException if {@code value} is null
     */
    public static <T> T nonNull(T value, String name) {
        if (value == null) {
            throw new NullPointerException(name);
        }
        return value;
    }

    /**
     * Returns an unmodifiable copy of {@code list}. A null list is refused with the message
     * {@code name}, a null element with the message {@code name[index]}.
     *
     * @param <T> the element type
     * @param list the argument
     * @param name the parameter name
     * @return the copy
     * @throws NullPointerException if {@code list} or an element is null
     */
    public static <T> List<T> copy(List<T> list, String name) {
        nonNull(list, name);
        int index = 0;
        for (T element : list) {
            if (element == null) {
                throw new NullPointerException(name + "[" + index + "]");
            }
            index++;
        }
        return List.copyOf(list);
    }

    /**
     * Checks that no two elements of {@code list} are equal.
     *
     * @param list the list, without null elements
     * @param what what the list is, for the message
     * @throws IllegalArgumentException if an element repeats
     */
    public static void distinct(List<?> list, String what) {
        Set<Object> seen = new HashSet<>();
        for (Object element : list) {
            if (!seen.add(element)) {
                throw new IllegalArgumentException(what + " repeats an element");
            }
        }
    }
}
