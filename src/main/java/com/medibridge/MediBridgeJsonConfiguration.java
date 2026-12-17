package com.medibridge;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class MediBridgeJsonConfiguration {
    @Bean
    ObjectMapper legacyObjectMapper() {
        return new ObjectMapper();
    }
}
