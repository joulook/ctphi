check without { clauseR(e, f; trigger e; skip false; left !p; within [0, inf); target true); }
check any { clauseR(e, f; trigger e; skip false; left true; within [0, inf); target true); }
check fewer { clauseR(e, f; trigger e; skip false; left #f < $x; within [0, inf); target true); }
check more { clauseR(e, f; trigger e; skip false; left #f >= $x; within [0, inf); target true); }
