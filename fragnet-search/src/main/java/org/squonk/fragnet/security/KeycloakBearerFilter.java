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

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.Principal;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * A servlet filter that secures the web application with Keycloak bearer tokens. It replaces the
 * Keycloak Tomcat adapter (KeycloakAuthenticatorValve and auth-method KEYCLOAK), which Keycloak
 * no longer supports.
 * <p>
 * Configuration is read from the same keycloak.json file the adapter used (see
 * {@link KeycloakConfig}). By default this is /WEB-INF/keycloak.json in the web application.
 * Set the init-param 'config-file' to use a different web application resource, or set the
 * environment variable FRAGNET_KEYCLOAK_CONFIG to the path of a file in the file system.
 * <b>If there is no configuration, authentication is disabled</b> and all requests are passed
 * through unchanged.
 * <p>
 * When authentication is enabled, the filter behaves like the security constraints of the
 * previous deployment:
 * <ul>
 *     <li>OPTIONS requests (CORS preflight) are not authenticated.</li>
 *     <li>The paths in the init-param 'public-paths' (comma separated, relative to the context,
 *     default /rest/ping,/rest/metrics) do not need authentication.</li>
 *     <li>All other requests need a valid bearer token, otherwise the response is 401 with a
 *     WWW-Authenticate header.</li>
 *     <li>The token must grant the role named in the init-param 'required-role' (default
 *     fragnet-search), otherwise the response is 403.</li>
 * </ul>
 * For an authenticated request, getUserPrincipal(), getRemoteUser() and isUserInRole() of the
 * request reflect the token.
 */
public class KeycloakBearerFilter implements Filter {

    private static final Logger LOG = Logger.getLogger(KeycloakBearerFilter.class.getName());

    public static final String ENV_CONFIG_FILE = "FRAGNET_KEYCLOAK_CONFIG";
    public static final String PARAM_CONFIG_FILE = "config-file";
    public static final String PARAM_PUBLIC_PATHS = "public-paths";
    public static final String PARAM_REQUIRED_ROLE = "required-role";

    static final String DEFAULT_CONFIG_FILE = "/WEB-INF/keycloak.json";
    static final String DEFAULT_PUBLIC_PATHS = "/rest/ping,/rest/metrics";
    static final String DEFAULT_REQUIRED_ROLE = "fragnet-search";
    static final String AUTH_TYPE = "KEYCLOAK";

    private KeycloakTokenVerifier verifier;
    private Set<String> publicPaths;
    private String requiredRole;

    public KeycloakBearerFilter() {
    }

    /** For testing */
    KeycloakBearerFilter(KeycloakTokenVerifier verifier, Set<String> publicPaths, String requiredRole) {
        this.verifier = verifier;
        this.publicPaths = publicPaths;
        this.requiredRole = requiredRole;
    }

    @Override
    public void init(FilterConfig filterConfig) throws ServletException {
        publicPaths = parsePaths(param(filterConfig, PARAM_PUBLIC_PATHS, DEFAULT_PUBLIC_PATHS));
        requiredRole = param(filterConfig, PARAM_REQUIRED_ROLE, DEFAULT_REQUIRED_ROLE);

        KeycloakConfig config;
        try {
            config = readConfig(filterConfig);
        } catch (Exception e) {
            // fail closed - if there is a configuration but it is broken then we must not start
            throw new ServletException("Failed to read Keycloak configuration", e);
        }
        if (config == null) {
            LOG.warning("No Keycloak configuration found - authentication is DISABLED");
            verifier = null;
        } else {
            verifier = new KeycloakTokenVerifier(config);
            LOG.info(String.format("Keycloak authentication enabled: issuer=%s, keys=%s, role=%s, public paths=%s",
                    config.getIssuer(),
                    config.getRealmPublicKey() != null ? "realm-public-key" : config.getJwksUrl(),
                    requiredRole, publicPaths));
        }
    }

    private static String param(FilterConfig filterConfig, String name, String defaultValue) {
        String value = filterConfig.getInitParameter(name);
        return value == null || value.trim().isEmpty() ? defaultValue : value.trim();
    }

    static Set<String> parsePaths(String paths) {
        Set<String> result = new HashSet<>();
        for (String path : paths.split(",")) {
            path = path.trim();
            if (!path.isEmpty()) {
                result.add(path);
            }
        }
        return Collections.unmodifiableSet(result);
    }

    private KeycloakConfig readConfig(FilterConfig filterConfig) throws IOException {
        String file = System.getenv(ENV_CONFIG_FILE);
        if (file != null && !file.isEmpty()) {
            LOG.info("Reading Keycloak configuration from " + file);
            try (InputStream in = new FileInputStream(file)) {
                return KeycloakConfig.read(in);
            }
        }
        String resource = param(filterConfig, PARAM_CONFIG_FILE, DEFAULT_CONFIG_FILE);
        try (InputStream in = filterConfig.getServletContext().getResourceAsStream(resource)) {
            if (in == null) {
                return null;
            }
            LOG.info("Reading Keycloak configuration from " + resource);
            return KeycloakConfig.read(in);
        }
    }

    boolean isEnabled() {
        return verifier != null;
    }

    @Override
    public void doFilter(ServletRequest req, ServletResponse resp, FilterChain chain)
            throws IOException, ServletException {

        if (verifier == null || !(req instanceof HttpServletRequest)) {
            chain.doFilter(req, resp);
            return;
        }
        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) resp;

        boolean open = "OPTIONS".equalsIgnoreCase(request.getMethod()) || isPublicPath(request);
        String token = getBearerToken(request);

        if (token == null) {
            if (open) {
                chain.doFilter(request, response);
            } else {
                sendUnauthorized(response, null);
            }
            return;
        }

        KeycloakTokenVerifier.VerifiedToken verified;
        try {
            verified = verifier.verify(token);
        } catch (KeycloakTokenVerifier.InvalidTokenException e) {
            LOG.log(Level.FINE, "Invalid token", e);
            if (open) {
                chain.doFilter(request, response);
            } else {
                sendUnauthorized(response, e.getMessage());
            }
            return;
        }

        if (!open && !verified.hasRole(requiredRole)) {
            LOG.fine("User " + verified.getPrincipal() + " does not have role " + requiredRole);
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }

        chain.doFilter(new AuthenticatedRequest(request, verified), response);
    }

    private boolean isPublicPath(HttpServletRequest request) {
        // exact match on the raw path - anything unusual (encoding, path parameters etc.)
        // does not match and so must be authenticated
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (uri == null) {
            return false;
        }
        if (contextPath != null && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        return publicPaths.contains(uri);
    }

    static String getBearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null) {
            return null;
        }
        header = header.trim();
        if (header.length() > 7 && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String token = header.substring(7).trim();
            return token.isEmpty() ? null : token;
        }
        return null;
    }

    private void sendUnauthorized(HttpServletResponse response, String error) throws IOException {
        String realm = verifier.getConfig().getRealm();
        StringBuilder challenge = new StringBuilder("Bearer realm=\"").append(realm).append('"');
        if (error != null) {
            challenge.append(", error=\"invalid_token\", error_description=\"")
                    .append(error.replaceAll("[\"\\\\\\r\\n]", " "))
                    .append('"');
        }
        response.setHeader("WWW-Authenticate", challenge.toString());
        response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
    }

    @Override
    public void destroy() {
    }

    /** Wraps the request so that it reports the user from the token */
    static class AuthenticatedRequest extends HttpServletRequestWrapper {

        private final KeycloakTokenVerifier.VerifiedToken token;
        private final Principal principal;

        AuthenticatedRequest(HttpServletRequest request, KeycloakTokenVerifier.VerifiedToken token) {
            super(request);
            this.token = token;
            String name = token.getPrincipal();
            this.principal = new Principal() {
                @Override
                public String getName() {
                    return name;
                }

                @Override
                public String toString() {
                    return name;
                }
            };
        }

        @Override
        public Principal getUserPrincipal() {
            return principal;
        }

        @Override
        public String getRemoteUser() {
            return principal.getName();
        }

        @Override
        public boolean isUserInRole(String role) {
            return token.hasRole(role);
        }

        @Override
        public String getAuthType() {
            return AUTH_TYPE;
        }

        public KeycloakTokenVerifier.VerifiedToken getToken() {
            return token;
        }
    }
}
