package com.orderdesk.web;

import com.orderdesk.ai.OllamaClient;
import com.orderdesk.auth.CurrentUser;
import com.orderdesk.call.OrderAgent;
import com.orderdesk.config.AppSettings;
import com.orderdesk.config.SettingsService;
import com.orderdesk.eval.CallEval;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs the phone assistant's scripted calls on demand, with or without the language model, and keeps the last few
 * reports for comparison. Owner only.
 */
@RestController
public class EvalController {
    private final SettingsService settings;
    private final List<CallEval.Report> reports = Collections.synchronizedList(new ArrayList<>());
    private final AtomicBoolean running = new AtomicBoolean();

    public EvalController(SettingsService settings) {
        this.settings = settings;
    }

    public record Run(String model) {}

    @PostMapping("/api/eval/runs")
    public Map<String, Object> run(@RequestBody(required = false) Run req) {
        if (!running.compareAndSet(false, true)) {
            throw new IllegalArgumentException("An evaluation is already running.");
        }
        AppSettings.Ollama cfg = settings.get(CurrentUser.get().locationId()).ollama;
        String model = req == null || req.model() == null || req.model().isBlank() ? null : req.model().trim();
        Thread t = new Thread(() -> {
            try {
                OrderAgent agent = new OrderAgent(new OllamaClient());
                if (model != null) {
                    new OllamaClient().warm(cfg, model);
                }
                CallEval.Report r = CallEval.run(CallEval.cases(), model, (shop, conv) -> (c, said) -> {
                    try {
                        return Optional.of(agent.understand(cfg, model, shop.lexicon(), c.cart, c.lastSaid, said, Duration.ofSeconds(30)));
                    } catch (OllamaClient.Failure e) {
                        return Optional.empty();
                    }
                });
                reports.add(0, r);
                while (reports.size() > 10) {
                    reports.remove(reports.size() - 1);
                }
            } finally {
                running.set(false);
            }
        }, "eval");
        t.setDaemon(true);
        t.start();
        return Map.of("started", true, "cases", CallEval.cases().size());
    }

    @GetMapping("/api/eval/runs")
    public Map<String, Object> runs() {
        return Map.of("running", running.get(), "reports", List.copyOf(reports));
    }
}
