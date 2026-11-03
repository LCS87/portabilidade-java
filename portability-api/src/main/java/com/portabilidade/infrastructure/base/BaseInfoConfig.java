package com.portabilidade.infrastructure.base;

import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Expõe a versão da base em {@code /actuator/info} sem acoplar o core a
 * detalhes de arquivo.
 */
@Configuration
public class BaseInfoConfig {

    @Bean
    public InfoContributor baseInfoContributor(BaseMetadataService metadataService) {
        return builder -> metadataService.load()
                .ifPresent(metadata -> builder.withDetail("base", metadata));
    }
}
