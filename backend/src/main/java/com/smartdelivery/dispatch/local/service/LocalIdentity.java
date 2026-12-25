package com.smartdelivery.dispatch.local.service;

import com.smartdelivery.dispatch.local.model.DispatchFailure;
import com.smartdelivery.dispatch.local.model.DispatchFailure.Kind;
import com.smartdelivery.dispatch.local.model.DispatchModels.Actor;
import com.smartdelivery.dispatch.local.repository.DispatchRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("demo")
public class LocalIdentity {
    private static final UUID OPERATOR_ID = new UUID(0, 0);
    private final DispatchRepository repository;
    private final String operatorHash;

    LocalIdentity(DispatchRepository repository, @Value("${DEMO_OPERATOR_TOKEN}") String operatorToken) {
        if (!validToken(operatorToken)) {
            throw new IllegalArgumentException("DEMO_OPERATOR_TOKEN must contain 32–128 URL-safe characters");
        }
        this.repository = repository;
        this.operatorHash = hash(operatorToken);
    }

    public void requireRole(Actor actor, boolean operator) {
        if (actor.operator() != operator) {
            throw new DispatchFailure(Kind.FORBIDDEN, "FORBIDDEN", "Role cannot perform this action");
        }
    }

    public Actor authenticate(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")
                || !validToken(authorization.substring(7))) {
            throw unauthorized();
        }
        String suppliedHash = hash(authorization.substring(7));
        if (MessageDigest.isEqual(operatorHash.getBytes(StandardCharsets.US_ASCII),
                suppliedHash.getBytes(StandardCharsets.US_ASCII))) {
            return new Actor(OPERATOR_ID, true);
        }
        UUID id = repository.driverIdForCredential(suppliedHash).orElseThrow(LocalIdentity::unauthorized);
        return new Actor(id, false);
    }

    public String driverCredentialHash(String token) {
        String result = hash(token);
        if (operatorHash.equals(result)) {
            throw DispatchFailure.conflict("CREDENTIAL_IN_USE", "Credential is already in use");
        }
        return result;
    }

    static boolean validToken(String token) {
        return token != null && token.matches("[A-Za-z0-9_-]{32,128}");
    }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static DispatchFailure unauthorized() {
        return new DispatchFailure(Kind.UNAUTHORIZED, "UNAUTHORIZED", "Valid bearer credentials required");
    }
}
