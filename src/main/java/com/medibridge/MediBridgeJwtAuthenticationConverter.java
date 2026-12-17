package com.medibridge;

import java.util.List;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

@Component
public class MediBridgeJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {
    private final MediBridgeAccountService accounts;

    public MediBridgeJwtAuthenticationConverter(MediBridgeAccountService accounts) {
        this.accounts = accounts;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        MediBridgeAccountService.Account account = accounts.findById(jwt.getSubject());
        if (account == null || !account.active()) {
            throw new InvalidBearerTokenException("The account associated with this token is not active.");
        }
        MediBridgeIdentity identity = new MediBridgeIdentity(
                account.id(), account.email(), java.util.Set.of(account.role()), account.hospitalId());
        return UsernamePasswordAuthenticationToken.authenticated(
                identity, jwt.getTokenValue(),
                List.of(new SimpleGrantedAuthority("ROLE_" + account.role())));
    }
}
