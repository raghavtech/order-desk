package com.orderdesk.eval;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The scripted calls with the parser alone, so a change that breaks understanding fails the build. */
class CallEvalTest {
    @Test
    void parserAlone() {
        CallEval.Report r = report("English", CallEval.CASES);
        assertThat(r.summary().cases()).isEqualTo(39);
        assertThat(r.summary().exactCart()).isGreaterThanOrEqualTo(0.9);
    }

    @Test
    void telugu() {
        CallEval.Report r = report("Telugu", CallEval.CASES_TE);
        assertThat(r.summary().exactCart()).isGreaterThanOrEqualTo(0.9);
    }

    @Test
    void tamil() {
        CallEval.Report r = report("Tamil", CallEval.CASES_TA);
        assertThat(r.summary().exactCart()).isGreaterThanOrEqualTo(0.9);
    }

    private static CallEval.Report report(String language, String cases) {
        CallEval.Report r = CallEval.run(CallEval.cases(cases), null, null);
        r.results().stream().filter(x -> !x.passed()).forEach(x -> {
            System.out.println("FAILED " + x.id() + ": " + x.problems());
            x.transcript().forEach(t -> System.out.println("   caller: " + t.caller() + "\n   assistant: " + t.assistant() + "   " + t.trace()));
        });
        System.out.printf("Parser alone, %s: %d/%d passed, exact cart %.0f%%, line F1 %.2f%n", language, r.summary().passed(),
                r.summary().cases(), 100 * r.summary().exactCart(), r.summary().lineF1());
        return r;
    }
}
