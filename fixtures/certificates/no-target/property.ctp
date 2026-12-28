check c1 { clauseR(e, f; trigger e; skip false; left true; within [0, inf); target true); }
check atf { clauseR(e, f; trigger f; skip false; left true; within [0, inf); target true); }
check skipped { clauseR(e, f; trigger e; skip true; left true; within [0, inf); target true); }
