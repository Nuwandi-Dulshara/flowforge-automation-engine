package com.flowforge.platform;

import com.flowforge.security.AccountPrincipal;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("!bootstrap-admin")
@RequestMapping("/api/v1/admin/platform/monitoring")
public class MonitoringController {
    private final PlatformMonitoring monitoring;

    public MonitoringController(PlatformMonitoring monitoring) {
        this.monitoring = monitoring;
    }

    @GetMapping("/history")
    public Map<String, Object> history(@RequestParam(defaultValue = "24") int hours) {
        return monitoring.history(hours);
    }

    @GetMapping("/alert-rules")
    public List<PlatformMonitoring.Rule> rules() {
        return monitoring.rules();
    }

    @PutMapping("/alert-rules/{metric}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@PathVariable String metric, @RequestBody PlatformMonitoring.Rule rule) {
        monitoring.updateRule(metric, rule);
    }

    @GetMapping("/alerts")
    public List<Map<String, Object>> alerts() {
        return monitoring.events();
    }

    @PostMapping("/alerts/{id}/acknowledge")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void acknowledge(@PathVariable long id, @AuthenticationPrincipal AccountPrincipal account) {
        monitoring.acknowledge(id, account.userId());
    }
}
