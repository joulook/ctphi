check later { clauseR(e, f; trigger p; skip false; left true; within [1, 1]; target true); }
check now { clauseR(e, f; trigger p; skip false; left true; within [0, 1]; target true); }
check open { clauseS(e, f; trigger f; skip false; within [0, 1)); }
check closed { clauseS(e, f; trigger f; skip false; within [0, 0]); }
