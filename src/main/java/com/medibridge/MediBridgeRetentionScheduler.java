package com.medibridge;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class MediBridgeRetentionScheduler {
    private static final System.Logger LOGGER = System.getLogger(MediBridgeRetentionScheduler.class.getName());
    private final MediBridgeService service;

    public MediBridgeRetentionScheduler(MediBridgeService service) {
        this.service = service;
    }

    @Scheduled(cron = "0 0 2 * * *", zone = "UTC")
    public void runRetentionSweep() {
        var result = service.runRetentionSweep();
        if (Boolean.TRUE.equals(result.get("enabled"))) {
            LOGGER.log(System.Logger.Level.INFO, "Retention sweep completed: {0}", result);
        }
    }
}
