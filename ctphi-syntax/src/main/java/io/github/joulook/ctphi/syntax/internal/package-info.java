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

/**
 * The reading of model and property files: a tokenizer that streams the bytes of a file, with
 * the line and column of every token, the parsers built on it, and the static checks of the files.
 * A file is read once; the tokenizer keeps only the current token, and everything the reading
 * keeps is accounted with the budget of the read. The codes and messages of the diagnostics are
 * in one table.
 */
package io.github.joulook.ctphi.syntax.internal;
