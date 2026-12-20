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

import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The common base of the syntax-tree node types that have components which are themselves parts
 * of the tree (names, numbers, intervals, formulas, lists of these). Its methods never recurse
 * over the tree:
 *
 * <ul>
 *   <li>{@link #hashCode} returns a value that each node computes once, when it is created, from
 *       the stored hashes of its components; since components are created before the node, this
 *       is a constant amount of work per component;</li>
 *   <li>{@link #equals} compares two trees with an explicit stack of pairs of components;</li>
 *   <li>{@link #toString} gives the node's kind, the position of its first token and its number of
 *       children, without descending.</li>
 * </ul>
 *
 * <p>Two nodes are equal when they are of the same class and their components, positions
 * included, are equal in order. Formulas inside a node ({@link BooleanFormula}) are stored flat
 * and compare, hash and print without recursion of their own.
 *
 * <p>Only the classes of this package extend it.
 */
public abstract class TreeNode implements Positioned {

    /** Creates a node; for the subclasses of this package only. */
    TreeNode() {
    }

    /**
     * Returns the components of the node, the position first when it is one, in a fixed order.
     *
     * @return a new array of the components
     */
    abstract Object[] parts();

    /**
     * Returns the hash computed when the node was created.
     *
     * @return the stored hash
     */
    abstract int storedHash();

    /**
     * Computes the hash of a node from its class and components, reading only their stored or
     * shallow hashes.
     *
     * @param kind the class of the node
     * @param parts the components, in the order of {@link #parts()}
     * @return the hash
     */
    static int hashOf(Class<?> kind, Object... parts) {
        int hash = kind.getName().hashCode();
        for (Object part : parts) {
            hash = 31 * hash + Objects.hashCode(part);
        }
        return hash;
    }

    /**
     * Returns whether {@code other} is a node of the same class with equal components. The
     * comparison uses an explicit stack, so its stack use does not grow with the tree.
     *
     * @param other the object to compare with
     * @return whether the two trees are equal
     */
    @Override
    public final boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (other == null) {
            return false;
        }
        ArrayDeque<Object> pending = new ArrayDeque<>();
        pending.push(other);
        pending.push(this);
        while (!pending.isEmpty()) {
            Object left = pending.pop();
            Object right = pending.pop();
            if (left == right) {
                continue;
            }
            if (left instanceof TreeNode node) {
                if (right == null || right.getClass() != left.getClass()
                        || node.storedHash() != ((TreeNode) right).storedHash()) {
                    return false;
                }
                Object[] mine = node.parts();
                Object[] theirs = ((TreeNode) right).parts();
                for (int index = mine.length - 1; index >= 0; index--) {
                    pushPair(pending, mine[index], theirs[index]);
                }
            } else if (left instanceof List<?> list) {
                if (!(right instanceof List<?> otherList) || list.size() != otherList.size()) {
                    return false;
                }
                for (int index = list.size() - 1; index >= 0; index--) {
                    pushPair(pending, list.get(index), otherList.get(index));
                }
            } else if (left instanceof Optional<?> optional) {
                if (!(right instanceof Optional<?> otherOptional)
                        || optional.isPresent() != otherOptional.isPresent()) {
                    return false;
                }
                if (optional.isPresent()) {
                    pushPair(pending, optional.get(), otherOptional.get());
                }
            } else if (!Objects.equals(left, right)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Returns the hash stored when the node was created.
     *
     * @return the hash
     */
    @Override
    public final int hashCode() {
        return storedHash();
    }

    /**
     * Returns the kind of the node, the position of its first token and the number of its
     * children, for example {@code Sd[1:16, 4 children]}. The children are the components other
     * than the position, each element of a list counted once and an absent optional component not
     * at all. The text does not descend into the children.
     *
     * @return the text
     */
    @Override
    public final String toString() {
        Object[] mine = parts();
        long children = 0;
        for (Object part : mine) {
            if (part instanceof List<?> list) {
                children += list.size();
            } else if (part instanceof Optional<?> optional) {
                children += optional.isPresent() ? 1 : 0;
            } else if (!(part instanceof Position)) {
                children++;
            }
        }
        Position position = position();
        return getClass().getSimpleName() + "[" + position.line() + ":" + position.column() + ", " + children
                + (children == 1 ? " child]" : " children]");
    }

    private static void pushPair(ArrayDeque<Object> pending, Object left, Object right) {
        if (left == null || right == null) {
            if (left != right) {
                pending.push(Boolean.TRUE);
                pending.push(Boolean.FALSE);
            }
            return;
        }
        pending.push(right);
        pending.push(left);
    }
}
