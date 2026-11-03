package com.portabilidade.bff.infrastructure.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;

/**
 * Segurança do BFF.
 *
 * <p>{@code bff.security.mode=permit-all} (padrão) libera tudo para dev/test.
 * Com {@code bff.security.mode=jwt}, o BFF vira OAuth2 resource server: exige
 * JWT válido em todas as rotas, exceto health/info. O provedor (Keycloak,
 * Azure AD, Auth0, etc.) é definido por
 * {@code SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI} — nenhum IdP
 * fica hardcoded no código.</p>
 */
@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(
            ServerHttpSecurity http,
            @Value("${bff.security.mode:permit-all}") String mode) {

        http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .cors(Customizer.withDefaults());

        if ("jwt".equalsIgnoreCase(mode)) {
            return http
                    .authorizeExchange(ex -> ex
                            .pathMatchers("/actuator/health/**", "/actuator/info").permitAll()
                            .anyExchange().authenticated())
                    .oauth2ResourceServer(oauth -> oauth.jwt(Customizer.withDefaults()))
                    .build();
        }

        return http
                .authorizeExchange(ex -> ex.anyExchange().permitAll())
                .build();
    }
}
