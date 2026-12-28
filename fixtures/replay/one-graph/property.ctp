check within5 { sd(a, b, 0, 5); }
check within7 on waiting { sd(a, b, 0, 7); }
check balance { clauseI(a, b; #a <= #b); }
check both { sd(a, b, 0, 5) && sd(a, b, 0, 7); }
check obligation { oblig(a -> b, [0, 5]); }
check labelled backend lbl { sd(a, b, 0, 5); }
check uncertified { sd(a, b, 0, 6); }
