package com.flowforge;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.core.env.Profiles;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class FlowForgeApplication {
    public static void main(String[] args) {
        var application = SpringApplication.run(FlowForgeApplication.class, args);
        if (application.getEnvironment().acceptsProfiles(Profiles.of("bootstrap-admin"))) {
            application.close();
        }
    }
}
