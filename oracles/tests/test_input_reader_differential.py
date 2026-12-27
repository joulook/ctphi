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

"""The readers of .ctm and .ctp files and the cross-file step: the Java readers against the reader in
diff/, by their canonical dumps, and the reader in diff/ against results worked out by hand."""

import os
import re
import tempfile
import unittest

from diff import input_reader, random_inputs, testkit

SEEDS = range(600)
GROUP_SEEDS = range(300)
DEEP = 20000

FIXTURES = [
    ("M.ctm", b"dtg M { events a; state true; state true; init true; }"),
    ("M.ctm", b"dtg M { events a; props true; state q; init q; }"),
    ("M.ctm", b"dtg M { events a, b; props p; state q {p}; init q; }"),
    ("M.ctm", b"dtg M {\n  events a;\n  state q0;\n  state q0;\n  state q1 {a, z};\n  edge q0 -> q9 [0,1];\n"
              b"  init q0;\n}\ndtg N {\n  events a;\n  state r;\n  init r;\n}\n"),
    ("M.ctm", b"dtg M { events ; state q; edge q -> q [3,2]; init q; }"),
    ("M.ctm", b"dtg M { events a; state q; edge q -> q [2,2]; edge q -> q [0007, inf); init q; }"),
    ("M.ctm", b"rdtg N { events a; clocks ; automaton A { location l; init l; } }\n"
              b"dtg D { events a; state q; init q; }\n"),
    ("M.ctm", b"rdtg R { events s; colored s; registers y; mode global; state q; init q; }"),
    ("M.ctm", b"rdtg N { events a; { }"),
    ("M.ctm", b""),
    ("M.ctm", b"\xef\xbb\xbf"),
    ("M.ctm", b"\xef\xbb\xbf// only a comment"),
    ("M.ctm", b"dtg M { events a; state q; init q; }\r\n\r// \xef\xbb\xbf comment\n\xef\xbb\xbf"),
    ("M.ctm", b"dtg M { events a; state q; init q; } // \xff"),
    ("M.ctm", b"dtg M { events a; state q; init q; }\n\xed\xa0\x80"),
    ("M.ctm", b"dtg M { events a; state q; init q; }\ndtg B { events b"),
    ("M.ctm", b"dtg M { events a; state q; init q; } %"),
    ("M.ctm", b"dtg M { events a; state q; init q; } /* no */"),
    ("M.ctm", b"dtg M { events a; state q; edge q -> q [1,2]; edge q -> q [1, 2); init q; }"),
    ("M.ctm", b"dtg x { events inf, dtg; props state; state edge {dtg}; init edge; }"),
    ("P.ctp", b"check C { rank(g;e,f;[0,0]) && ranks{nn(e,f,[0,1])} && !card(g <= e); }"),
    ("P.ctp", b"check true on M { sd(a,b,0,1); }"),
    ("P.ctp", b"check C on M { sd(true,b,0,1); }"),
    ("P.ctp", b"check C on M { sd(a,b,0,1) }"),
    ("P.ctp", b"check C on M time integer time dense backend lbl budget (a,b) 0012 kleene lms reference strict "
              b"names raw { reaction_local(a,b,-inf,inf); }"),
    ("P.ctp", b"check C { clauseI(a,b; true || p || c@07); }"),
    ("P.ctp", b"check C { clauseR(a,b; trigger #a < $x; skip !(#a == #b); left c@1 && p; within (2,3); "
              b"target true); }\ncheck D { clauseS(e,f; trigger true; skip false; within (3, inf)); }"),
    ("P.ctp", b"check C { order(a,b) || order(b,a) && !(order(a,c)); }"),
    ("P.ctp", b"check C { order(a,b) && (order(a,c) || order(b,c)) && order(c,a); }"),
    ("P.ctp", b"check C { pattern(e, 10; 0, 3, 007; 1, 2) && arbitrary(e; (1,2), (0, inf)) && burst(e,1,2,3); }"),
    ("P.ctp", b"check C { strongsync(a, b, c; inf) && insync_idx(a, b; c; 3) && outsync(a; b, c; 0); }"),
    ("P.ctp", b"check C { rank(g; e, f; (-inf, -3]) && oblig(e -> f, empty) && nn(e, f, (-0, inf)); }"),
    ("P.ctp", b"check C { sd(a,b,3x,1); }"),
    ("P.ctp", b"check C { sd(a,b,-3x,1); }"),
    ("P.ctp", b"check C { sd(a,b,- 1,1); }"),
    ("P.ctp", b"check C { sd(a,b,-infx,1); }"),
    ("P.ctp", b"check C { clauseI(a,b; $y); }"),
    ("P.ctp", b"check C { clauseI(a,b; Left @ 0); }"),
    ("P.ctp", b"check C { clauseI(a,b; Left@ 0); }"),
    ("P.ctp", b"check C { clauseI(a,b; p & q); }"),
    ("P.ctp", b"check C { clauseI(a,b; p | q); }"),
    ("P.ctp", b"check C { clauseI(a,b; #a = #b); }"),
    ("P.ctp", b"check C { sd(a,b,0,1); } /"),
    ("P.ctp", b"check C { sd(a,b,0,1); } // end"),
    ("P.ctp", b"check \xc3\xa9 { sd(a,b,0,1); }"),
    ("P.ctp", b"check C {\tsd(a,b,0,1);\x00}"),
    ("P.ctp", b"check C { sd(a,b,0,1); }\r\r\n\rcheck"),
    ("P.ctp", b"check C { sd(a,b,0," + b"9" * 1000 + b"); }"),
    ("P.ctp", b"check C { " + b"!(" * DEEP + b"order(a,b)" + b")" * DEEP + b"; }"),
    ("M.ctm", b"dtg M { events a; state q; state q {z}; init q; }"),
    ("M.ctm", b"dtg M { events a; state true; state true {z}; init true; }"),
    ("P.ctp", b"check C on true { se(a); }"),
    ("M.ctm", b"dtg true { events a; state q; init q; }"),
    ("P.ctp", b"check C { clauseI(a,b; " + b"!(" * DEEP + b"p" + b")" * DEEP + b"); }"),
]

# Single files with their complete per-file dumps, worked out by hand from the static checks; the
# positions of the diagnostics come from the stated examples of the rules.
NOTE_FILES = [
    # Byte-order mark, line ends and a tab: the mark has no column, the tab is column 1.
    ("P.ctp", b"\xef\xbb\xbfcheck C on M {\r\n\tsd(a,a,0,1);\r}\n",
     ["file parsed", "diag 2:7 E-CTP-MEMBER-EVENTS", "check C on M", "formula sd(a a 0 1)"]),
    # Edge intervals.
    ("M.ctm", b"dtg M { events a; state q0; state q1; edge q0 -> q1 [3,2]; init q0; }",
     ["file parsed", "diag 1:53 E-CTM-INTERVAL", "invalid M"]),
    ("M.ctm", b"dtg M { events a; state q0; state q1; edge q0 -> q1 [2,2]; init q0; }",
     ["file parsed", "dtg M", "events a", "props", "state q0 {}", "state q1 {}", "edge q0 q1 2 2", "init q0"]),
    # Names declared twice or not at all in one file; a declaration name repeated in the file.
    ("f.ctm", b"dtg M {\n  events a;\n  state q0;\n  state q0;\n  state q1 {a, z};\n  edge q0 -> q9 [0,1];\n"
              b"  init q0;\n}\ndtg M {\n  events a;\n  state r;\n  init r;\n}\n",
     ["file parsed", "diag 4:9 E-CTM-DUP", "diag 5:16 E-CTM-UNDECLARED", "diag 6:14 E-CTM-UNDECLARED",
      "diag 9:5 E-CTM-NAME-DUP", "invalid M", "invalid M"]),
    # A name repeated inside one label set is accepted.
    ("M.ctm", b"dtg M { events a; state q1 {a, a}; init q1; }",
     ["file parsed", "dtg M", "events a", "props", "state q1 {a}", "init q1"]),
    # A network is read, and its name counts; an rdtg is reported at its keyword, and its name counts.
    ("M.ctm", b"network N { events a; clocks ; automaton A { location l; init l; } }\n"
              b"dtg N { events a; state q; init q; }",
     ["file parsed", "diag 2:5 E-CTM-NAME-DUP", "network N", "locations named", "component A", "clocks", "channels",
      "events", "props", "location l {} []", "initial l", "clocks", "channels", "events a", "props",
      "map 0 clocks", "map 0 channels", "map 0 events", "map 0 props", "invalid N"]),
    ("M.ctm", b"rdtg N { events a; clocks ; automaton A { location l; init l; } }\n"
              b"dtg N { events a; state q; init q; }",
     ["file parsed", "diag 1:1 E-FEATURE-UNAVAILABLE", "diag 2:5 E-CTM-NAME-DUP", "unavailable rdtg N",
      "invalid N"]),
    ("M.ctm", b"network N { events a;", ["file failed", "diag 1:22 E-CTM-SYNTAX"]),
    ("M.ctm", b"network N { events a;\n", ["file failed", "diag 2:1 E-CTM-SYNTAX"]),
    ("M.ctm", b"rdtg N { events a;\n",
     ["file failed", "diag 1:1 E-FEATURE-UNAVAILABLE", "diag 2:1 E-CTM-SYNTAX"]),
    ("M.ctm", b"rdtg N { events a; clocks ; channels c; automaton A { location l; init l; edge l -> l sync c ?; } "
              b"automaton B { location m; init m; edge m -> m sync c !; } }",
     ["file parsed", "diag 1:1 E-FEATURE-UNAVAILABLE", "unavailable rdtg N"]),
    # Events and propositions.
    ("M.ctm", b"dtg M { events a; props a; state q; init q; }",
     ["file parsed", "diag 1:25 E-CTM-EVENT-PROP", "invalid M"]),
    ("M.ctm", b"dtg M { events a; props Left@0; state q; init q; }",
     ["file parsed", "dtg M", "events a", "props Left@0", "state q {}", "init q"]),
    # Every static-check error of a declaration is reported; a late syntax error discards them.
    ("M.ctm", b"dtg M { events a; state q; edge q -> z [3,2]; init z; }",
     ["file parsed", "diag 1:38 E-CTM-UNDECLARED", "diag 1:40 E-CTM-INTERVAL", "diag 1:52 E-CTM-UNDECLARED",
      "invalid M"]),
    ("M.ctm", b"dtg A { events a; state q; init q; }\ndtg B { events b",
     ["file failed", "diag 2:17 E-CTM-SYNTAX"]),
    ("M.ctm", b"dtg A { events a; state q; edge q -> q [3,2]; init q; }\ndtg B { events b",
     ["file failed", "diag 2:17 E-CTM-SYNTAX"]),
    # A reserved word used where a declared name is needed, and not declared.
    ("M.ctm", b"dtg M { events a; state q {true}; init q; }",
     ["file parsed", "diag 1:28 E-CTM-RESERVED", "invalid M"]),
    # Check names.
    ("P.ctp", b"check C { se(a); }\ncheck C { se(a); }",
     ["file parsed", "diag 2:7 E-CTP-CHECK-DUP", "check C", "formula se(a)", "check C", "formula se(a)"]),
    # Options.
    ("P.ctp", b"check C on M time integer time integer { sd(a,b,0,1); }",
     ["file parsed", "diag 1:27 E-CTP-OPTION", "check C on M", "option time integer", "option time integer",
      "formula sd(a b 0 1)"]),
    ("P.ctp", b"check C on M backend obs backend lbl { sd(a,b,0,1); }",
     ["file parsed", "diag 1:26 E-CTP-OPTION", "check C on M", "option backend obs", "option backend lbl",
      "formula sd(a b 0 1)"]),
    ("P.ctp", b"check D on M budget (a,b) 1 { sd(a,b,0,1); }",
     ["file parsed", "diag 1:14 E-CTP-OPTION-CONTEXT", "check D on M", "option budget a b 1",
      "formula sd(a b 0 1)"]),
    ("P.ctp", b"check D on M backend lbl budget (a,b) 1 { sd(a,b,0,1); }",
     ["file parsed", "check D on M", "option backend lbl", "option budget a b 1", "formula sd(a b 0 1)"]),
    ("P.ctp", b"check C on M budget (a,b) 1 budget (b,a) 2 backend lbl { sd(a,b,0,1); }",
     ["file parsed", "diag 1:29 E-CTP-OPTION", "check C on M", "option budget a b 1", "option budget b a 2",
      "option backend lbl", "formula sd(a b 0 1)"]),
    ("P.ctp", b"check C on M budget (a,a) 1 backend lbl { sd(a,b,0,1); }",
     ["file parsed", "diag 1:14 E-CTP-OPTION", "check C on M", "option budget a a 1", "option backend lbl",
      "formula sd(a b 0 1)"]),
    ("P.ctp", b"check D on X names identity names raw { sd(a,b,0,1); }",
     ["file parsed", "diag 1:29 E-CTP-OPTION", "check D on X", "option names identity", "option names raw",
      "formula sd(a b 0 1)"]),
    # Bounds: a warning for an interval or bounds written in reverse order, none for an empty one in order.
    ("P.ctp", b"check G on M { sd(a,b,3,2); }",
     ["file parsed", "diag 1:23 W-CTP-EMPTY-INTERVAL", "check G on M", "formula sd(a b 3 2)"]),
    ("P.ctp", b"check R on M { reaction_idx(a,b,3,2); }",
     ["file parsed", "diag 1:33 W-CTP-EMPTY-INTERVAL", "check R on M", "formula reaction_idx(a b 3 2)"]),
    ("P.ctp", b"check A on M { age_idx(a,b,3,2); }",
     ["file parsed", "diag 1:28 W-CTP-EMPTY-INTERVAL", "check A on M", "formula age_idx(a b 3 2)"]),
    ("P.ctp", b"check N on M { nn(a,b,(4,-1)); }",
     ["file parsed", "diag 1:23 W-CTP-EMPTY-INTERVAL", "check N on M", "formula nn(a b (4,-1))"]),
    ("P.ctp", b"check W on M { clauseR(a,b; trigger true; skip false; left true; within (5,3); target true); }",
     ["file parsed", "diag 1:73 W-CTP-EMPTY-INTERVAL", "check W on M",
      "formula clauseR(a b true false true (5,3) true)"]),
    ("P.ctp", b"check G on M { sd(a,b,2,2) && oblig(a->b,[3,3)) && nn(a,b,(2,3)) && "
              b"clauseR(a,b; trigger true; skip false; left true; within (2,3); target true); }",
     ["file parsed", "check G on M", "formula (and (and (and sd(a b 2 2) oblig(a b [3,3))) nn(a b (2,3))) "
                                     "clauseR(a b true false true (2,3) true))"]),
    # Clause rows.
    ("P.ctp", b"check C on M { clauseI(a,a; true); }",
     ["file parsed", "diag 1:26 E-CTP-CLAUSE", "check C on M", "formula clauseI(a a true)"]),
    ("P.ctp", b"check C on M { clauseS(a,b; trigger true; skip false; within [1,3)); }",
     ["file parsed", "diag 1:62 E-CTP-CLAUSE", "check C on M", "formula clauseS(a b true false [1,3))"]),
    ("P.ctp", b"check C on M { clauseS(a,b; trigger true; skip false; within [0,3)); }",
     ["file parsed", "check C on M", "formula clauseS(a b true false [0,3))"]),
    # Member arguments.
    ("P.ctp", b"check C on M { repeat(e,1,2,0); }",
     ["file parsed", "diag 1:29 E-CTP-REPEAT", "check C on M", "formula repeat(e 1 2 0)"]),
    ("P.ctp", b"check C on M { repeat(e,3,2,1); }",
     ["file parsed", "diag 1:25 E-CTP-REPEAT", "check C on M", "formula repeat(e 3 2 1)"]),
    ("P.ctp", b"check C on M { arbitrary(e; (1,2), (4,3)); }",
     ["file parsed", "diag 1:36 E-CTP-ARBITRARY", "check C on M", "formula arbitrary(e [span(1 2) span(4 3)])"]),
    ("P.ctp", b"check C on M { burst(e,1,0,1); }",
     ["file parsed", "diag 1:26 E-CTP-BURST", "check C on M", "formula burst(e 1 0 1)"]),
    # Repeated events in members, one case per family.
    ("P.ctp", b"check A on M { sd(a,a,0,1); }",
     ["file parsed", "diag 1:21 E-CTP-MEMBER-EVENTS", "check A on M", "formula sd(a a 0 1)"]),
    ("P.ctp", b"check B on M { order(a,a); }",
     ["file parsed", "diag 1:24 E-CTP-MEMBER-EVENTS", "check B on M", "formula order(a a)"]),
    ("P.ctp", b"check C on M { strongsync(e,e;0); }",
     ["file parsed", "diag 1:29 E-CTP-MEMBER-EVENTS", "check C on M", "formula strongsync([e e] 0)"]),
    ("P.ctp", b"check D on M { strongsync(e;0); }",
     ["file parsed", "diag 1:16 E-CTP-MEMBER-EVENTS", "check D on M", "formula strongsync([e] 0)"]),
    ("P.ctp", b"check F on M { strongsync(e,f,e;0); }",
     ["file parsed", "diag 1:31 E-CTP-MEMBER-EVENTS", "check F on M", "formula strongsync([e f e] 0)"]),
    ("P.ctp", b"check E on M { reaction_idx(s,s,0,1); }",
     ["file parsed", "diag 1:31 E-CTP-MEMBER-EVENTS", "check E on M", "formula reaction_idx(s s 0 1)"]),
    ("P.ctp", b"check G on M { oblig(e->e,[0,1]) && nn(e,e,[0,0]) && rank(a;e,e;[1,2]) && card(e <= e) && "
              b"ranks{oblig(e->e,[1,1])} && age_idx(s,s,0,1); }",
     ["file parsed", "check G on M",
      "formula (and (and (and (and (and oblig(e e [0,1]) nn(e e [0,0])) rank(a e e [1,2])) card(e e)) "
      "ranks([oblig(e e [1,1])])) age_idx(s s 0 1))"]),
    # Atoms of clauses.
    ("P.ctp", b"check C on M { clauseI(a,b; #a == #c); }",
     ["file parsed", "diag 1:29 E-CTP-ATOM", "check C on M", "formula clauseI(a b #a==#c)"]),
    ("P.ctp", b"check C on M { clauseR(a,b; trigger true; skip false; left #a == $x; within [0,1]; target true); }",
     ["file parsed", "diag 1:60 E-CTP-ATOM", "check C on M", "formula clauseR(a b true false #a==$x [0,1] true)"]),
    ("P.ctp", b"check C on M { clauseI(a,b; #a == $x); }",
     ["file parsed", "diag 1:29 E-CTP-ATOM", "check C on M", "formula clauseI(a b #a==$x)"]),
    ("P.ctp", b"check C on M { clauseR(a,b; trigger true; skip false; left true; within [0,1]; target #a == #b); }",
     ["file parsed", "diag 1:87 E-CTP-ATOM", "check C on M", "formula clauseR(a b true false true [0,1] #a==#b)"]),
    # Dependent options.
    ("P.ctp", b"check A on M budget (a,b) 1 { sd(a,b,0,1); }",
     ["file parsed", "diag 1:14 E-CTP-OPTION-CONTEXT", "check A on M", "option budget a b 1", "formula sd(a b 0 1)"]),
    ("P.ctp", b"check B on M lms { sd(a,b,0,1); }",
     ["file parsed", "diag 1:14 E-CTP-OPTION-CONTEXT", "check B on M", "option lms", "formula sd(a b 0 1)"]),
    ("P.ctp", b"check C on M backend lbl kleene { sd(a,b,0,1); }",
     ["file parsed", "diag 1:26 E-CTP-OPTION-CONTEXT", "check C on M", "option backend lbl", "option kleene",
      "formula sd(a b 0 1)"]),
    ("P.ctp", b"check J on M backend lbl budget (a,b) 1 kleene { sd(a,b,0,1); }",
     ["file parsed", "check J on M", "option backend lbl", "option budget a b 1", "option kleene",
      "formula sd(a b 0 1)"]),
    ("P.ctp", b"check I on M reference strict kleene { strongsync(a,b;0); }",
     ["file parsed", "check I on M", "option reference strict", "option kleene", "formula strongsync([a b] 0)"]),
    ("P.ctp", b"check H on M backend obs backend lbl budget (a,b) 1 { sd(a,b,0,1); }",
     ["file parsed", "diag 1:26 E-CTP-OPTION", "diag 1:38 E-CTP-OPTION-CONTEXT", "check H on M",
      "option backend obs", "option backend lbl", "option budget a b 1", "formula sd(a b 0 1)"]),
    ("P.ctp", b"check D on R names raw { ec(s,r); }",
     ["file parsed", "diag 1:14 E-CTP-OPTION-CONTEXT", "check D on R", "option names raw", "formula ec(s r)"]),
    ("P.ctp", b"check E on R names raw { reaction_local(s,r,0,1) && age(s,r,0,1); }",
     ["file parsed", "diag 1:53 E-CTP-OPTION-CONTEXT", "check E on R", "option names raw",
      "formula (and reaction_local(s r 0 1) age(s r 0 1))"]),
    ("P.ctp", b"check F on R { reaction_local(s,r,0,1); }",
     ["file parsed", "diag 1:16 E-CTP-OPTION-CONTEXT", "check F on R", "formula reaction_local(s r 0 1)"]),
    ("P.ctp", b"check G on R names identity { reaction_local(s,r,0,1); }",
     ["file parsed", "diag 1:31 E-CTP-OPTION-CONTEXT", "check G on R", "option names identity",
      "formula reaction_local(s r 0 1)"]),
    ("P.ctp", b"check L on M backend obs budget (a,b) 1 kleene { sd(a,b,0,1); }",
     ["file parsed", "diag 1:26 E-CTP-OPTION-CONTEXT", "diag 1:41 E-CTP-OPTION-CONTEXT", "check L on M",
      "option backend obs", "option budget a b 1", "option kleene", "formula sd(a b 0 1)"]),
    # reaction_local without names raw: one diagnostic per check, at the first reaction_local.
    ("P.ctp", b"check F on R { reaction_local(s,r,0,1) && reaction_local(r,s,0,1); }",
     ["file parsed", "diag 1:16 E-CTP-OPTION-CONTEXT", "check F on R",
      "formula (and reaction_local(s r 0 1) reaction_local(r s 0 1))"]),
    # An equal budget pair is refused in the file.
    ("P.ctp", b"check C on M backend lbl budget (z,z) 1 { se(a); }",
     ["file parsed", "diag 1:26 E-CTP-OPTION", "check C on M", "option backend lbl", "option budget z z 1",
      "formula se(a)"]),
    # End of file after a line end.
    ("P.ctp", b"check C on M { sd(a,b,0,1);\r\n", ["file failed", "diag 2:1 E-CTP-SYNTAX"]),
    # Number length: at most 1000 digits where a number is taken, every digit counted; the grammar
    # judges first; an unavailable body takes no number; pending checks are dropped.
    ("M.ctm", b"dtg M { events a; state q; edge q -> q [1, " + b"9" * 1001 + b"]; init q; }",
     ["file failed", "diag 1:44 E-CTM-NUMBER"]),
    ("M.ctm", b"dtg M { events a; props Left@" + b"9" * 1001 + b"; state q; init q; }",
     ["file failed", "diag 1:25 E-CTM-NUMBER"]),
    ("M.ctm", b"dtg M { events a; state q {Left@" + b"9" * 1001 + b"}; init q; }",
     ["file failed", "diag 1:28 E-CTM-NUMBER"]),
    ("M.ctm", b"dtg M { events a; state q; edge q -> q [3,2]; edge q -> q [1, " + b"9" * 1001 + b"]; init q; }",
     ["file failed", "diag 1:63 E-CTM-NUMBER"]),
    ("M.ctm", b"rdtg N { events a; clocks x; automaton A { location l inv x <= " + b"9" * 1001
     + b"; init l; } }", ["file parsed", "diag 1:1 E-FEATURE-UNAVAILABLE", "unavailable rdtg N"]),
    ("M.ctm", b"network N { events a; clocks x; automaton A { location l inv x <= " + b"9" * 1001
     + b"; init l; } }", ["file failed", "diag 1:67 E-CTM-NUMBER"]),
    ("P.ctp", b"check C { sd(a,b,0," + b"9" * 1001 + b"); }", ["file failed", "diag 1:20 E-CTP-NUMBER"]),
    ("P.ctp", b"check C { sd(a,b,0,0" + b"0" * 1000 + b"); }", ["file failed", "diag 1:20 E-CTP-NUMBER"]),
    ("P.ctp", b"check C { sd(a,b,-" + b"9" * 1001 + b",1); }", ["file failed", "diag 1:18 E-CTP-NUMBER"]),
    ("P.ctp", b"check C { clauseI(a,b; Left@" + b"9" * 1001 + b"); }", ["file failed", "diag 1:24 E-CTP-NUMBER"]),
    ("P.ctp", b"check C { sd(" + b"9" * 1001 + b",b,0,1); }", ["file failed", "diag 1:14 E-CTP-SYNTAX"]),
    ("P.ctp", b"check C { sd(a,b,0," + b"9" * 1001 + b"x); }", ["file failed", "diag 1:20 E-CTP-SYNTAX"]),
    ("P.ctp", b"check C on M { sd(a,a,0,1); } check D on M { sd(a,b,0," + b"9" * 1001 + b"); }",
     ["file failed", "diag 1:55 E-CTP-NUMBER"]),
    # A later declaration of a name declared earlier in the file is invalid, also without its
    # E-CTM-NAME-DUP when the name is a reserved word.
    ("M.ctm", b"dtg true { events a; state q; init q; }\ndtg true { events a; state q; init q; }",
     ["file parsed", "diag 1:5 E-CTM-RESERVED", "diag 2:5 E-CTM-RESERVED", "dtg true", "events a",
      "props", "state q {}", "init q", "invalid true"]),
    # A word before an `@` whose digits run into a letter is a token of its own: the parser judges
    # it first, and the malformed rest is the error only where the word is admitted.
    ("M.ctm", b"dtg M { events a; state q x@1y; init q; }", ["file failed", "diag 1:27 E-CTM-SYNTAX"]),
    ("M.ctm", b"dtg M { events a; props p@1y; state q; init q; }", ["file failed", "diag 1:26 E-CTM-SYNTAX"]),
    ("M.ctm", b"dtg M { events a; state q; init q x@1; }", ["file failed", "diag 1:35 E-CTM-SYNTAX"]),
    # A reserved word after `on` is reported before a later syntax error.
    ("P.ctp", b"check C on true M { se(a); }", ["file failed", "diag 1:12 E-CTP-RESERVED", "diag 1:17 E-CTP-SYNTAX"]),
    ("P.ctp", b"check C on true, { se(a); }", ["file failed", "diag 1:12 E-CTP-RESERVED", "diag 1:16 E-CTP-SYNTAX"]),
    ("P.ctp", b"check C on fresh\n", ["file failed", "diag 1:12 E-CTP-RESERVED", "diag 2:1 E-CTP-SYNTAX"]),
    # A later dtg of a name declared earlier in the same file is invalid.
    ("M.ctm", b"dtg K { events a; state q; init q; } dtg K { events a; state q; init q; }",
     ["file parsed", "diag 1:42 E-CTM-NAME-DUP", "dtg K", "events a", "props", "state q {}", "init q",
      "invalid K"]),
    # A repeated equal budget pair gets only the repeat.
    ("P.ctp", b"check C on M backend lbl budget (a,a) 1 budget (a,a) 2 { se(a); }",
     ["file parsed", "diag 1:26 E-CTP-OPTION", "diag 1:41 E-CTP-OPTION", "check C on M", "option backend lbl",
      "option budget a a 1", "option budget a a 2", "formula se(a)"]),
]

_M_AB = ("M.ctm", b"dtg M { events a, b; state q; init q; }")
_M_A = ("M.ctm", b"dtg M { events a; state q; init q; }")
_T = ("T.ctm", b"dtg true { events a; state q; init q; }")
_M1 = ("m1.ctm", b"dtg A {\n  events a;\n  state q0\n  init q0;\n}\n")
_M2 = ("m2.ctm", b"dtg B {\n  events b;\n  state p0;\n  edge p0 -> p0 [3,2];\n  edge p0 -> p9 [1,1];\n"
                 b"  init p0;\n}\n")
_SEVEN = ("M.ctm", b"".join(b"dtg M%d { events a; state q; init q; }\n" % i for i in range(1, 8)))
_ON_R = ("P.ctp", b"check D on R names raw { ec(s,r); }\n"
                  b"check E on R names raw { reaction_local(s,r,0,1) && age(s,r,0,1); }\n"
                  b"check F on R { reaction_local(s,r,0,1); }\n"
                  b"check G on R names identity { reaction_local(s,r,0,1); }\n")

# Groups with their complete cross-file dumps, worked out by hand.
GROUPS = [
    # A file that fails parsing skips the cross-file step.
    ([_M1, _M2, ("P.ctp", b"check C on B { sd(b,b,0,1); }\ncheck D on Z { sd(a,b,0,1); }\n")], ["skipped"]),
    ([_M1, ("P.ctp", b"check C on M { insync_idx(a,b; c; 3); }")], ["skipped"]),
    # An unresolved model hides the names of its check.
    ([_M_AB, ("P.ctp", b"check C on X { sd(a,c,0,1);\n}")], ["diag 1 1:12 E-CTP-ON"]),
    # Reserved words get no other diagnostic, and the cross-file checks run.
    ([_M_AB, ("P.ctp", b"check true on M { sd(a,b,0,1); }")], []),
    ([_M_AB, ("P.ctp", b"check C on M { sd(true,b,0,1); }")], []),
    # Declaration names across files; checks use the earliest declaration.
    ([("f1.ctm", _M_A[1]), ("f2.ctm", b"dtg M { events b; state p; init p; }\ndtg M { events c; state r; init r; }"),
      ("P.ctp", b"check C on M { sd(a,b,0,1); }")],
     ["diag 1 1:5 E-CTM-NAME-DUP", "diag 2 1:21 E-CTP-UNKNOWN-NAME"]),
    # Names, options and members against a dtg.
    ([("M.ctm", b"dtg M { events a, b; props p; state q {p}; init q; }"),
      ("P.ctp", b"check F on M { sd(a,c,0,1) && sd(a,p,0,1); }\n"
                b"check G on M { clauseI(a,b; p && r); }\n"
                b"check H on M time dense { se(a); }\n"
                b"check I on M { reaction(a,b,0,1); }\n"
                b"check J on X { se(a); }\n"
                b"check K on M { clauseI(a,b; p); }\n"
                b"check L on M names identity { se(a); }\n")],
     ["diag 1 1:21 E-CTP-UNKNOWN-NAME", "diag 1 1:36 E-CTP-NOT-EVENT", "diag 1 2:34 E-CTP-UNKNOWN-NAME",
      "diag 1 3:19 E-CTP-DENSE", "diag 1 4:16 E-CTP-CAUSAL", "diag 1 5:12 E-CTP-ON", "diag 1 7:14 E-CTP-OPTION"]),
    ([_M_AB, ("P.ctp", b"check C on M { insync_idx(a,b; z; 3); }")], ["diag 1 1:32 E-CTP-UNKNOWN-NAME"]),
    ([_M_AB, ("P.ctp", b"check C on X { insync_idx(a,b; c; 3); }")], ["diag 1 1:12 E-CTP-ON"]),
    # The forms of a missing model.
    ([("E.ctm", b""), ("P.ctp", b"check C { sd(a,b,0,1); }")], ["diag 1 1:7 E-CTP-ON"]),
    ([_SEVEN, ("P.ctp", b"check C on X { sd(a,b,0,1); }")], ["diag 1 1:12 E-CTP-ON"]),
    ([_M_A, ("P.ctp", b"check D on X names identity names raw { sd(a,b,0,1); }")], ["diag 1 1:12 E-CTP-ON"]),
    ([("M.ctm", b"dtg M1 { events a; state q; init q; }\ndtg M2 { events a; state q; init q; }"),
      ("P.ctp", b"check C { sd(a,b,0,1); }")], ["diag 1 1:7 E-CTP-ON"]),
    # Checks on a model that is not given add nothing after E-CTP-ON.
    ([_M_A, _ON_R], ["diag 1 1:12 E-CTP-ON", "diag 1 2:12 E-CTP-ON", "diag 1 3:12 E-CTP-ON", "diag 1 4:12 E-CTP-ON"]),
    # An unused declaration.
    ([("M.ctm", b"dtg M1 { events a; state q; init q; }\ndtg M2 { events b; state q; init q; }"),
      ("P.ctp", b"check C on M1 { se(a); }")], []),
    # The names of networks and of unavailable declarations count. A check on an unavailable
    # declaration gets nothing more; on a network its names are not looked up.
    ([("M.ctm", b"network N { events a; clocks ; automaton A { location l; init l; } }\n"
                b"dtg N { events a; state q; init q; }"), ("P.ctp", b"")], []),
    ([("M.ctm", b"network N { events a; clocks ; automaton A { location l; init l; } }"),
      ("P.ctp", b"check C on N { sd(z,z,0,1); }\ncheck D { reaction(z,y,0,1); }")],
     ["diag 1 2:11 E-CTP-CAUSAL"]),
    ([("M.ctm", b"rdtg N { events a; }"),
      ("P.ctp", b"check C on N { sd(z,z,0,1); }\ncheck D { reaction(z,y,0,1); }")], []),
    # A repeated declaration name when `on` is omitted resolves to the earliest declaration.
    ([("f.ctm", b"dtg M { events a; state q; init q; }\ndtg M { events b; state p; init p; }"),
      ("P.ctp", b"check C { sd(a,b,0,1); }")], ["diag 1 1:16 E-CTP-UNKNOWN-NAME"]),
    # A reserved word after `on` never resolves, even to a model of that name.
    ([_M_A, ("P.ctp", b"check C on true { se(a); }")], []),
    ([_T, ("P.ctp", b"check C on true { se(a); }")], []),
    ([_T, ("P.ctp", b"check C on true { sd(a,z,0,1); }")], []),
    # An equal budget pair is still name-checked; a repeated pair is not.
    ([_M_A, ("P.ctp", b"check C on M backend lbl budget (z,z) 1 { se(a); }")],
     ["diag 1 1:34 E-CTP-UNKNOWN-NAME", "diag 1 1:36 E-CTP-UNKNOWN-NAME"]),
    ([_M_A, ("P.ctp", b"check C on M backend lbl budget (a,y) 1 budget (y,a) 2 { se(a); }")],
     ["diag 1 1:36 E-CTP-UNKNOWN-NAME"]),
    # Only the effective options are used across files.
    ([_M_A, ("P.ctp", b"check C on M time integer time dense names identity names raw { se(a); }")],
     ["diag 1 1:38 E-CTP-OPTION"]),
    # An invalid dtg is used through its vocabulary; `true` is a constant, and `fresh` is a reserved
    # word with no diagnostic across files.
    ([("M.ctm", b"dtg M { events a; props p; state q {p}; state q {z}; init q; }"),
      ("P.ctp", b"check C { clauseI(a,a; #a == #a && p && q && Left@0 && true && fresh); }")],
     ["diag 1 1:41 E-CTP-UNKNOWN-NAME", "diag 1 1:46 E-CTP-UNKNOWN-NAME"]),
    # A repeated equal budget pair has its names checked once, at its first occurrence.
    ([_M_A, ("P.ctp", b"check C on M backend lbl budget (z,z) 1 budget (z,z) 2 { se(a); }")],
     ["diag 1 1:34 E-CTP-UNKNOWN-NAME", "diag 1 1:36 E-CTP-UNKNOWN-NAME"]),
]


_NETWORK = ("network N { events a, b; clocks x, y; channels c; automaton A { location l; location m; init l; ", " } }")
_ONE = " automaton A { location l; init l; } }"
_BOUND = "network N { events a; clocks x; automaton A { location l inv "
_BIG = "9" * 1001
# Names of 40 characters, as tuples that are joined to fill in a text.
_LONG = ("n" * 40,)
_OTHER = ("m" * 40,)
_CLOCK_TRUE = ("network N { events a; clocks true; automaton A { location l; init l; edge l -> l guard true; "
               "edge l -> l guard !true; } }")


def _edge(text):
    return _NETWORK[0] + "edge l -> m" + text + _NETWORK[1]


#: Texts of model files with networks, with the place and code (without `E-CTM-`) of each diagnostic.
#: Every declaration is a network; `valid` or `invalid` tells whether the last one is kept.
NETWORK_FILES = [
    # Accepted forms.
    ("network N { events a, b; clocks x; channels c; automaton A { location l0 inv x <= 1; location l1; init l0; "
     "edge l0 -> l1 guard x == 1 sync c! emit {a}; }\nautomaton B { location m0; location m1; init m0; "
     "edge m0 -> m1 sync c? reset x emit {b}; } }", "valid", []),
    ("network N { events a; clocks ;" + _ONE, "valid", []),
    (_edge(" guard x == 007 || !x < 3 && y >= 2 emit {a};"), "valid", []),
    (_edge(" guard (x < 1 || true) && !(y <= 2);"), "valid", []),
    (_edge(" guard true; edge l -> m guard (true); edge l -> m guard !false; edge l -> m guard true && true;"),
     "valid", []),
    (_edge(" guard false;"), "valid", []),
    (_edge(" guard x > 1 sync c ! reset x, y emit {a, b};"), "valid", []),
    ("network network { events events, guard; clocks reset, sync; channels emit; automaton automaton { "
     "location location inv reset <= 3; location init; init location; edge location -> init guard sync < 1 "
     "sync emit! reset reset, sync emit {events}; } }", "valid", []),
    (_edge(" reset x, x emit {a, a}; edge m -> l reset x emit {a};"), "valid", []),
    ("network N { events a; clocks x, y; automaton A { location l inv x <= 3 && x < 5 && y <= 0; init l; } }",
     "valid", []),
    ("network N { events ; clocks ; automaton A { location l; init l; edge l -> l emit {}; } }", "valid", []),
    ("network N { events ; clocks ; channels unused, c; automaton A { location l; init l; edge l -> l sync c!; } "
     "automaton B { location m; init m; edge m -> m sync c!; } "
     "automaton C { location n; init n; edge n -> n sync c!; } }", "valid", []),
    ("network N { events a, b, c; clocks ; automaton A { location l; init l; edge l -> l emit {c}; } "
     "automaton B { location m; init m; edge m -> m emit {a}; } }", "valid", []),
    ("network N { events ; clocks x; automaton A { location l inv x <= " + "9" * 1000 + "; init l; "
     "edge l -> l guard x > 0" + "9" * 999 + "; } }", "valid", []),
    ("network c { events c; clocks c; channels c; automaton c { location l; init l; edge l -> l guard c < 1 sync c! "
     "reset c emit {c}; } }", "valid", []),
    # Outside the grammar.
    ("network { events a; }", "failed", ["1:9 SYNTAX"]),
    ("network N { clocks ; events a; }", "failed", ["1:13 SYNTAX"]),
    ("network N { events a;" + _ONE, "failed", ["1:23 SYNTAX"]),
    ("network N { events a; clocks ; channels ;" + _ONE, "failed", ["1:41 SYNTAX"]),
    ("network N { events a; clocks ; }", "failed", ["1:32 SYNTAX"]),
    ("network N { events a; clocks ; automaton A { init l; } }", "failed", ["1:46 SYNTAX"]),
    ("network N { events a; clocks ; automaton A { location l; } }", "failed", ["1:58 SYNTAX"]),
    ("network N { events a; clocks ; automaton A { location l; init l; location m; } }", "failed", ["1:66 SYNTAX"]),
    ("network N { events a; clocks ; automaton A { location l; edge l -> l; init l; } }", "failed", ["1:58 SYNTAX"]),
    ("network N { events a; clocks ; automaton A { location l init l; } }", "failed", ["1:57 SYNTAX"]),
    (_NETWORK[0] + "edge l -> m;", "failed", ["1:109 SYNTAX"]),
    (_BOUND + "true; init l; } }", "failed", ["1:62 RESERVED", "1:66 SYNTAX"]),
    (_BOUND + "x == 0; init l; } }", "failed", ["1:64 SYNTAX"]),
    (_BOUND + "x <= 1 || x < 2; init l; } }", "failed", ["1:69 SYNTAX"]),
    (_BOUND + "x <= -1; init l; } }", "failed", ["1:67 SYNTAX"]),
    (_BOUND + "(x <= 1); init l; } }", "failed", ["1:62 SYNTAX"]),
    (_edge(" guard x != 1;"), "failed", ["1:117 SYNTAX"]),
    (_edge(" guard x - y < 1;"), "failed", ["1:117 SYNTAX"]),
    (_edge(" guard 3 < x;"), "failed", ["1:115 SYNTAX"]),
    (_edge(" guard true < 3;"), "failed", ["1:120 SYNTAX"]),
    (_edge(" guard x;"), "failed", ["1:116 SYNTAX"]),
    (_edge(" guard ;"), "failed", ["1:115 SYNTAX"]),
    (_edge(" guard (x < 1;"), "failed", ["1:121 SYNTAX"]),
    (_edge(" guard x < 1);"), "failed", ["1:120 SYNTAX"]),
    (_edge(" guard x = 1;"), "failed", ["1:117 SYNTAX"]),
    (_edge(" sync c;"), "failed", ["1:115 SYNTAX"]),
    (_edge(" sync !c;"), "failed", ["1:114 SYNTAX"]),
    (_edge(" emit {c@0};"), "failed", ["1:115 SYNTAX"]),
    (_edge(" emit a;"), "failed", ["1:114 SYNTAX"]),
    (_edge(" emit {a,};"), "failed", ["1:117 SYNTAX"]),
    (_edge(" reset x guard x < 1;"), "failed", ["1:117 SYNTAX"]),
    (_edge(" emit {a} reset x;"), "failed", ["1:118 SYNTAX"]),
    (_edge(" reset ;"), "failed", ["1:115 SYNTAX"]),
    (_edge(" [1,1];"), "failed", ["1:109 SYNTAX"]),
    ("network N { events a, a; clocks x; automaton A { location l inv x <= " + _BIG + "; init l; } }", "failed",
     ["1:70 NUMBER"]),
    (_edge(" guard x < " + _BIG + ";"), "failed", ["1:119 NUMBER"]),
    ("network N { events a, a; clocks true; automaton A { location l; init z; } } x", "failed",
     ["1:33 RESERVED", "1:77 SYNTAX"]),
    # Names declared twice or not at all.
    ("network N { events a, b, a; clocks x, x; channels c, c, c;" + _ONE, "invalid",
     ["1:26 DUP", "1:39 DUP", "1:54 DUP", "1:57 DUP"]),
    ("network N { events a; clocks ; automaton A { location l; location l; init l; } }", "invalid", ["1:67 DUP"]),
    ("network N { events a; clocks ; automaton A { location l; init l; } automaton B { location l; init l; } }",
     "invalid", ["1:91 DUP"]),
    ("network N { events a; clocks ; automaton A { location l; init l; } automaton B { location l; location l; "
     "init l; } }", "invalid", ["1:91 DUP", "1:103 DUP"]),
    ("network N { events a; clocks ; automaton A { location a; location a; init a; } }", "invalid",
     ["1:55 EVENT-LOC", "1:67 EVENT-LOC"]),
    ("network N { events a; clocks x; channels c; automaton A { location l inv z <= 1 && z < 2; init k; edge l -> n "
     "guard z < 1 || x < 1 && !z > 3 sync d! reset z, x, z emit {e, a, e}; edge n -> l; } }", "invalid",
     ["1:%d UNDECLARED" % column for column in (74, 84, 96, 109, 117, 136, 147, 156, 162, 170, 176, 185)]),
    ("network N { events a; clocks ; automaton A { location l; init l; } automaton B { location m; init l; "
     "edge m -> l; } }", "invalid", ["1:99 UNDECLARED", "1:112 UNDECLARED"]),
    ("network N { events a; clocks ; automaton A { location l; init l; } automaton A { location l; init l; } }",
     "invalid", ["1:78 DUP", "1:91 DUP"]),
    ("network N { events a, a; clocks true; automaton A { location l; init z; } }", "invalid",
     ["1:23 DUP", "1:33 RESERVED", "1:70 UNDECLARED"]),
    (_edge(" guard x < 3 && z < 4 && (true || z == 1);"), "invalid", ["1:124 UNDECLARED", "1:142 UNDECLARED"]),
    ("network N { events a; clocks ; automaton A { location a; init a; } automaton B { location a; init a; } }",
     "invalid", ["1:55 EVENT-LOC", "1:91 EVENT-LOC"]),
    ("network N { events a,\na,\na; clocks ;\nautomaton A { location l;\nlocation l; init l; }\n"
     "automaton B { location l;\nlocation l;\nlocation l; init l; }\nautomaton C { location l;\n"
     "location l; init l; } }\n", "invalid",
     ["2:1 DUP", "3:1 DUP", "5:10 DUP", "6:24 DUP", "7:10 DUP", "8:10 DUP", "9:24 DUP", "10:10 DUP"]),
    ("network N { events a; clocks ; automaton A { location l; init l; }\nautomaton B { location l; init l; } }",
     "invalid", ["2:24 DUP"]),
    # Names longer than a message shows.
    ("network %s { events %s, %s; clocks ; automaton A { location %s; init z; edge %s -> %s sync %s?; } }"
     % (_LONG * 4 + _OTHER * 3), "invalid",
     ["1:101 DUP", "1:175 EVENT-LOC", "1:222 UNDECLARED", "1:230 UNDECLARED", "1:274 UNDECLARED", "1:320 UNDECLARED"]),
    ("network %s { events e; clocks ; automaton %s { location %s; location %s; init %s; } "
     "automaton %s { location %s; init %s; } }" % (_LONG * 5 + _OTHER + _LONG * 2), "invalid",
     ["1:184 DUP", "1:337 DUP"]),
    # Reserved words: declared, they count as declared.
    (_CLOCK_TRUE, "valid", ["1:30 RESERVED"]),
    ("network N { events true, true; clocks ; automaton A { location l; init l; edge l -> l emit {true}; } }",
     "valid", ["1:20 RESERVED", "1:26 RESERVED", "1:93 RESERVED"]),
    ("network N { events a; clocks fresh; automaton A { location l inv fresh <= 1; init l; edge l -> l "
     "guard fresh < 1 reset fresh; } }", "valid",
     ["1:30 RESERVED", "1:66 RESERVED", "1:104 RESERVED", "1:120 RESERVED"]),
    ("network true { events a; clocks ;" + _ONE, "valid", ["1:9 RESERVED"]),
    ("network N { events a; clocks x, y; automaton A { location true inv x <= 1; location true inv y <= 2; "
     "init true; } }", "valid", ["1:59 RESERVED", "1:85 RESERVED", "1:107 RESERVED"]),
    ("network N { events a; clocks ; automaton A { location true; init true; } automaton B { location true; "
     "init true; } }", "invalid", ["1:55 RESERVED", "1:66 RESERVED", "1:97 RESERVED", "1:108 RESERVED"]),
    ("network N { events true; clocks ; automaton true { location true; init l; } }", "invalid",
     ["1:20 RESERVED", "1:45 RESERVED", "1:61 RESERVED", "1:72 UNDECLARED"]),
    ("network N { events true; clocks ; automaton A { location true; init true; } }", "invalid",
     ["1:20 RESERVED", "1:58 RESERVED", "1:69 RESERVED"]),
    ("network N { events a; clocks ; automaton true { location l; init l; } automaton true { location m; init m; } }",
     "invalid", ["1:42 RESERVED", "1:81 RESERVED"]),
    (_edge(" guard fresh < 3;"), "invalid", ["1:115 RESERVED"]),
    (_NETWORK[0] + "edge l -> true sync fresh! reset z emit {true, z};" + _NETWORK[1], "invalid",
     ["1:107 RESERVED", "1:117 RESERVED", "1:130 UNDECLARED", "1:138 RESERVED", "1:144 UNDECLARED"]),
    # Several declarations.
    ("dtg N { events a; state q; init q; }\nnetwork M { events a, a; clocks ;" + _ONE + "\nnetwork N { events a; "
     "clocks ;" + _ONE, "invalid", ["2:23 DUP", "3:9 NAME-DUP"]),
]

_VALID_NETWORK = "network N { events a; clocks ;" + _ONE
_INVALID_NETWORK = "network N { events a, b, a; clocks x, x; channels c, c, c;" + _ONE
_CHECKS = (("check C on N { sd(p,q,0,1); }", []), ("check C on N time dense { sd(p,q,0,1); }", []),
           ("check C on N { ec(a,b); }", ["diag 1 1:16 E-CTP-CAUSAL"]),
           ("check C on N names identity { sd(a,b,0,1); }", ["diag 1 1:14 E-CTP-OPTION"]),
           ("check C { sd(a,b,0,1); }", []))
_DTG = "dtg %s { events a; state q; init q; }"

#: Groups of files with networks, and their diagnostics across files.
NETWORK_GROUPS = [([("M.ctm", model.encode()), ("P.ctp", text.encode())], expected)
                  for model in (_VALID_NETWORK, _INVALID_NETWORK) for text, expected in _CHECKS] + [
    ([("f.ctm", _VALID_NETWORK.encode()), ("g.ctm", (_DTG % "N").encode()), ("P.ctp", b"")],
     ["diag 1 1:5 E-CTM-NAME-DUP"]),
    ([("f.ctm", (_DTG % "N").encode()), ("g.ctm", _VALID_NETWORK.encode()), ("P.ctp", b"")],
     ["diag 1 1:9 E-CTM-NAME-DUP"]),
    ([("f.ctm", _VALID_NETWORK.encode()), ("g.ctm", (_DTG % "M").encode()), ("P.ctp", b"check C { sd(a,b,0,1); }")],
     ["diag 2 1:7 E-CTP-ON"]),
]


class ReferenceTest(unittest.TestCase):
    """The reader in diff/ on cases worked out by hand from the lexical rules, the grammar and the
    static checks."""

    def test_reserved_words_in_a_dtg_mark_each_use_and_do_not_cascade(self):
        # A reserved word declared again is skipped without a diagnostic of its own, so the declaration
        # stays a dtg; a reserved word used but not declared makes it invalid without one.
        self.assertEqual(input_reader.dump(FIXTURES[0][1], "CTM"), [
            "file parsed", "diag 1:25 E-CTM-RESERVED", "diag 1:37 E-CTM-RESERVED", "diag 1:48 E-CTM-RESERVED",
            "dtg M", "events a", "props", "state true {}", "init true"])
        self.assertEqual(input_reader.dump(FIXTURES[1][1], "CTM"), [
            "file parsed", "diag 1:25 E-CTM-RESERVED", "dtg M", "events a", "props true", "state q {}", "init q"])
        self.assertEqual(input_reader.dump(b"dtg M { events a; state q; init true; }", "CTM"),
                         ["file parsed", "diag 1:33 E-CTM-RESERVED", "invalid M"])

    def test_the_label_of_a_repeated_state_is_checked(self):
        self.assertEqual(input_reader.dump(FIXTURES[49][1], "CTM"), [
            "file parsed", "diag 1:34 E-CTM-DUP", "diag 1:37 E-CTM-UNDECLARED", "invalid M"])
        self.assertEqual(input_reader.dump(FIXTURES[50][1], "CTM"), [
            "file parsed", "diag 1:25 E-CTM-RESERVED", "diag 1:37 E-CTM-RESERVED", "diag 1:43 E-CTM-UNDECLARED",
            "diag 1:52 E-CTM-RESERVED", "invalid M"])

    def test_a_reserved_word_after_on_is_reported(self):
        self.assertEqual(input_reader.dump(FIXTURES[51][1], "CTP"), [
            "file parsed", "diag 1:12 E-CTP-RESERVED", "check C on true", "formula se(a)"])
        self.assertEqual(input_reader.dump(FIXTURES[52][1], "CTM"), [
            "file parsed", "diag 1:5 E-CTM-RESERVED", "dtg true", "events a", "props", "state q {}", "init q"])

    def test_a_late_syntax_error_ends_the_file_at_its_position(self):
        self.assertEqual(input_reader.dump(FIXTURES[15][1], "CTM"), ["file failed", "diag 2:17 E-CTM-SYNTAX"])
        self.assertEqual(input_reader.dump(FIXTURES[23][1], "CTP"), ["file failed", "diag 1:28 E-CTP-SYNTAX"])
        # The reserved words found before the ending error stay; the per-file static checks do not run.
        self.assertEqual(input_reader.dump(b"check C on M { sd(true,a,3,2) && sd(a,a,0,1) }", "CTP"),
                         ["file failed", "diag 1:19 E-CTP-RESERVED", "diag 1:46 E-CTP-SYNTAX"])

    def test_bad_bytes_end_the_file_at_their_first_byte_in_code_points(self):
        self.assertEqual(input_reader.dump("// é\n€ \xff".encode("utf-8").replace(b"\xc3\xbf", b"\xff"), "CTM"),
                         ["file failed", "diag 2:1 E-CTM-SYNTAX"])
        self.assertEqual(input_reader.dump(b"// \xc3\xa9\xff", "CTP"), ["file failed", "diag 1:5 E-CTP-ENCODING"])
        self.assertEqual(input_reader.dump(b"\xef\xbb\xbfcheck\xff", "CTP"), ["file failed", "diag 1:6 E-CTP-ENCODING"])
        # A token that ends at a bad byte is complete, so an error in it or at it comes first.
        self.assertEqual(input_reader.dump(b"check C o\x80n M { se(a); }", "CTP"),
                         ["file failed", "diag 1:9 E-CTP-SYNTAX"])

    def test_line_ends_and_the_end_of_the_file(self):
        self.assertEqual(input_reader.dump(b"\r\n\r\n\rcheck", "CTP"), ["file failed", "diag 4:6 E-CTP-SYNTAX"])
        self.assertEqual(input_reader.dump(b"check C {\n", "CTP"), ["file failed", "diag 2:1 E-CTP-SYNTAX"])
        self.assertEqual(input_reader.dump(b"", "CTP"), ["file parsed"])

    def test_the_tree_keeps_the_written_structure(self):
        self.assertEqual(input_reader.dump(FIXTURES[20][1], "CTP"), [
            "file parsed", "check C",
            "formula (and (and rank(g e f [0,0]) ranks([nn(e f [0,1])])) (not card(g e)))"])

    def test_a_valid_dtg_is_dumped_with_sorted_labels_and_edges_by_source(self):
        text = b"dtg M { events a, b; props p; state q {p, a}; state r; edge r -> q [0,1]; edge q -> r [007, inf); init q; }"
        self.assertEqual(input_reader.dump(text, "CTM"), [
            "file parsed", "dtg M", "events a b", "props p", "state q {a p}", "state r {}", "edge q r 7 inf",
            "edge r q 0 1", "init q"])

    def test_unavailable_declarations_are_listed_at_their_keyword(self):
        self.assertEqual(input_reader.dump(FIXTURES[6][1], "CTM"), [
            "file parsed", "diag 1:1 E-FEATURE-UNAVAILABLE", "unavailable rdtg N", "dtg D", "events a", "props",
            "state q {}", "init q"])
        self.assertEqual(input_reader.dump(FIXTURES[8][1], "CTM"), [
            "file failed", "diag 1:1 E-FEATURE-UNAVAILABLE", "diag 1:23 E-CTM-SYNTAX"])

    def test_numbers_up_to_the_limit_are_compared(self):
        self.assertEqual(input_reader.dump(FIXTURES[47][1], "CTP")[:2], ["file parsed", "check C"])
        text = b"check C { sd(a,b," + b"9" * 1000 + b",0" + b"9" * 999 + b"); }"
        self.assertEqual(input_reader.dump(text, "CTP")[:2], ["file parsed", "diag 1:18 W-CTP-EMPTY-INTERVAL"])

    def test_the_static_checks_of_one_file(self):
        for name, data, expected in NOTE_FILES:
            with self.subTest(data=data):
                self.assertEqual(input_reader.dump(data, "CTM" if name.endswith(".ctm") else "CTP"), expected)

    def test_the_static_checks_across_files(self):
        for files, expected in GROUPS:
            with self.subTest(files=files):
                self.assertEqual(input_reader.group_dump(files), expected)

    def test_per_file_results_of_a_group_that_is_skipped(self):
        self.assertEqual(input_reader.dump(_M1[1], "CTM"), ["file failed", "diag 4:3 E-CTM-SYNTAX"])
        self.assertEqual(input_reader.dump(_M2[1], "CTM"), [
            "file parsed", "diag 4:17 E-CTM-INTERVAL", "diag 5:14 E-CTM-UNDECLARED", "invalid B"])
        self.assertEqual(input_reader.dump(GROUPS[0][0][2][1], "CTP")[:2],
                         ["file parsed", "diag 1:21 E-CTP-MEMBER-EVENTS"])

    def test_deep_nesting_needs_no_recursion(self):
        depth = 100000
        check = b"check C { " + b"!(" * depth + b"order(a,b)" + b")" * depth + b"; }"
        self.assertEqual(input_reader.dump(check, "CTP"), [
            "file parsed", "check C", "formula " + "(not " * depth + "order(a b)" + ")" * depth])
        clause = b"check C { clauseI(a,b; " + b"!(" * depth + b"p" + b")" * depth + b"); }"
        self.assertEqual(input_reader.dump(clause, "CTP"), [
            "file parsed", "check C", "formula clauseI(a b " + "(not " * depth + "p" + ")" * depth + ")"])
        parentheses = b"check C { " + b"(" * depth + b"se(a) && se(b)" + b")" * depth + b" || se(c); }"
        self.assertEqual(input_reader.dump(parentheses, "CTP"), [
            "file parsed", "check C", "formula (or (and se(a) se(b)) se(c))"])
        unclosed = b"check C { " + b"!(" * depth + b"se(a); }"
        self.assertEqual(input_reader.dump(unclosed, "CTP"),
                         ["file failed", "diag 1:%d E-CTP-SYNTAX" % (2 * depth + 16)])

    def test_random_inputs_reach_every_rule(self):
        codes = set()
        for seed in SEEDS:
            model = input_reader.dump(random_inputs.ctm(seed), "CTM")
            for line in model + input_reader.dump(random_inputs.ctp(seed), "CTP"):
                if line.startswith("diag "):
                    codes.add(line.split()[-1])
        self.assertLessEqual({"E-CTM-NUMBER", "E-CTP-NUMBER"}, codes)
        self.assertLessEqual({
            "E-CTM-ENCODING", "E-CTM-SYNTAX", "E-CTM-RESERVED", "E-FEATURE-UNAVAILABLE", "E-CTM-INTERVAL",
            "E-CTM-EVENT-PROP", "E-CTM-DUP", "E-CTM-UNDECLARED", "E-CTM-NAME-DUP", "E-CTP-ENCODING", "E-CTP-SYNTAX",
            "E-CTP-RESERVED", "E-CTP-CHECK-DUP", "E-CTP-CLAUSE", "E-CTP-ATOM", "E-CTP-MEMBER-EVENTS", "E-CTP-REPEAT",
            "E-CTP-ARBITRARY", "E-CTP-BURST", "W-CTP-EMPTY-INTERVAL", "E-CTP-OPTION-CONTEXT", "E-CTP-OPTION"}, codes)
        outcomes = set()
        for seed in GROUP_SEEDS:
            files = random_inputs.group(seed)
            self.assertTrue(files[-1][0].endswith(".ctp"))
            self.assertTrue(all(name.endswith(".ctm") for name, _ in files[:-1]))
            outcomes.update(line.split()[-1] for line in input_reader.group_dump(files))
        self.assertLessEqual({"skipped", "E-CTM-NAME-DUP", "E-CTP-ON", "E-CTP-UNKNOWN-NAME", "E-CTP-NOT-EVENT",
                              "E-CTP-DENSE", "E-CTP-CAUSAL", "E-CTP-OPTION"}, outcomes)

    def test_the_networks_of_model_files(self):
        for text, outcome, expected in NETWORK_FILES:
            with self.subTest(text=text[:200]):
                reading = input_reader.read(text.encode("ascii"), "CTM")
                self.assertEqual(["%d:%d %s" % (line, column, code[len("E-CTM-"):])
                                  for line, column, code in sorted(reading.diagnostics)], expected)
                self.assertEqual("failed" if not reading.parsed else "valid" if reading.items[-1].valid
                                 else "invalid", outcome)

    def test_an_accepted_network_is_dumped_whole(self):
        lines = input_reader.dump(NETWORK_FILES[2][0].encode("ascii"), "CTM")
        self.assertEqual(lines, [
            "file parsed", "network N", "locations named", "component A", "clocks x y", "channels", "events a", "props",
            "location l {} []", "location m {} []", "initial l", "edge l or(x=7,and(not(x<3),y>=2)) {a} - {} m",
            "clocks x y", "channels c", "events a b", "props", "map 0 clocks 0 1", "map 0 channels", "map 0 events 0",
            "map 0 props"])

    def test_a_guard_names_the_constant_true_also_beside_a_clock_of_that_name(self):
        self.assertEqual(input_reader.dump(_CLOCK_TRUE.encode("ascii"), "CTM"), [
            "file parsed", "diag 1:30 E-CTM-RESERVED", "network N", "locations named", "component A", "clocks",
            "channels", "events", "props", "location l {} []", "initial l", "edge l - {} - {} l",
            "edge l not(true) {} - {} l", "clocks true", "channels", "events a", "props", "map 0 clocks",
            "map 0 channels", "map 0 events", "map 0 props"])

    def test_checks_on_networks_across_files(self):
        for files, expected in NETWORK_GROUPS:
            with self.subTest(files=files):
                self.assertEqual(input_reader.group_dump(files), expected)

    def test_random_networks_reach_every_rule_and_form(self):
        files = [random_inputs.ctm(seed) for seed in SEEDS]
        files += [data for seed in GROUP_SEEDS for name, data in random_inputs.group(seed) if name.endswith(".ctm")]
        met = set()
        counts = dict.fromkeys(("valid", "handshake", "shared clock", "other numbers", "extra name"), 0)
        guards = []
        dumped = []
        for data in files:
            reading = input_reader.read(data, "CTM")
            if reading.ended_network:
                met.add(reading.ended_network + " in a network")
            networks = [item for item in reading.items if item.kind == "network"]
            for network in networks:
                met |= network.met
            valid = [network for network in networks if network.valid]
            if valid and len(networks) == len(reading.items):
                guards += re.findall(r"\bguard\b([^;]*)", data.decode("utf-8"))
            for network in valid:
                counts["valid"] += 1
                lines = network.lines()
                dumped += lines
                signs = {}
                for index, automaton in enumerate(network.automata):
                    for edge in automaton.edges:
                        if edge.channel:
                            signs.setdefault(edge.channel.text, set()).add((index, edge.sign))
                counts["handshake"] += any((other, "?") in uses for uses in signs.values() for index, sign in uses
                                           if sign == "!" for other in range(len(network.automata)) if other != index)
                clocks = [{token.text for token in automaton.clock_uses()} for automaton in network.automata]
                counts["shared clock"] += any(a & b for i, a in enumerate(clocks) for b in clocks[:i])
                numbers = [line.split()[3:] for line in lines if line.startswith("map ")]
                counts["other numbers"] += any(row != [str(i) for i in range(len(row))] for row in numbers)
                used = [set(), set(), set()]
                for automaton in network.automata:
                    used[0].update(token.text for token in automaton.clock_uses())
                    used[1].update(edge.channel.text for edge in automaton.edges if edge.channel)
                    used[2].update(token.text for edge in automaton.edges for token in edge.emissions)
                declared = (network.clocks, network.channels, network.events)
                counts["extra name"] += any({token.text for token in names} - use for names, use in zip(declared, used))
        self.assertEqual(set(), {
            "E-CTM-ENCODING in a network", "E-CTM-SYNTAX in a network", "E-CTM-NUMBER in a network",
            "E-CTM-NAME-DUP network", "E-CTM-DUP event", "E-CTM-DUP clock", "E-CTM-DUP channel", "E-CTM-DUP automaton",
            "E-CTM-DUP location in one automaton", "E-CTM-DUP location in two automata",
            "E-CTM-EVENT-LOC location as event", "E-CTM-UNDECLARED clock", "E-CTM-UNDECLARED channel",
            "E-CTM-UNDECLARED event", "E-CTM-UNDECLARED location",
            "reserved event declared", "reserved clock declared", "reserved channel declared",
            "reserved automaton declared", "reserved location declared", "reserved network declared",
            "reserved event repeated", "reserved clock repeated", "reserved channel repeated",
            "reserved location repeated", "reserved location in two automata", "reserved location as event",
            "reserved automaton", "reserved clock", "reserved channel", "reserved event", "reserved location",
            "event as location of two automata", "location in three automata"} - met)
        for what, least in (("valid", 100), ("handshake", 20), ("shared clock", 20), ("other numbers", 20),
                            ("extra name", 20)):
            self.assertGreaterEqual(counts[what], least, what)
        self.assertTrue(any(re.search(r"!\s*\(", guard) for guard in guards))
        self.assertTrue(any("&&" in guard and "||" in guard and "(" not in guard for guard in guards))
        text = "\n".join(line for line in dumped if line.startswith("edge "))
        for sign in ("<", "<=", "=", ">=", ">"):
            self.assertRegex(text, r"\w%s\d" % sign)
        text = "\n".join(line for line in dumped if line.startswith("location "))
        self.assertRegex(text, r"\w<\d")
        self.assertRegex(text, r"\w<=\d")

    def test_the_generator_repeats_a_name_on_a_later_valid_dtg(self):
        # The choices that make the model generator write two declarations, the second one named
        # like the first and given the valid body of a repeated name. The first declaration is fixed,
        # so that the whole file is known.
        script = Scripted([("randint", 2), ("random", 0.5), ("random", 0.05), ("choice", "M0"), ("random", 0.1)])
        first = ["dtg", "M0", "{", "events", "b", ";", "state", "r", ";", "init", "r", ";", "}"]
        original = random_inputs._declaration
        random_inputs._declaration = lambda rng, name: list(first) if name == "M0" else self.fail(name)
        try:
            tokens = random_inputs.ctm_tokens(script)
        finally:
            random_inputs._declaration = original
        self.assertEqual([], script.left)
        later = ["dtg", "M0", "{", "events", "a", ";", "state", "q", ";", "init", "q", ";", "}"]
        self.assertEqual(first + later, tokens)
        text = " ".join(tokens)
        self.assertEqual("dtg M0 { events b ; state r ; init r ; } dtg M0 { events a ; state q ; init q ; }", text)
        # The later name is at column 46; only the later declaration is invalid, for its name alone.
        self.assertEqual(["file parsed", "diag 1:46 E-CTM-NAME-DUP", "dtg M0", "events b", "props", "state r {}",
                          "init r", "invalid M0"], input_reader.dump(text.encode("ascii"), "CTM"))
        # The same later body under a new name is a valid dtg: the name is the only fault.
        self.assertEqual(["file parsed", "dtg M1", "events a", "props", "state q {}", "init q"],
                         input_reader.dump(" ".join(["dtg", "M1"] + later[2:]).encode("ascii"), "CTM"))


class Scripted:
    """A source of choices that gives the listed answers in order, each to the named method, and
    fails on any other call; a choice must be one of the offered items."""

    def __init__(self, answers):
        self.left = list(answers)

    def _next(self, method):
        if not self.left or self.left[0][0] != method:
            raise AssertionError("unexpected call of %s; left: %s" % (method, self.left))
        return self.left.pop(0)[1]

    def randint(self, low, high):
        value = self._next("randint")
        assert low <= value <= high, (low, high, value)
        return value

    def random(self):
        return self._next("random")

    def choice(self, items):
        value = self._next("choice")
        assert value in items, (items, value)
        return value


@unittest.skipUnless(testkit.available(), "needs the Java adapter, which diffTest provides")
class DifferentialTest(unittest.TestCase):
    """The Java readers and the reader in diff/ give the same dumps."""

    @staticmethod
    def _write(directory, cases):
        paths = []
        for index, (name, data) in enumerate(cases):
            path = os.path.join(directory, "%d-%s" % (index, name))
            with open(path, "wb") as file:
                file.write(data)
            paths.append(path)
        return paths

    @staticmethod
    def _frames(lines):
        """The adapter's output split at its `end` lines."""
        frames = []
        current = []
        for line in lines:
            if line == "end":
                frames.append(current)
                current = []
            else:
                current.append(line)
        return frames

    def compare(self, cases):
        with tempfile.TemporaryDirectory() as directory:
            paths = self._write(directory, cases)
            lines = testkit.run("readers", "".join(path + "\n" for path in paths))
        dumps = self._frames(lines)
        self.assertEqual(len(dumps), len(cases))
        for (name, data), java in zip(cases, dumps):
            expected = input_reader.dump(data, "CTM" if name.endswith(".ctm") else "CTP")
            self.assertEqual(java, expected, "for %r" % data[:400])

    def compare_groups(self, groups):
        with tempfile.TemporaryDirectory() as directory:
            text = []
            for index, files in enumerate(groups):
                folder = os.path.join(directory, str(index))
                os.mkdir(folder)
                text.append("\t".join(self._write(folder, files)) + "\n")
            lines = testkit.run("groups", "".join(text))
        dumps = self._frames(lines)
        self.assertEqual(len(dumps), len(groups))
        for files, java in zip(groups, dumps):
            self.assertEqual(java, input_reader.group_dump(files),
                             "for %r" % [(name, data[:200]) for name, data in files])

    def test_fixtures(self):
        self.compare(FIXTURES)

    def test_files_of_the_static_checks(self):
        self.compare([(name, data) for name, data, _ in NOTE_FILES])

    def test_the_examples_of_the_documentation(self):
        page = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "docs", "MODEL-FILES.md")
        with open(page, encoding="utf-8") as source:
            blocks = source.read().split("```\n")
        graph, network = blocks[1].encode("utf-8"), blocks[3].encode("utf-8")
        self.assertEqual(input_reader.dump(graph, "CTM"), [
            "file parsed", "dtg Door", "events open close", "props lit", "state shut {}", "state opened {lit open}",
            "state closing {close}", "edge shut opened 1 inf", "edge opened closing 2 5", "edge closing shut 0 0",
            "init shut"])
        lines = input_reader.dump(network, "CTM")
        self.assertEqual(lines[:2], ["file parsed", "network Crossing"])
        self.assertIn("edge Moving and(y>0,not(y=3)) {down} - {} Up", lines)
        self.assertIn("edge Up - {} close? {y} Moving", lines)
        self.compare([("M.ctm", graph), ("M.ctm", network)])

    def test_networks(self):
        self.compare([("M.ctm", text.encode("ascii")) for text, _, _ in NETWORK_FILES])
        self.compare_groups([files for files, _ in NETWORK_GROUPS])

    def test_random_model_files(self):
        self.compare([("M.ctm", random_inputs.ctm(seed)) for seed in SEEDS])

    def test_random_property_files(self):
        self.compare([("P.ctp", random_inputs.ctp(seed)) for seed in SEEDS])

    def test_fixed_groups(self):
        self.compare_groups([files for files, _ in GROUPS])

    def test_random_groups(self):
        self.compare_groups([random_inputs.group(seed) for seed in GROUP_SEEDS])

    def test_files_of_random_groups(self):
        self.compare([file for seed in GROUP_SEEDS for file in random_inputs.group(seed)])


if __name__ == "__main__":
    unittest.main()
