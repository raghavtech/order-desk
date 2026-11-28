package com.orderdesk.web;

import com.orderdesk.auth.CurrentUser;
import com.orderdesk.config.SettingsService;
import com.orderdesk.db.Audit;
import com.orderdesk.system.OllamaStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Server health and the audit log, for the owner. */
@RestController
public class SystemController {
    private final SettingsService settings;
    private final Audit audit;

    public SystemController(SettingsService settings, Audit audit) {
        this.settings = settings;
        this.audit = audit;
    }

    @GetMapping("/api/system")
    public Map<String, Object> system() {
        var cfg = settings.get(CurrentUser.get().locationId());
        var ollama = OllamaStatus.check(cfg.ollama.baseUrl);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", SystemController.class.getPackage().getImplementationVersion());
        out.put("java", System.getProperty("java.version"));
        out.put("dataDir", settings.dataDir().toString());
        out.put("ollama", ollama);
        out.put("missingModels", List.of(cfg.ollama.chatModel, cfg.ollama.embeddingModel).stream()
                .filter(m -> ollama.reachable() && ollama.models().stream().noneMatch(n -> n.equals(m) || n.equals(m + ":latest")))
                .toList());
        return out;
    }

    @GetMapping("/api/audit")
    public List<Audit.Event> audit(@RequestParam(defaultValue = "100") int limit) {
        return audit.recent(CurrentUser.get().locationId(), Math.max(1, Math.min(limit, 500)));
    }
}
