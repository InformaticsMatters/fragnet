/*
 * Copyright (c) 2026 Informatics Matters Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.squonk.fragnet.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.JWSKeySelector;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.proc.ConfigurableJWTProcessor;
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;

import java.net.MalformedURLException;
import java.net.URL;
import java.security.Key;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;

/**
 * Validates Keycloak access tokens (signed JWTs) and extracts the principal name and roles.
 * <p>
 * The token's signature is checked using the realm's public key, if one is defined in the
 * configuration, otherwise using the realm's JSON Web Key Set, which is fetched from Keycloak
 * and cached. The expiry time and the issuer are always checked. The audience is checked only
 * if verify-token-audience is set. This matches the behaviour of the Keycloak adapter.
 */
public class KeycloakTokenVerifier {

    private static final Set<JWSAlgorithm> RSA_ALGORITHMS = new HashSet<>(Arrays.asList(
            JWSAlgorithm.RS256, JWSAlgorithm.RS384, JWSAlgorithm.RS512,
            JWSAlgorithm.PS256, JWSAlgorithm.PS384, JWSAlgorithm.PS512));

    private static final Set<JWSAlgorithm> ALL_ALGORITHMS;

    static {
        Set<JWSAlgorithm> algs = new HashSet<>(RSA_ALGORITHMS);
        algs.addAll(Arrays.asList(JWSAlgorithm.ES256, JWSAlgorithm.ES384, JWSAlgorithm.ES512));
        ALL_ALGORITHMS = Collections.unmodifiableSet(algs);
    }

    private final KeycloakConfig config;
    private final ConfigurableJWTProcessor<SecurityContext> processor;

    public KeycloakTokenVerifier(KeycloakConfig config) {
        this(config, createKeySelector(config));
    }

    KeycloakTokenVerifier(KeycloakConfig config, JWSKeySelector<SecurityContext> keySelector) {
        this.config = config;
        this.processor = new DefaultJWTProcessor<>();
        processor.setJWSKeySelector(keySelector);
        Set<String> audience = null;
        if (config.isVerifyTokenAudience()) {
            if (config.getResource() == null) {
                throw new IllegalArgumentException("verify-token-audience requires 'resource' to be defined");
            }
            audience = Collections.singleton(config.getResource());
        }
        processor.setJWTClaimsSetVerifier(new DefaultJWTClaimsVerifier<>(
                audience,
                new JWTClaimsSet.Builder().issuer(config.getIssuer()).build(),
                new HashSet<>(Collections.singletonList("exp")),
                null));
    }

    private static JWSKeySelector<SecurityContext> createKeySelector(KeycloakConfig config) {
        if (config.getRealmPublicKey() != null) {
            PublicKey key = parseRsaPublicKey(config.getRealmPublicKey());
            List<Key> keys = Collections.singletonList(key);
            return (header, context) -> RSA_ALGORITHMS.contains(header.getAlgorithm()) ?
                    keys : Collections.emptyList();
        } else {
            try {
                JWKSource<SecurityContext> source = JWKSourceBuilder
                        .create(new URL(config.getJwksUrl()))
                        .retrying(true)
                        .build();
                return new JWSVerificationKeySelector<>(ALL_ALGORITHMS, source);
            } catch (MalformedURLException e) {
                throw new IllegalArgumentException("Invalid JWKS URL " + config.getJwksUrl(), e);
            }
        }
    }

    static PublicKey parseRsaPublicKey(String base64) {
        try {
            byte[] der = Base64.getDecoder().decode(base64.replaceAll("\\s", ""));
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid realm-public-key", e);
        }
    }

    public KeycloakConfig getConfig() {
        return config;
    }

    /**
     * Validate the token.
     *
     * @param token The encoded JWT
     * @return The verified token
     * @throws InvalidTokenException If the token is not valid
     */
    public VerifiedToken verify(String token) throws InvalidTokenException {
        JWTClaimsSet claims;
        try {
            claims = processor.process(token, null);
        } catch (Exception e) {
            throw new InvalidTokenException(e.getMessage(), e);
        }
        String principal = stringClaim(claims, config.getPrincipalAttribute());
        if (principal == null) {
            principal = claims.getSubject();
        }
        if (principal == null) {
            throw new InvalidTokenException("Token has no principal");
        }
        return new VerifiedToken(principal, extractRoles(claims), claims);
    }

    private static String stringClaim(JWTClaimsSet claims, String name) {
        Object value = claims.getClaim(name);
        return value == null ? null : value.toString();
    }

    private Set<String> extractRoles(JWTClaimsSet claims) {
        Map<String, Object> access = null;
        try {
            if (config.isUseResourceRoleMappings()) {
                Map<String, Object> resourceAccess = claims.getJSONObjectClaim("resource_access");
                if (resourceAccess != null && config.getResource() != null) {
                    Object client = resourceAccess.get(config.getResource());
                    if (client instanceof Map) {
                        access = castMap(client);
                    }
                }
            } else {
                access = claims.getJSONObjectClaim("realm_access");
            }
        } catch (java.text.ParseException e) {
            return Collections.emptySet();
        }
        if (access == null) {
            return Collections.emptySet();
        }
        Object roles = access.get("roles");
        Set<String> result = new HashSet<>();
        if (roles instanceof Collection) {
            for (Object role : (Collection<?>) roles) {
                if (role != null) {
                    result.add(role.toString());
                }
            }
        }
        return Collections.unmodifiableSet(result);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) {
        return (Map<String, Object>) o;
    }

    public static class InvalidTokenException extends Exception {
        public InvalidTokenException(String message) {
            super(message);
        }

        public InvalidTokenException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static class VerifiedToken {
        private final String principal;
        private final Set<String> roles;
        private final JWTClaimsSet claims;

        VerifiedToken(String principal, Set<String> roles, JWTClaimsSet claims) {
            this.principal = principal;
            this.roles = roles;
            this.claims = claims;
        }

        public String getPrincipal() {
            return principal;
        }

        public Set<String> getRoles() {
            return roles;
        }

        public boolean hasRole(String role) {
            return roles.contains(role);
        }

        public JWTClaimsSet getClaims() {
            return claims;
        }
    }
}
