package com.medibridge;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class MediBridgeAdminInitializer implements ApplicationRunner {
    private final MediBridgeAccountService accounts;
    private final String email;

    public MediBridgeAdminInitializer(
            MediBridgeAccountService accounts,
            @Value("${medibridge.bootstrap-admin.email:}") String email) {
        this.accounts = accounts;
        this.email = email;
    }

    @Override
    public void run(ApplicationArguments args) {
        accounts.bootstrapAdmin(email);
    }
}
