package com.medibridge;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

public record MediBridgeIdentity(String id, String email, Set<String> roles, String hospitalId) {
    public MediBridgeIdentity {
        roles = Set.copyOf(roles);
    }

    public String role() {
        return roles.stream().findFirst().orElse("PATIENT");
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    public static MediBridgeIdentity from(Authentication authentication) {
        Object principal = authentication.getPrincipal();
        if (principal instanceof MediBridgeIdentity identity) return identity;
        if (principal instanceof Jwt jwt) {
            return new MediBridgeIdentity(jwt.getSubject(), jwt.getClaimAsString("email"),
                    jwt.getClaimAsStringList("roles") == null ? Set.of("PATIENT")
                            : Set.copyOf(jwt.getClaimAsStringList("roles")),
                    jwt.getClaimAsString("hospital_id"));
        }
        if (principal instanceof OidcUser oidcUser) {
            Set<String> roles = authentication.getAuthorities().stream()
                    .map(authority -> authority.getAuthority())
                    .filter(authority -> authority.startsWith("ROLE_"))
                    .map(authority -> authority.substring(5))
                    .collect(Collectors.toSet());
            return new MediBridgeIdentity(oidcUser.getSubject(), oidcUser.getEmail(), roles, null);
        }
        throw new ApiException(401, "INVALID_IDENTITY", "The identity token is not valid.");
    }

    public static Set<String> rolesFromClaim(Object value) {
        if (value instanceof String text) return Arrays.stream(text.split("[ ,]"))
                .filter(part -> !part.isBlank()).map(String::toUpperCase).collect(Collectors.toSet());
        if (value instanceof Iterable<?> values) {
            java.util.HashSet<String> roles = new java.util.HashSet<>();
            for (Object role : values) if (role instanceof String text) roles.add(text.toUpperCase());
            return Set.copyOf(roles);
        }
        return Set.of();
    }
}
