# Kronos component models

Timed-automaton models in the `.tg` format of the Kronos tool, used as test inputs for the reader of
ctphi. Each directory is one model; each `.tg` file in it is one component. The directory and file
names are the original ones, except for `ECU`, whose three files are parts of one original document;
some models occur more than once. The text of the files is kept unchanged, including spaces at line
ends. They are contributed by their author, who is the owner of this project, under the licence of
this repository (Apache License 2.0).

`expected.txt` lists what the readers must report for them. `composed.txt` lists the
size of the composed graph of each model; the sizes were computed by the reference implementation in
`oracles/`, not by ctphi. The files are inputs for tests, not examples of correct designs, and nothing
is claimed here about their behaviour.
