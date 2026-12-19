package com.flowforge.common;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class StatusController {
    @GetMapping("/api/v1/public/status")
    public Status status() {
        return new Status("FlowForge", "UP");
    }

    public record Status(String application, String status) {}
}
