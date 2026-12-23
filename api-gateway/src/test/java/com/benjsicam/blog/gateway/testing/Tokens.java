package com.benjsicam.blog.gateway.testing;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * JWTs made by hand, as an older gateway or an attacker would, and the claims of the gateway's own.
 */
public final class Tokens {

    private Tokens() {}

    /**
     * A token signed with a secret, valid for an hour, with the gateway's issuer and audience and
     * these claims.
     */
    public static String sign(String secret, String subject, Map<String, Object> claims) {
        Instant now = Instant.now();
        JWTClaimsSet.Builder builder =
                new JWTClaimsSet.Builder()
                        .subject(subject)
                        .issuer("application")
                        .audience("public")
                        .issueTime(Date.from(now))
                        .expirationTime(Date.from(now.plusSeconds(3600)));
        claims.forEach(builder::claim);
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), builder.build());
        try {
            jwt.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        return jwt.serialize();
    }

    /** The claims of a token, read without checking it. */
    public static JsonNode claims(String token) {
        String payload = token.split("\\.")[1];
        return Api.JSON.readTree(
                new String(Base64.getUrlDecoder().decode(payload), StandardCharsets.UTF_8));
    }
}
