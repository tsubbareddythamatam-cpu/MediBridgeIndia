package com.medibridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import org.junit.jupiter.api.Test;

class MediBridgeJwtServiceTest {
    @Test
    void signsShortLivedTokensWithExpectedIdentityAndAudience() {
        String secret = Base64.getEncoder().encodeToString(new byte[32]);
        MediBridgeJwtService service = new MediBridgeJwtService(secret, "https://medibridgeindia.test", false);
        MediBridgeAccountService.Account account = new MediBridgeAccountService.Account(
                "patient-id", "patient@example.test", "PATIENT", null, true, "google-subject");

        var decoded = service.decoder().decode(service.issueToken(account));

        assertThat(decoded.getSubject()).isEqualTo("patient-id");
        assertThat(decoded.getClaimAsString("email")).isEqualTo("patient@example.test");
        assertThat(decoded.getClaimAsStringList("roles")).containsExactly("PATIENT");
        assertThat(decoded.getAudience()).containsExactly("medibridgeindia-api");
        assertThat(decoded.getExpiresAt()).isNotNull();
    }

    @Test
    void rejectsTokensSignedWithAnotherKey() {
        MediBridgeJwtService issuer = new MediBridgeJwtService(
                Base64.getEncoder().encodeToString(new byte[32]), "https://medibridgeindia.test", false);
        byte[] otherKey = new byte[32];
        otherKey[0] = 1;
        MediBridgeJwtService verifier = new MediBridgeJwtService(
                Base64.getEncoder().encodeToString(otherKey), "https://medibridgeindia.test", false);
        var account = new MediBridgeAccountService.Account(
                "patient-id", "patient@example.test", "PATIENT", null, true, null);

        assertThatThrownBy(() -> verifier.decoder().decode(issuer.issueToken(account))).isInstanceOf(RuntimeException.class);
    }
}
