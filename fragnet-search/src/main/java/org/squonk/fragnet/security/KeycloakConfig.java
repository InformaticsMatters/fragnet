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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;

/**
 * The subset of the Keycloak adapter configuration (keycloak.json) that is needed to validate
 * bearer tokens. The file format is the same as was used by the (now unsupported) Keycloak
 * Tomcat adapter so that existing deployments can continue to provide the same file.
 * <p>
 * Example:
 * <pre>
 * {
 *   "realm": "squonk",
 *   "bearer-only": true,
 *   "auth-server-url": "https://squonk.it/auth",
 *   "realm-public-key": "MIIBIjANBgkqh...",
 *   "ssl-required": "external",
 *   "resource": "fragnet-search-api",
 *   "confidential-port": 0
 * }
 * </pre>
 * Only these properties are used: realm, auth-server-url, realm-public-key, resource,
 * principal-attribute, use-resource-role-mappings and verify-token-audience.
 * Others are ignored.
 */
public class KeycloakConfig {

    private final String realm;
    private final String authServerUrl;
    private final String realmPublicKey;
    private final String resource;
    private final String principalAttribute;
    private final boolean useResourceRoleMappings;
    private final boolean verifyTokenAudience;

    public KeycloakConfig(String realm, String authServerUrl, String realmPublicKey, String resource,
                          String principalAttribute, boolean useResourceRoleMappings, boolean verifyTokenAudience) {
        if (realm == null || realm.isEmpty()) {
            throw new IllegalArgumentException("Keycloak config must define 'realm'");
        }
        if (authServerUrl == null || authServerUrl.isEmpty()) {
            throw new IllegalArgumentException("Keycloak config must define 'auth-server-url'");
        }
        this.realm = realm;
        this.authServerUrl = authServerUrl.endsWith("/") ?
                authServerUrl.substring(0, authServerUrl.length() - 1) : authServerUrl;
        this.realmPublicKey = (realmPublicKey == null || realmPublicKey.isEmpty()) ? null : realmPublicKey;
        this.resource = resource;
        // the Keycloak adapter used 'sub' as the principal name unless told otherwise
        this.principalAttribute = (principalAttribute == null || principalAttribute.isEmpty()) ?
                "sub" : principalAttribute;
        this.useResourceRoleMappings = useResourceRoleMappings;
        this.verifyTokenAudience = verifyTokenAudience;
    }

    public static KeycloakConfig read(InputStream in) throws IOException {
        JsonNode json = new ObjectMapper().readTree(in);
        return new KeycloakConfig(
                text(json, "realm"),
                text(json, "auth-server-url"),
                text(json, "realm-public-key"),
                text(json, "resource"),
                text(json, "principal-attribute"),
                json.path("use-resource-role-mappings").asBoolean(false),
                json.path("verify-token-audience").asBoolean(false));
    }

    private static String text(JsonNode json, String name) {
        JsonNode node = json.get(name);
        return node == null || node.isNull() ? null : node.asText();
    }

    public String getRealm() {
        return realm;
    }

    public String getAuthServerUrl() {
        return authServerUrl;
    }

    /** The base64 encoded (X.509 SubjectPublicKeyInfo) RSA public key of the realm, or null */
    public String getRealmPublicKey() {
        return realmPublicKey;
    }

    /** The client ID */
    public String getResource() {
        return resource;
    }

    public String getPrincipalAttribute() {
        return principalAttribute;
    }

    public boolean isUseResourceRoleMappings() {
        return useResourceRoleMappings;
    }

    public boolean isVerifyTokenAudience() {
        return verifyTokenAudience;
    }

    /** The expected value of the token's 'iss' claim */
    public String getIssuer() {
        return authServerUrl + "/realms/" + realm;
    }

    /** The URL of the realm's JSON Web Key Set */
    public String getJwksUrl() {
        return getIssuer() + "/protocol/openid-connect/certs";
    }
}
