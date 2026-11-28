package com.orderdesk.eval;

import com.orderdesk.ai.OllamaClient;
import com.orderdesk.call.OrderAgent;
import com.orderdesk.config.AppSettings;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;

/**
 * The scripted calls with a real language model as the fallback. Needs Ollama, so it runs only when asked:
 * mvn test -DskipFrontend -Dtest=CallModelEvalTest -Deval.model=qwen2.5:14b
 */
class CallModelEvalTest {
    @Test
    void withModel() {
        String model = System.getProperty("eval.model");
        Assumptions.assumeTrue(model != null && !model.isBlank(), "Set -Deval.model to run");
        AppSettings.Ollama cfg = new AppSettings.Ollama();
        OrderAgent agent = new OrderAgent(new OllamaClient());
        new OllamaClient().warm(cfg, model);
        CallEval.Report r = CallEval.run(CallEval.cases(), model, (shop, conv) -> (c, said) -> {
            try {
                return Optional.of(agent.understand(cfg, model, shop.lexicon(), c.cart, c.lastSaid, said, Duration.ofSeconds(30)));
            } catch (OllamaClient.Failure e) {
                System.out.println("model failed: " + e.getMessage());
                return Optional.empty();
            }
        });
        r.results().forEach(x -> {
            System.out.println((x.passed() ? "ok     " : "FAILED ") + x.id() + (x.modelTurns() > 0 ? "  (model " + x.modelTurns() + "x, " + x.maxModelMillis() + " ms max)" : "")
                    + (x.passed() ? "" : " " + x.problems()));
            if (!x.passed()) {
                x.transcript().forEach(t -> System.out.println("     caller: " + t.caller() + "\n     assistant: " + t.assistant() + "   " + t.trace()));
            }
        });
        var s = r.summary();
        System.out.printf("%s: %d/%d passed, exact cart %.0f%%, line F1 %.2f, model on %d of %d turns, avg %d ms, max %d ms%n",
                model, s.passed(), s.cases(), 100 * s.exactCart(), s.lineF1(), s.modelTurns(), s.turns(), s.avgModelMillis(), s.maxModelMillis());
    }
}
