package com.medibridge;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;

@Component
@Profile("local")
public class MediBridgeDataInitializer implements ApplicationRunner {
    private final MediBridgeService service;

    public MediBridgeDataInitializer(MediBridgeService service) {
        this.service = service;
    }

    @Override
    public void run(ApplicationArguments args) {
        service.seedIfEmpty();
    }
}
