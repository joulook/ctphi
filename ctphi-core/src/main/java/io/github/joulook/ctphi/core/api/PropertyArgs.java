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

package io.github.joulook.ctphi.core.api;

import java.util.List;

/**
 * The argument checks shared by the types of the property syntax tree. Each method checks one
 * argument and names it in its exception; the constructors call them for their null arguments
 * first, in parameter order, and then for the values.
 */
final class PropertyArgs {

    private PropertyArgs() {
    }

    /**
     * Checks that {@code value} is not null.
     *
     * @param <T> the type of the value
     * @param value the value
     * @param name the parameter name
     * @return the value
     * @throws NullPointerException if {@code value} is null
     */
    static <T> T nonNull(T value, String name) {
        if (value == null) {
            throw new NullPointerException(name);
        }
        return value;
    }

    /**
     * Checks that {@code list} and its elements are not null, and copies it.
     *
     * @param <T> the type of the elements
     * @param list the list
     * @param name the parameter name
     * @return an unmodifiable copy
     * @throws NullPointerException if {@code list} is null or holds a null element, which the
     *     message names with its index
     */
    static <T> List<T> copy(List<T> list, String name) {
        nonNull(list, name);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == null) {
                throw new NullPointerException(name + "[" + i + "]");
            }
        }
        return List.copyOf(list);
    }

    /**
     * Checks that a non-null list is not empty.
     *
     * @param list the list
     * @param name the parameter name
     * @throws IllegalArgumentException if it is empty
     */
    static void requireNotEmpty(List<?> list, String name) {
        if (list.isEmpty()) {
            throw new IllegalArgumentException(name + " is empty");
        }
    }

    /**
     * Checks that the value of a non-null literal is a natural number: finite and not negative.
     *
     * @param literal the literal
     * @param name the parameter name
     * @throws IllegalArgumentException if its value is infinite or negative
     */
    static void requireNatural(Literal literal, String name) {
        Ext value = literal.value();
        if (!value.isFinite() || value.signum() < 0) {
            throw new IllegalArgumentException(name + " is not a natural number: " + value);
        }
    }

    /**
     * Checks that the value of a non-null literal is a natural number or {@code +inf}.
     *
     * @param literal the literal
     * @param name the parameter name
     * @throws IllegalArgumentException if its value is {@code -inf} or negative
     */
    static void requireNaturalOrInfinity(Literal literal, String name) {
        if (!literal.value().isPosInf()) {
            requireNatural(literal, name);
        }
    }

    /**
     * Checks that the value of a non-null literal is a lower bound: an integer or {@code -inf}.
     *
     * @param literal the literal
     * @param name the parameter name
     * @throws IllegalArgumentException if its value is {@code +inf}
     */
    static void requireLowerBound(Literal literal, String name) {
        if (literal.value().isPosInf()) {
            throw new IllegalArgumentException(name + " is not an integer or -inf: " + literal.value());
        }
    }

    /**
     * Checks that the value of a non-null literal is an upper bound: an integer or {@code +inf}.
     *
     * @param literal the literal
     * @param name the parameter name
     * @throws IllegalArgumentException if its value is {@code -inf}
     */
    static void requireUpperBound(Literal literal, String name) {
        if (literal.value().isNegInf()) {
            throw new IllegalArgumentException(name + " is not an integer or +inf: " + literal.value());
        }
    }
}
