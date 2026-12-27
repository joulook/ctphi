# Copyright 2026 The ctphi Authors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""The readers of .tg component files and the checks across them: the Java readers against the reader
in diff/, by their canonical dumps, and the reader in diff/ against results worked out by hand from
the rules."""

import os
import tempfile
import unittest

from diff import random_tg, testkit, tg_reader

SEEDS = range(600)
GROUP_SEEDS = range(300)
LONG = b"9" * 1001
MODELS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "fixtures", "kronos")
EDGE = b"loc: 0 trans: TRUE => a ; ; goto 0"
PAIR = b"#sync a loc: 0 trans: TRUE => a ; ; goto 1 loc: 1 trans: TRUE => a ; ; goto 0"

# Files given alone, each with all its findings, those of the checks across files included.
LEXICAL = [
    (b"\xef\xbb\xbf#clocks x\r\n\tloc: 0\rinvar: y <= 1\n", "3:8 E-TG-CLOCK-UNDECLARED"),
    (b"loc: 0 /* \xc3\xa9\xff */", "1:12 E-TG-ENCODING"),
    (b"loc: 0 \xc3\x28", "1:8 E-TG-ENCODING"),
    (b"/* \xc3\xa9 */ loc 0", "1:9 E-TG-SYNTAX"),
    (b"/* a\nb */ loc 0", "2:6 E-TG-SYNTAX"),
    (b"/* a /* b */ loc: 0", ""),
    (b"loc: 0 /* open", "1:8 E-TG-SYNTAX"),
    (b"/*/ loc: 0", "1:1 E-TG-SYNTAX"),
    (b"loc: 0 / 1", "1:8 E-TG-SYNTAX"),
    (b"loc: 0 // x", "1:8 E-TG-SYNTAX"),
    (b"loc: 0 %", "1:8 E-TG-SYNTAX"),
    (b"loc: \xc3\xa9", "1:6 E-TG-SYNTAX"),
    (b"loc: 3x", "1:6 E-TG-SYNTAX"),
    (b"loc: 1.2.3", "1:6 E-TG-SYNTAX"),
    (b"loc: 1e+", "1:6 E-TG-SYNTAX"),
    (b"# locs 1", "1:1 E-TG-SYNTAX"),
    (b"loc: 0 :", "1:8 E-TG-SYNTAX"),
    (b"loc : 0", "1:1 E-TG-SYNTAX"),
    (b"#clocks c loc : 0", "1:15 E-TG-SYNTAX"),
    (b"loc: 0 trans: loc : 1", "1:19 E-TG-SYNTAX"),
    (b"#clocks loc loc: 0 trans: TRUE => a ; loc:=0 ; goto 0", ""),
    (b"loc: 0 /* vector state: < 0 > */", "1:8 E-TG-PRODUCT"),
    (b"loc: 0 trans: L: x=1 =C> a ; ; goto 0", "1:15 E-TG-PRODUCT"),
    (b"loc: 0 trans: TRUE =C> a ; ; goto 0", "1:20 E-TG-PRODUCT"),
    (b"loc: 0 /* Vector state, vector  state, vector\nstate */", ""),
    (b"#clocks L loc: 0 trans: TRUE => a ; L:=0 ; goto 0", ""),
    (b"loc: 0 /* vvector state\xff", "1:8 E-TG-PRODUCT"),
    (b"/*" + b"c" * 65530 + b"vector state */ loc: 0", "1:1 E-TG-PRODUCT"),
    (b"#locs " + LONG, "1:7 E-TG-NUMBER"),
    (b"loc: 0 trans: TRUE => a ; ; goto " + LONG, "1:34 E-TG-NUMBER"),
    (b"#clocks x loc: 0 trans: x < " + LONG, "1:29 E-TG-NUMBER"),
    (b"#clocks x loc: 0 trans: x < -" + LONG, "1:30 E-TG-NUMBER"),
    (b"#clocks x loc: 0 trans: TRUE => a ; x := " + LONG, "1:42 E-TG-NUMBER"),
    (b"#clocks x y loc: 0 trans: x - y < " + LONG, "1:35 E-TG-NUMBER"),
    (b"#locs " + b"0" * 1000 + b"1 loc: 0", "1:7 E-TG-NUMBER"),
    (b"#clocks x loc: 0 trans: x < " + LONG + b".5 => a ; ; goto 0", "1:29 E-TG-CONST"),
    (b"#foo " + LONG + b" loc: 0", "1:1 E-TG-DIRECTIVE"),
    (b"loc: 0 " + b"x" * 40, "1:8 E-TG-SYNTAX"),
    (b"", "1:1 E-TG-EMPTY"),
    (b"loc:", "1:5 E-TG-SYNTAX"),
    (b"loc:\n", "2:1 E-TG-SYNTAX"),
    (b"loc: 0 trans: true => a ; ; goto 0 false => a ; ; goto 0", ""),
    (b"#locs3 loc: 0", "1:1 E-TG-DIRECTIVE"),
    (b"#foo a.b loc: 0", "1:1 E-TG-DIRECTIVE, 1:7 E-TG-SYNTAX"),
    (b"loc: 0 %\xff", "1:8 E-TG-SYNTAX"),
    # A token ends at a bad byte and is judged before it.
    (b"loc: 0 x\xff", "1:8 E-TG-SYNTAX"),
    (b"#clocks x\r\xff", "2:1 E-TG-ENCODING"),
    (b"\xef\xbb\xbf", "1:1 E-TG-EMPTY"),
    (b"loc: 0 \xef\xbb\xbf", "1:8 E-TG-SYNTAX"),
]

FORMS = [
    (b"#clocks x fresh loc: 0", "1:11 E-TG-RESERVED"),
    (b"#foo 3 bar loc: 0", "1:1 E-TG-DIRECTIVE"),
    (b"#clocks x #clocks y loc: 0", "1:11 E-TG-DIRECTIVE"),
    (b"#locs 1 #states 2 loc: 0", "1:9 E-TG-DIRECTIVE"),
    (b"#clocks x x loc: 0", "1:11 E-TG-DUP"),
    (b"#sync a b a loc: 0", "1:7 W-TG-SYNC-UNUSED, 1:9 W-TG-SYNC-UNUSED, 1:11 E-TG-DUP"),
    (b"#clocks x loc: 0 trans: x - z < 3 => a ; ; goto 0", "1:25 E-TG-DIAGONAL, 1:29 E-TG-CLOCK-UNDECLARED"),
    (b"#clocks x loc: 0 trans: x < +3 => a ; ; goto 0", "1:29 E-TG-CONST"),
    (b"#clocks x loc: 0 trans: TRUE => a ; x := 2.5 ; goto 0", "1:37 E-TG-ASSIGN"),
    (b"#clocks x loc: 0 invar: x > 05", "1:25 E-TG-INVARIANT"),
    (b"#clocks x loc: 0 invar: x = 5", "1:25 E-TG-INVARIANT"),
    (b"#clocks x y loc: 0 invar: x <= 1 or y <= 2", "1:34 E-TG-INVARIANT"),
    (b"#clocks x loc: 0 invar: FALSE", "1:25 E-TG-INVARIANT"),
    (b"loc: 0 loc: 00", "1:13 E-TG-LOC"),
    (b"loc: 0 trans: TRUE => a ; ; goto 7", "1:34 E-TG-LOC"),
    (b"#clocks x", "1:10 E-TG-EMPTY"),
    (b"loc: 0 prop: init loc: 1 prop: init", "1:32 E-TG-INIT"),
    (b"loc: 1 prop: P", "1:1 E-TG-INIT"),
    (b"#sync a b loc: 0 trans: TRUE => a b ; ; goto 0",
     "1:7 E-TG-SYNC-ALONE, 1:9 E-TG-SYNC-ALONE, 1:35 E-TG-SYNC-MULTI"),
    (b"#locs 2 loc: 0", "1:7 W-TG-COUNT"),
    (b"#states 2 state: 0", "1:9 W-TG-COUNT"),
    (b"#trans 2 loc: 0", "1:8 W-TG-COUNT"),
    (b"#clocks 3 x loc: 0", "1:9 W-TG-COUNT"),
    (b"#clocks x loc: 0", ""),
    (b"#locs " + b"9" * 1000 + b" loc: 0", "1:7 W-TG-COUNT"),
    (b"#sync a loc: 0", "1:7 W-TG-SYNC-UNUSED"),
    (b"#clocks x loc: 0 trans: TRUE => a ; RESET{ x, x } ; goto 0", "1:47 W-TG-RESET-DUP"),
    (b"loc: 0 trans: TRUE => a a ; ; goto 0", "1:25 W-TG-LIST-DUP"),
    (b"loc: 0 prop: P Q P", "1:18 W-TG-LIST-DUP"),
    (b"#sync a loc: 0 trans: TRUE => a ; ; goto 0", "1:7 E-TG-SYNC-ALONE"),
    (b"loc: 0 prop: a trans: TRUE => a ; ; goto 0", "1:14 E-TG-NAME-CLASH"),
    (b"#clocks x loc: 0 trans: " + b"y" * 40 + b" < 1 => a ; ; goto 0", "1:25 E-TG-CLOCK-UNDECLARED"),
    (b"loc: 0 trans: TRUE => a ; ; goto " + b"9" * 1000, "1:34 E-TG-LOC"),
]

RULES = [
    (b"#clocks x y z loc: 0 trans: x < 1 or y < 2 and z < 3 => a ; ; goto 0", ""),
    (b"loc: 0 /* a\rb */ loc 0", "2:6 E-TG-SYNTAX"),
    (b"loc: 0 /* a\r\nb */ loc 0", "2:6 E-TG-SYNTAX"),
    (b"loc: 0 trans: TRUE => a ; goto 0", "1:27 E-TG-SYNTAX"),
    (b"loc: 0 trans: TRUE => a goto 0", "1:25 E-TG-SYNTAX"),
    (b"loc: 0 trans: TRUE => a RESET{} ; goto 0", "1:25 E-TG-SYNTAX"),
    (b"#clocks x loc: 0 trans: x < 1 and and x < 2 => a ; ; goto 0", "1:35 E-TG-SYNTAX"),
    (b"#clocks x loc: 0 invar: or", "1:25 E-TG-SYNTAX"),
    (b"loc: 0 prop: goto", "1:14 E-TG-RESERVED"),
    (b"#sync and loc: 0", "1:7 E-TG-RESERVED"),
    (b"loc: 0 trans: init < 1 => a ; ; goto 0", "1:15 E-TG-RESERVED"),
    (b"loc: 0 trans: TRUE => a ; TRUE := 0 ; goto 0", "1:27 E-TG-RESERVED"),
    (b"#clocks x x loc 0", "1:17 E-TG-SYNTAX"),
    (b"#clocks x x loc: 0 \xff", "1:20 E-TG-ENCODING"),
    (b"#clocks x x #locs " + LONG, "1:19 E-TG-NUMBER"),
    (b"#clocks x x loc: 0 /* vector state */", "1:20 E-TG-PRODUCT"),
    (b"#clocks x loc: 0 trans: TRUE => a ; x := z ; goto 0", "1:37 E-TG-ASSIGN, 1:42 E-TG-CLOCK-UNDECLARED"),
    (b"#clocks x y loc: 0 invar: x - y >= -1", "1:27 E-TG-DIAGONAL"),
    (b"#clocks x loc: 0 invar: x <= -1", "1:30 E-TG-CONST"),
    (b"#clocks x loc: 0 invar: x = 1.5", "1:29 E-TG-CONST"),
    (b"loc: 0 prop: init loc: 0 prop: init", "1:24 E-TG-LOC"),
    (b"loc: 0 prop: init loc: 00 prop: init", "1:24 E-TG-LOC"),
    (b"#trans 1 #sync b loc: 0 loc: 0 trans: TRUE => b ; ; goto 0", "1:16 E-TG-SYNC-ALONE, 1:30 E-TG-LOC"),
    (b"#clocks x #clocks fresh loc: 0", "1:11 E-TG-DIRECTIVE, 1:19 E-TG-RESERVED"),
    (b"#locs 1 #locs " + LONG + b" loc: 0", "1:15 E-TG-NUMBER"),
    (b"#clocks x y loc: 0 trans: TRUE => a ; RESET{} ; goto 0 TRUE => a ; RESET{ x y }; goto 0 "
     b"TRUE => a ; x := 0, y := 0 ; goto 0", ""),
    (b"loc: 0 invar: TRUE prop: P", "1:20 E-TG-SYNTAX"),
    (b"loc: 0 prop: P prop: Q", "1:16 E-TG-SYNTAX"),
    (b"loc: 0 invar: trans:", "1:15 E-TG-SYNTAX"),
    (b"#clocks x loc: 0 trans: 3 < x => a ; ; goto 0", "1:25 E-TG-SYNTAX"),
    (b"loc: 0 " + LONG, "1:8 E-TG-SYNTAX"),
    (b"loc: " + LONG, "1:6 E-TG-NUMBER"),
    (b"state: " + b"0" * 1000 + b"1", "1:8 E-TG-NUMBER"),
    (b"loc/* c */: 0", "1:1 E-TG-SYNTAX"),
    (b"#clocks x loc: 0 trans: x > 1 and x = 2 => a ; ; goto 0", ""),
    (b"#clocks x loc: 0 invar: false", "1:25 E-TG-INVARIANT"),
    (b"#clocks 2 x x loc: 0", "1:13 E-TG-DUP"),
    (b"#clocks fresh fresh loc: 0", "1:9 E-TG-RESERVED, 1:15 E-TG-RESERVED"),
    (b"#clocks fresh loc: 0 invar: fresh <= 1", "1:9 E-TG-RESERVED, 1:29 E-TG-RESERVED"),
    # A finding placed at a reserved word that is reported there is dropped; at another token it stands.
    (b"loc: 0 invar: fresh > 1", "1:15 E-TG-RESERVED"),
    (b"loc: 0 invar: fresh > -1", "1:15 E-TG-RESERVED, 1:23 E-TG-CONST"),
    (b"#clocks x loc: 0 trans: x - TRUE < 1 => ; ; goto 0", "1:25 E-TG-DIAGONAL, 1:29 E-TG-RESERVED"),
    (b"#clocks x loc: 0 trans: fresh - x < 1 => ; ; goto 0", "1:25 E-TG-RESERVED"),
    (b"#clocks x loc: 0 trans: fresh - x < -1 => ; ; goto 0", "1:25 E-TG-RESERVED"),
    (b"loc: 0 trans: TRUE => ; init := 1 ; goto 0", "1:25 E-TG-RESERVED"),
    (b"loc: 0 trans: TRUE < 3 => ; ; goto 0", "1:20 E-TG-SYNTAX"),
    (b"#sync fresh b loc: 0 trans: TRUE => fresh b ; ; goto 0",
     "1:7 E-TG-RESERVED, 1:13 E-TG-SYNC-ALONE, 1:37 E-TG-RESERVED"),
    (b"#sync fresh b c loc: 0 trans: TRUE => b fresh c ; ; goto 0",
     "1:7 E-TG-RESERVED, 1:13 E-TG-SYNC-ALONE, 1:15 E-TG-SYNC-ALONE, 1:41 E-TG-RESERVED, 1:47 E-TG-SYNC-MULTI"),
    (b"#clocks 2 fresh x loc: 0", "1:11 E-TG-RESERVED"),
]

DECIDED = [
    (b"loc: 0 prop: init init", "1:19 W-TG-LIST-DUP"),
    (b"#clocks x loc: 0 trans: TRUE => a ; x := 0, x := 0 ; goto 0", "1:45 W-TG-RESET-DUP"),
    (b"#clocks x loc: 0 trans: TRUE => a ; x := 0, x := 1 ; goto 0", "1:45 E-TG-ASSIGN"),
    (b"#clocks x y loc: 0 invar: (x <= 1 and y < 2)", ""),
    (b"#clocks x loc: 0 invar: x >= -1", "1:25 E-TG-INVARIANT, 1:30 E-TG-CONST"),
    (b"#clocks c loc: 0 trans: c >= 1 => c ; ; goto 0", ""),
    (b"#clocks x #clocks y loc: 0 invar: y <= 1", "1:11 E-TG-DIRECTIVE, 1:35 E-TG-CLOCK-UNDECLARED"),
    (b"loc: 0 #sync a", "1:8 E-TG-SYNTAX"),
    (b"#locs 1 loc: 5 prop: init", ""),
    (b"loc: 0 trans: TRUE => a ; ; goto 0 TRUE => a ; ; goto 0", ""),
    (b"loc: 0 trans: FALSE => a ; ; goto 0", ""),
    (b"#clocks x loc: 0 invar: x < 0", ""),
    (b"loc: 1.0", "1:6 E-TG-SYNTAX"),
    (b"#clocks x, y loc: 0", "1:10 E-TG-SYNTAX"),
    (b"#clocks x loc: 0 trans: x == 3 => a ; ; goto 0", "1:28 E-TG-SYNTAX"),
    (b"#foo #foo loc: 0", "1:1 E-TG-DIRECTIVE, 1:6 E-TG-DIRECTIVE"),
    (b"#locs 1 #states 1 #locs 1 loc: 0", "1:9 E-TG-DIRECTIVE, 1:19 E-TG-DIRECTIVE"),
    (b"#sync a #sync b loc: 0", "1:7 W-TG-SYNC-UNUSED, 1:9 E-TG-DIRECTIVE"),
    (b"#clocks x loc: 0 trans: TRUE => a ; x := 1, x := 0 ; goto 0", "1:37 E-TG-ASSIGN"),
    (b"loc: 0 invar: x >= -1", "1:15 E-TG-CLOCK-UNDECLARED, 1:15 E-TG-INVARIANT, 1:20 E-TG-CONST"),
    (b"#clocks x loc: 0 trans: TRUE => a ; x := +0 ; goto 0", "1:37 E-TG-ASSIGN"),
]

SINGLE = LEXICAL + FORMS + RULES + DECIDED

# Groups with all their findings, each with the index of its file.
GROUPS = [
    ([("a-b.tg", b"loc: 0")], "0 0:0 E-TG-NAME"),
    ([("true.tg", b"loc: 0")], ""),
    ([(name, b"#clocks x loc: 0") for name in ("A.tg", "B.tg", "C.tg")],
     "1 1:9 E-TG-CLOCK-DUP, 2 1:9 E-TG-CLOCK-DUP"),
    ([(name, b"#sync a loc: 0") for name in ("A.tg", "B.tg", "C.tg")],
     "0 1:7 W-TG-SYNC-UNUSED, 1 1:7 W-TG-SYNC-UNUSED, 2 1:7 E-TG-SYNC-ARITY, 2 1:7 W-TG-SYNC-UNUSED"),
    ([(name + ".tg", b"#sync a loc: 0") for name in "ABCDEF"],
     "0 1:7 W-TG-SYNC-UNUSED, 1 1:7 W-TG-SYNC-UNUSED, 2 1:7 E-TG-SYNC-ARITY, 2 1:7 W-TG-SYNC-UNUSED, "
     "3 1:7 W-TG-SYNC-UNUSED, 4 1:7 W-TG-SYNC-UNUSED, 5 1:7 W-TG-SYNC-UNUSED"),
    ([("A.tg", b"#sync a loc: 0"), ("B.tg", b"#sync a loc: 0"), ("C.tg", EDGE), ("D.tg", EDGE)],
     "0 1:7 W-TG-SYNC-UNUSED, 1 1:7 W-TG-SYNC-UNUSED, 2 1:23 E-TG-SYNC-MIXED, 3 1:23 E-TG-SYNC-MIXED"),
    ([("A.tg", b"#sync a loc: 0"), ("B.tg", EDGE)], "0 1:7 W-TG-SYNC-UNUSED, 1 1:23 E-TG-SYNC-MIXED"),
    ([("A.tg", EDGE), ("B.tg", EDGE), ("C.tg", EDGE)], "1 1:23 W-TG-LOCAL-SHARED"),
    ([("A.tg", b"loc: 0 prop: a"), ("B.tg", EDGE)], "0 1:14 E-TG-NAME-CLASH"),
    ([("d1/A.tg", b"loc: 0"), ("d2/A.tg", b"loc: 0")], "1 0:0 E-TG-NAME"),
    ([("A.tg", b"#sync a " + EDGE), ("B.tg", b"#sync a loc: 0")], "1 1:7 W-TG-SYNC-UNUSED"),
    ([("Left.tg", PAIR), ("Right.tg", PAIR)], ""),
    ([("Left.tg", b"#clocks x " + PAIR), ("Right.tg", b"#clocks x " + PAIR)], "1 1:9 E-TG-CLOCK-DUP"),
    ([("A.tg", b"#clocks x x loc: 0"), ("B.tg", b"#clocks x loc 0")], "0 1:11 E-TG-DUP, 1 1:15 E-TG-SYNTAX"),
    ([("A.tg", b"#clocks x x loc: 0"), ("B.tg", b"#clocks x loc: 0")], "0 1:11 E-TG-DUP, 1 1:9 E-TG-CLOCK-DUP"),
    ([("A.tg", b"#sync fresh b loc: 0 trans: TRUE => fresh b ; ; goto 0"),
      ("B.tg", b"#sync b loc: 0 trans: TRUE => b ; ; goto 0")],
     "0 1:7 E-TG-RESERVED, 0 1:37 E-TG-RESERVED"),
    ([(name, b"loc: 0 trans: TRUE => fresh ; ; goto 0") for name in ("A.tg", "B.tg")],
     "0 1:23 E-TG-RESERVED, 1 1:23 E-TG-RESERVED"),
    ([("A.tg", b"#sync fresh loc: 0"), ("B.tg", b"loc: 0 trans: TRUE => fresh ; ; goto 0")],
     "0 1:7 E-TG-RESERVED, 1 1:23 E-TG-RESERVED"),
    ([("-" * 33 + "%d.tg" % index, b"#sync a loc: 0") for index in range(1, 6)],
     "0 0:0 E-TG-NAME, 0 1:7 W-TG-SYNC-UNUSED, 1 0:0 E-TG-NAME, 1 1:7 W-TG-SYNC-UNUSED, 2 0:0 E-TG-NAME, "
     "2 1:7 E-TG-SYNC-ARITY, 2 1:7 W-TG-SYNC-UNUSED, 3 0:0 E-TG-NAME, 3 1:7 W-TG-SYNC-UNUSED, 4 0:0 E-TG-NAME, "
     "4 1:7 W-TG-SYNC-UNUSED"),
    ([("A.tg", b"#clocks x #sync s loc: 0 prop: b trans: TRUE => a ; ; goto 0"),
      ("B.tg", b"#clocks x loc: 0 trans: TRUE => a b s ; ; goto 0")],
     "0 1:17 W-TG-SYNC-UNUSED, 0 1:32 E-TG-NAME-CLASH, 1 1:9 E-TG-CLOCK-DUP, 1 1:33 W-TG-LOCAL-SHARED, "
     "1 1:37 E-TG-SYNC-MIXED"),
]

# Whole dumps of groups.
HANDSHAKE = [("A.tg", b"#clocks c #sync go loc: 0 invar: c <= 3 trans: c >= 2 => go ; RESET{ c } ; goto 0"),
             ("B.tg", b"#sync go loc: 0 trans: TRUE => go ; ; goto 0")]
TABLES = [("A.tg", b"#clocks u v #sync s loc: 0 prop: P Q trans: TRUE => m s ; ; goto 0"),
          ("B.tg", b"#clocks w #sync t s loc: 0 prop: Q R trans: TRUE => n s ; ; goto 0 TRUE => m ; ; goto 0")]
DUMPS = [
    (HANDSHAKE, [
        "file 0", "file parsed", "component A", "clocks c", "channels go", "events go", "props",
        "location 0 {} [c<=3]", "initial 0", "edge 0 c>=2 {go} go {c} 0",
        "file 1", "file parsed", "component B", "clocks", "channels go", "events go", "props", "location 0 {} []",
        "initial 0", "edge 0 - {go} go {} 0",
        "network accepted", "clocks c", "channels go", "events go", "props",
        "map 0 clocks 0", "map 0 channels 0", "map 0 events 0", "map 0 props", "directions 0 send",
        "map 1 clocks", "map 1 channels 0", "map 1 events 0", "map 1 props", "directions 1 receive"]),
    (TABLES, [
        "file 0", "file parsed", "component A", "clocks u v", "channels s", "events m s", "props P Q",
        "location 0 {P,Q} []", "initial 0", "edge 0 - {m,s} s {} 0",
        "file 1", "file parsed", "diag 1:17 W-TG-SYNC-UNUSED", "component B", "clocks w", "channels t s",
        "events n s m", "props Q R", "location 0 {Q,R} []", "initial 0", "edge 0 - {n,s} s {} 0", "edge 0 - {m} - {} 0",
        "network accepted", "diag 1 1:76 W-TG-LOCAL-SHARED", "clocks u v w", "channels s t", "events m s n",
        "props P Q R",
        "map 0 clocks 0 1", "map 0 channels 0", "map 0 events 0 1", "map 0 props 0 1", "directions 0 send",
        "map 1 clocks 2", "map 1 channels 1 0", "map 1 events 2 1 0", "map 1 props 1 2", "directions 1 send receive"]),
    ([("A.tg", b"loc 0"), ("B.tg", b"loc: 0 loc: 0")], [
        "file 0", "file failed", "diag 1:1 E-TG-SYNTAX", "invalid", "file 1", "file parsed", "diag 1:13 E-TG-LOC",
        "invalid", "network skipped"]),
]

# Single files with the lines of their guards, invariants and resets.
TREES = [
    (b"#clocks x y loc: 007 prop: init P trans: (x < 1 or y >= 2) and TRUE => ; ; goto 1 loc: 1 invar: TRUE and x = 0",
     ["location 7 {P} []", "location 1 {} [x<=0]", "initial 7", "edge 7 and(or(x<1,y>=2),true) {} - {} 1"]),
    (b"#clocks x y loc: 0 invar: (x < 03 and y <= 2) and x = 00 trans: ((true)) => ; y := 00, x := 0 ; goto 00",
     ["location 0 {} [x<3,y<=2,x<=0]", "initial 0", "edge 0 - {} - {x,y} 0"]),
    (b"loc: 0 trans: TRUE and TRUE => ; ; goto 0 (FALSE) => b a ; ; goto 0",
     ["location 0 {} []", "initial 0", "edge 0 and(true,true) {} - {} 0", "edge 0 false {a,b} - {} 0"]),
    (b"#clocks x loc: 0 trans: x<1 or x>2 and x=3 or x<=4 => ; ; goto 0 x<1 and (x<2 and x<3) and x<4 => ; ; goto 0",
     ["location 0 {} []", "initial 0", "edge 0 or(or(x<1,and(x>2,x=3)),x<=4) {} - {} 0",
      "edge 0 and(and(x<1,and(x<2,x<3)),x<4) {} - {} 0"]),
]

CODES = {
    "E-TG-ENCODING", "E-TG-SYNTAX", "E-TG-NUMBER", "E-TG-PRODUCT", "E-TG-RESERVED", "E-TG-NAME", "E-TG-DIRECTIVE",
    "E-TG-DUP", "E-TG-DIAGONAL", "E-TG-CONST", "E-TG-ASSIGN", "E-TG-INVARIANT", "E-TG-CLOCK-UNDECLARED", "E-TG-LOC",
    "E-TG-EMPTY", "E-TG-INIT", "E-TG-SYNC-MULTI", "W-TG-COUNT", "W-TG-SYNC-UNUSED", "W-TG-RESET-DUP",
    "W-TG-LIST-DUP", "E-TG-CLOCK-DUP", "E-TG-SYNC-ARITY", "E-TG-SYNC-MIXED", "E-TG-SYNC-ALONE", "W-TG-LOCAL-SHARED",
    "E-TG-NAME-CLASH"}

# What the random inputs must contain besides every code, by the names the reader gives in `facts`.
SITUATIONS = {
    "E-TG-NAME no identifier", "E-TG-NAME twice", "E-TG-LOC twice", "E-TG-LOC goto", "E-TG-INIT many",
    "E-TG-INIT none", "E-TG-DIRECTIVE unsupported", "E-TG-DIRECTIVE twice", "E-TG-DIRECTIVE two spellings",
    "dropped before E-TG-ENCODING", "dropped before E-TG-SYNTAX", "dropped before E-TG-NUMBER",
    "dropped before E-TG-PRODUCT", "comment with CR", "comment with CR LF", "comment with non-ASCII",
    "RESET for a name in an edge", "goto for a name in an edge", "and for a name in an edge",
    "or for a name in an edge", "RESET in a name list", "goto in a name list", "and in a name list",
    "or in a name list", "section out of order", "reserved word suppresses another finding",
    "repeated directive ignores duplicate names", "diagonal suppresses constant or invariant finding",
    "assignment suppresses constant finding", "refused assignment does not count as a reset",
    "invariant operator and constant are checked separately", "empty component suppresses initial-location finding",
    "repeated location counts once as an initial location", "channel arity suppresses mixed-declaration finding",
    "mixed declaration suppresses missing-partner finding"}

# The same for files without an error.
ACCEPTED_SITUATIONS = {
    "guard with or and and", "guard changed by parentheses", "guard <", "guard <=", "guard =", "guard >=", "guard >",
    "invariant x = 0", "reset empty", "RESET of none", "RESET of one", "RESET with commas", "RESET with spaces",
    "assignment", "assignments"}


def findings(files):
    """All findings of a group as `INDEX LINE:COLUMN CODE`, those of the files and those across them."""
    network = tg_reader.Network(files)
    every = network.findings + [(index, *finding) for index, component in enumerate(network.components)
                                for finding in component.findings]
    return ["%d %d:%d %s" % finding for finding in sorted(every)]


def split(text):
    return text.split(", ") if text else []


def model_groups():
    """The models in fixtures/kronos as the list expected.txt there names them: path and files."""
    groups = []
    with open(os.path.join(MODELS, "expected.txt"), encoding="utf-8") as file:
        for line in file:
            word, rest = line.rstrip("\n").split(" ", 1)
            if word == "group":
                groups.append((rest, []))
            elif word == "file":
                name = rest.split(" ")[0]
                with open(os.path.join(MODELS, groups[-1][0], name), "rb") as model:
                    groups[-1][1].append((name, model.read()))
    return groups


def model_lines(path, files):
    """What expected.txt says of one model, from the dump of its files and network."""
    result, found, name = ["group " + path], [], None
    dump = tg_reader.group_dump(files)
    names = [file for file, _ in files]
    start = dump.index("network accepted")
    for line in dump[:start]:
        if line.startswith("file ") and line != "file parsed":
            name = names[int(line[5:])]
            result.append([name, 0, 0])
        elif line.startswith("location "):
            result[-1][1] += 1
        elif line.startswith("edge "):
            result[-1][2] += 1
        elif line.startswith("diag "):
            found.append("diag " + name + line[4:])
    sizes = {}
    for line in dump[start + 1:]:
        words = line.split(" ")
        if words[0] == "diag":
            found.append("diag " + " ".join([names[int(words[1])], *words[2:]]))
        elif words[0] in ("clocks", "channels", "events", "props"):
            sizes[words[0]] = len(words) - 1
    lines = [item if isinstance(item, str) else "file %s locations %d edges %d" % tuple(item) for item in result]
    return lines + found + ["network accepted " + " ".join("%s %d" % size for size in sizes.items())]


class TgReferenceTest(unittest.TestCase):
    """The reader in diff/ against results worked out by hand."""

    def test_findings_of_single_files(self):
        for data, expected in SINGLE:
            with self.subTest(data[:200]):
                self.assertEqual(findings([("A.tg", data)]), ["0 " + item for item in split(expected)])

    def test_findings_of_groups(self):
        for files, expected in GROUPS:
            with self.subTest([data[:80] for _, data in files]):
                self.assertEqual(findings(files), split(expected))

    def test_whole_dumps_of_groups(self):
        for files, expected in DUMPS:
            self.assertEqual(tg_reader.group_dump(files), expected)

    def test_models(self):
        groups = model_groups()
        self.assertEqual(len(groups), 22)
        self.assertEqual(sum(len(files) for _, files in groups), 82)
        with open(os.path.join(MODELS, "expected.txt"), encoding="utf-8") as file:
            expected = file.read().splitlines()
        self.assertEqual([line for path, files in groups for line in model_lines(path, files)], expected)

    def test_the_first_declarer_sends_in_either_order(self):
        self.assertEqual([line for line in tg_reader.group_dump(HANDSHAKE[::-1]) if line.startswith("directions")],
                         ["directions 0 send", "directions 1 receive"])

    def test_guards_invariants_and_resets(self):
        for data, expected in TREES:
            lines = tg_reader.dump("A.tg", data)
            self.assertEqual(lines[0], "file parsed")
            self.assertEqual([line for line in lines if line.startswith(("location", "initial", "edge", "diag"))],
                             expected)

    def test_deep_nesting_needs_no_recursion(self):
        depth = 100000
        nested = b"#clocks x loc: 0 trans: " + b"(" * depth + b"x < 1" + b")" * depth + b" => ; ; goto 0"
        self.assertEqual(tg_reader.dump("A.tg", nested)[-1], "edge 0 x<1 {} - {} 0")
        chain = b"loc: 0 trans: TRUE" + b" and TRUE" * depth + b" => ; ; goto 0"
        self.assertEqual(tg_reader.dump("A.tg", chain)[-1],
                         "edge 0 " + "and(" * depth + "true" + ",true)" * depth + " {} - {} 0")
        right = b"loc: 0 trans: " + b"TRUE and (" * depth + b"TRUE" + b")" * depth + b" => ; ; goto 0"
        self.assertEqual(tg_reader.dump("A.tg", right)[-1],
                         "edge 0 " + "and(true," * depth + "true" + ")" * depth + " {} - {} 0")

    def test_random_inputs_reach_every_rule(self):
        codes = set()
        facts = set()
        accepted_facts = set()
        accepted_files = 0
        for seed in SEEDS:
            component = tg_reader.Component(*random_tg.single(seed))
            codes.update(finding[2] for finding in component.findings)
            facts |= component.facts
            if component.valid:
                accepted_files += 1
                accepted_facts |= component.facts
        accepted = renumbered = handshakes = 0
        for seed in GROUP_SEEDS:
            network = tg_reader.Network(random_tg.group(seed))
            network.lines()
            codes.update(finding[3] for finding in network.findings)
            facts |= network.facts
            if network.accepted:
                accepted += 1
                renumbered += "map that is not the identity" in network.facts
                handshakes += "handshake" in network.facts
        self.assertEqual(sorted(CODES - codes), [])
        self.assertEqual(sorted(codes - CODES), [])
        self.assertEqual(sorted(SITUATIONS - facts), [])
        self.assertEqual(sorted(ACCEPTED_SITUATIONS - accepted_facts), [])
        self.assertGreaterEqual(accepted_files, 100)
        self.assertGreaterEqual(accepted, 50)
        self.assertGreaterEqual(renumbered, 20)
        self.assertGreaterEqual(handshakes, 10)


@unittest.skipUnless(testkit.available(), "needs the Java adapter, which diffTest provides")
class TgDifferentialTest(unittest.TestCase):
    """The Java readers and the reader in diff/ give the same dumps."""

    def compare(self, command, groups, expected):
        """Writes each group to a directory of its own, runs the adapter's command with one group on a
        line, and compares each dump with the expected one."""
        with tempfile.TemporaryDirectory() as directory:
            text = []
            for number, files in enumerate(groups):
                paths = []
                for name, data in files:
                    path = os.path.join(directory, str(number), name)
                    os.makedirs(os.path.dirname(path), exist_ok=True)
                    with open(path, "xb") as file:
                        file.write(data)
                    paths.append(path)
                text.append("\t".join(paths) + "\n")
            lines = testkit.run(command, "".join(text))
        dumps = [[]]
        for line in lines:
            if line == "end":
                dumps.append([])
            else:
                dumps[-1].append(line)
        self.assertEqual(dumps.pop(), [])
        self.assertEqual(len(dumps), len(groups))
        for files, java in zip(groups, dumps):
            with self.subTest([(name, data[:600]) for name, data in files]):
                self.assertEqual(java, expected(files))

    def compare_files(self, files):
        self.compare("components", [[file] for file in files], lambda group: tg_reader.dump(*group[0]))

    def compare_groups(self, groups):
        self.compare("networks", groups, tg_reader.group_dump)

    def test_fixed_files(self):
        self.compare_files([("A.tg", data) for data, _ in SINGLE + TREES])

    def test_fixed_files_as_networks(self):
        self.compare_groups([[("A.tg", data)] for data, _ in SINGLE + TREES])

    def test_fixed_groups(self):
        self.compare_groups([files for files, _ in GROUPS + DUMPS] + [HANDSHAKE[::-1]])

    def test_models(self):
        self.compare_groups([files for _, files in model_groups()])

    def test_random_files(self):
        self.compare_files([random_tg.single(seed) for seed in SEEDS])

    def test_random_groups(self):
        self.compare_groups([random_tg.group(seed) for seed in GROUP_SEEDS])


if __name__ == "__main__":
    unittest.main()
