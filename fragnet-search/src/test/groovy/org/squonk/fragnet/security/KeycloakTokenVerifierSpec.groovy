package org.squonk.fragnet.security

import spock.lang.Specification

import static org.squonk.fragnet.security.KeycloakTestSupport.*

class KeycloakTokenVerifierSpec extends Specification {

    void "read keycloak.json"() {
        def json = '''{
  "realm": "squonk",
  "bearer-only": true,
  "auth-server-url": "https://keycloak.example.com/auth/",
  "realm-public-key": "abc",
  "ssl-required": "external",
  "resource": "fragnet-search-api",
  "confidential-port": 0
}'''

        when:
        def config = KeycloakConfig.read(new ByteArrayInputStream(json.bytes))

        then:
        config.realm == 'squonk'
        config.authServerUrl == 'https://keycloak.example.com/auth'
        config.issuer == 'https://keycloak.example.com/auth/realms/squonk'
        config.jwksUrl == 'https://keycloak.example.com/auth/realms/squonk/protocol/openid-connect/certs'
        config.realmPublicKey == 'abc'
        config.resource == 'fragnet-search-api'
        config.principalAttribute == 'sub'
        !config.useResourceRoleMappings
        !config.verifyTokenAudience
    }

    void "valid token"() {
        def verifier = new KeycloakTokenVerifier(config())

        when:
        def result = verifier.verify(token())

        then:
        result.principal == 'f1b2c3d4-0000-1111-2222-333344445555'
        result.hasRole('fragnet-search')
        !result.hasRole('client-role')
    }

    void "principal-attribute"() {
        def verifier = new KeycloakTokenVerifier(config(principalAttribute: 'preferred_username'))

        expect:
        verifier.verify(token()).principal == 'alice'
    }

    void "resource role mappings"() {
        def verifier = new KeycloakTokenVerifier(config(useResourceRoleMappings: true))

        when:
        def result = verifier.verify(token())

        then:
        result.hasRole('client-role')
        !result.hasRole('fragnet-search')
    }

    void "invalid token #description"() {
        def verifier = new KeycloakTokenVerifier(config())

        when:
        verifier.verify(tok)

        then:
        thrown(KeycloakTokenVerifier.InvalidTokenException)

        where:
        description     | tok
        'expired'       | token(exp: new Date(System.currentTimeMillis() - 600_000))
        'no expiry'     | token(exp: null)
        'wrong issuer'  | token(iss: 'https://evil.example.com/auth/realms/squonk')
        'wrong key'     | token([:], OTHER_KEY)
        'garbage'       | 'not.a.token'
        'unsigned'      | unsignedToken()
    }

    void "audience is checked only when configured"() {
        expect:
        new KeycloakTokenVerifier(config()).verify(token(aud: 'account'))

        when:
        new KeycloakTokenVerifier(config(verifyTokenAudience: true)).verify(token(aud: 'account'))

        then:
        thrown(KeycloakTokenVerifier.InvalidTokenException)

        expect:
        new KeycloakTokenVerifier(config(verifyTokenAudience: true)).verify(token(aud: [CLIENT, 'account']))
    }

    void "no realm roles"() {
        def verifier = new KeycloakTokenVerifier(config())

        expect:
        verifier.verify(token(realm_access: null)).roles.isEmpty()
    }

    void "bad realm-public-key"() {
        when:
        new KeycloakTokenVerifier(config(realmPublicKey: 'not-a-key'))

        then:
        thrown(IllegalArgumentException)
    }

    private static String unsignedToken() {
        def parts = token().split('\\.')
        def header = Base64.urlEncoder.withoutPadding().encodeToString('{"alg":"none"}'.bytes)
        return header + '.' + parts[1] + '.'
    }
}
