package org.squonk.fragnet.security

import jakarta.servlet.FilterChain
import jakarta.servlet.FilterConfig
import jakarta.servlet.ServletContext
import jakarta.servlet.ServletException
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import spock.lang.Specification

import static org.squonk.fragnet.security.KeycloakTestSupport.*

class KeycloakBearerFilterSpec extends Specification {

    KeycloakBearerFilter filter = new KeycloakBearerFilter(
            new KeycloakTokenVerifier(config()),
            KeycloakBearerFilter.parsePaths(KeycloakBearerFilter.DEFAULT_PUBLIC_PATHS),
            'fragnet-search')

    HttpServletResponse response = Mock()
    FilterChain chain = Mock()

    private HttpServletRequest request(String method, String path, String authorization = null) {
        HttpServletRequest req = Mock()
        req.getMethod() >> method
        req.getContextPath() >> '/fragnet-search'
        req.getRequestURI() >> '/fragnet-search' + path
        req.getHeader('Authorization') >> authorization
        return req
    }

    void "valid token with role is passed through as an authenticated user"() {
        def req = request('GET', '/rest/v2/search/suppliers', 'Bearer ' + token())
        HttpServletRequest passed = null

        when:
        filter.doFilter(req, response, chain)

        then:
        1 * chain.doFilter(_, response) >> { args -> passed = args[0] }
        0 * response.sendError(_)
        passed.userPrincipal.name == 'f1b2c3d4-0000-1111-2222-333344445555'
        passed.remoteUser == 'f1b2c3d4-0000-1111-2222-333344445555'
        passed.isUserInRole('fragnet-search')
        !passed.isUserInRole('admin')
        passed.authType == 'KEYCLOAK'
    }

    void "lower case bearer scheme is accepted"() {
        def req = request('GET', '/rest/v2/search/suppliers', 'bearer ' + token())

        when:
        filter.doFilter(req, response, chain)

        then:
        1 * chain.doFilter(_, response)
    }

    void "no token gives 401 with a challenge"() {
        def req = request('GET', '/rest/v2/search/suppliers')

        when:
        filter.doFilter(req, response, chain)

        then:
        1 * response.setHeader('WWW-Authenticate', 'Bearer realm="squonk"')
        1 * response.sendError(401)
        0 * chain.doFilter(_, _)
    }

    void "invalid token gives 401 with invalid_token"() {
        def req = request('GET', '/rest/v2/search/suppliers', 'Bearer ' + token([:], OTHER_KEY))

        when:
        filter.doFilter(req, response, chain)

        then:
        1 * response.setHeader('WWW-Authenticate', { it.startsWith('Bearer realm="squonk", error="invalid_token"') })
        1 * response.sendError(401)
        0 * chain.doFilter(_, _)
    }

    void "basic auth is not a bearer token"() {
        def req = request('GET', '/rest/v2/search/suppliers', 'Basic dXNlcjpwYXNz')

        when:
        filter.doFilter(req, response, chain)

        then:
        1 * response.sendError(401)
        0 * chain.doFilter(_, _)
    }

    void "valid token without the role gives 403"() {
        def req = request('GET', '/rest/v2/search/suppliers', 'Bearer ' + token(realm_access: [roles: ['other']]))

        when:
        filter.doFilter(req, response, chain)

        then:
        1 * response.sendError(403)
        0 * chain.doFilter(_, _)
    }

    void "public path #path needs no token"() {
        def req = request('GET', path)

        when:
        filter.doFilter(req, response, chain)

        then:
        1 * chain.doFilter(req, response)
        0 * response.sendError(_)

        where:
        path << ['/rest/ping', '/rest/metrics']
    }

    void "path #path is not public"() {
        def req = request('GET', path)

        when:
        filter.doFilter(req, response, chain)

        then:
        1 * response.sendError(401)
        0 * chain.doFilter(_, _)

        where:
        path << ['/rest/v2/ping', '/rest/ping/', '/rest/ping;x=y', '/rest/api-doc', '/rest/metrics/../v2/search/suppliers', '/']
    }

    void "OPTIONS needs no token"() {
        def req = request('OPTIONS', '/rest/v2/search/suppliers')

        when:
        filter.doFilter(req, response, chain)

        then:
        1 * chain.doFilter(req, response)
        0 * response.sendError(_)
    }

    void "no configuration disables authentication"() {
        def f = new KeycloakBearerFilter()
        FilterConfig fc = Mock()
        ServletContext sc = Mock()
        fc.getServletContext() >> sc
        sc.getResourceAsStream('/WEB-INF/keycloak.json') >> null
        f.init(fc)
        def req = request('GET', '/rest/v2/search/suppliers')

        expect:
        !f.isEnabled()

        when:
        f.doFilter(req, response, chain)

        then:
        1 * chain.doFilter(req, response)
        0 * response.sendError(_)
    }

    void "configuration from keycloak.json enables authentication"() {
        def json = """{
  "realm": "squonk",
  "bearer-only": true,
  "auth-server-url": "$SERVER",
  "realm-public-key": "${publicKeyBase64()}",
  "ssl-required": "external",
  "resource": "$CLIENT",
  "confidential-port": 0
}"""
        def f = new KeycloakBearerFilter()
        FilterConfig fc = Mock()
        ServletContext sc = Mock()
        fc.getServletContext() >> sc
        sc.getResourceAsStream('/WEB-INF/keycloak.json') >> new ByteArrayInputStream(json.bytes)
        f.init(fc)

        expect:
        f.isEnabled()

        when:
        f.doFilter(request('GET', '/rest/v2/search/suppliers'), response, chain)

        then:
        1 * response.sendError(401)

        when:
        f.doFilter(request('GET', '/rest/v2/search/suppliers', 'Bearer ' + token()), response, chain)

        then:
        1 * chain.doFilter(_, response)
    }

    void "broken configuration fails to start"() {
        def f = new KeycloakBearerFilter()
        FilterConfig fc = Mock()
        ServletContext sc = Mock()
        fc.getServletContext() >> sc
        sc.getResourceAsStream('/WEB-INF/keycloak.json') >> new ByteArrayInputStream('{"realm": "squonk"}'.bytes)

        when:
        f.init(fc)

        then:
        thrown(ServletException)
    }
}
