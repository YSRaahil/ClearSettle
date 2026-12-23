package com.clearsettle.config;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SecurityTestController {

    @GetMapping("/api/auth/test")
    public String publicEndpoint() {
        return "public";
    }

    @GetMapping("/actuator/health")
    public String healthEndpoint() {
        return "health";
    }

    @GetMapping("/test/protected")
    public String protectedEndpoint() {
        return "protected";
    }

    @GetMapping("/api/v1/compliance/test")
    public String complianceEndpoint() {
        return "compliance";
    }
}