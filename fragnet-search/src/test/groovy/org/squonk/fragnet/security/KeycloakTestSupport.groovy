package org.squonk.fragnet.security

import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT

/**
 * Creates keys and Keycloak-like access tokens for testing
 */
class KeycloakTestSupport {

    static final String SERVER = 'https://keycloak.example.com/auth'
    static final String REALM = 'squonk'
    static final String ISSUER = SERVER + '/realms/' + REALM
    static final String CLIENT = 'fragnet-search-api'

    static final RSAKey KEY = new RSAKeyGenerator(2048).keyID('key-1').generate()
    static final RSAKey OTHER_KEY = new RSAKeyGenerator(2048).keyID('key-1').generate()

    static String publicKeyBase64(RSAKey key = KEY) {
        Base64.encoder.encodeToString(key.toRSAPublicKey().encoded)
    }

    static KeycloakConfig config(Map overrides = [:]) {
        Map c = [
                realm                     : REALM,
                authServerUrl             : SERVER,
                realmPublicKey            : publicKeyBase64(),
                resource                  : CLIENT,
                principalAttribute        : null,
                useResourceRoleMappings   : false,
                verifyTokenAudience       : false
        ] + overrides
        new KeycloakConfig(c.realm, c.authServerUrl, c.realmPublicKey, c.resource,
                c.principalAttribute, c.useResourceRoleMappings, c.verifyTokenAudience)
    }

    static String token(Map overrides = [:], RSAKey key = KEY) {
        Date now = new Date()
        Map c = [
                iss               : ISSUER,
                sub               : 'f1b2c3d4-0000-1111-2222-333344445555',
                preferred_username: 'alice',
                aud               : 'account',
                azp               : 'fragnet-search-ui',
                exp               : new Date(now.time + 300_000),
                iat               : now,
                realm_access      : [roles: ['fragnet-search', 'offline_access']],
                resource_access   : [(CLIENT): [roles: ['client-role']]]
        ] + overrides
        JWTClaimsSet.Builder builder = new JWTClaimsSet.Builder()
        c.each { k, v ->
            if (v != null) {
                builder.claim(k as String, v)
            }
        }
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.keyID).type(JOSEObjectType.JWT).build(),
                builder.build())
        jwt.sign(new RSASSASigner(key))
        jwt.serialize()
    }
}
