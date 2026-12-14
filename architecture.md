# Fragnet architecture

Fragnet is the back end of the [Fragnet Search](https://fragnet.informaticsmatters.com/)
application. It answers queries over a *fragment network*, a Neo4j graph of molecules and
the fragmentation relationships between them, and it renders molecules as images.

## Components

```
fragnet/
├── fragnet-search/   # REST API over the Neo4j fragment network (WAR on Tomcat 10.1 + RDKit)
├── fragnet-depict/   # SMILES/molfile → SVG/PNG servlets using CDK (WAR on Tomcat 10.1)
├── cdk-depict/       # CDK depiction library + CLI (Mol2Image); Squonk Data Manager job image
├── data-manager/     # Squonk Data Manager job definitions for cdk-depict
├── python/           # FragnetSearch.py: a small Python client for the REST API
├── lib/rdkit/        # org.RDKit.jar, copied from the RDKit base image (must match it)
└── docker-compose.yml  # Local stack: test Neo4j, fragnet-search and fragnet-depict
```

| Gradle module | Artifact | Container image | Base image |
|---|---|---|---|
| `fragnet-search` | `fragnet-search.war` | `squonk/fragnet-search` | `informaticsmatters/rdkit-tomcat-debian:Release_2026_09_1` (Tomcat 10.1, Java 21, RDKit JNI) |
| `fragnet-depict` | `fragnet-depict.war` | `squonk/fragnet-depict` | `tomcat:10.1-jre21` |
| `cdk-depict` | application jar | `squonk/cdk-depict` | `eclipse-temurin:21-jre` |

All three modules use Java 21 bytecode. The toolchain is resolved through foojay in `settings.gradle`.
The images are built with the bmuschko docker-remote-api plugin (`./gradlew buildDockerImages`).
The image tag is `latest` for `-SNAPSHOT` versions and otherwise the project version, unless CI
overrides it from the git tag.

## Runtime view

```mermaid
flowchart LR
    UI[Fragnet UI] -- Bearer JWT --> KBF
    subgraph fragnet-search [fragnet-search webapp, Tomcat 10.1]
      KBF[KeycloakBearerFilter /*] --> CS[CamelHttpTransportServlet /rest/*]
      CS --> REST[Camel REST DSL<br/>v1, v2, common]
      REST --> DR[direct: routes<br/>processors]
      DR --> Q[Query classes<br/>v1 / v2]
      Q --> RD[RDKit JNI<br/>standardise, calc, classify]
    end
    Q -- Bolt --> NEO[(Neo4j<br/>fragment network)]
    KBF -. JWKS, optional .-> KC[Keycloak]
    UI --> DEP[fragnet-depict<br/>CDK servlets]
```

### fragnet-search

**Bootstrap.** CDI and Weld are not used. `web.xml` (web-app 6.0) registers these:

1. `service.FragnetCamelListener`, a `ServletContextListener`. It creates a single
   `DefaultCamelContext` and one shared `GraphDB` (the Neo4j driver), passes the `GraphDB` to
   the route builders' constructors, starts Camel, and on shutdown stops Camel and closes the
   `GraphDB`.
2. `security.KeycloakBearerFilter` on `/*`.
3. Camel's `CamelHttpTransportServlet` on `/rest/*`.

**Routes.** These are Camel 4 REST DSL routes in `service/`:

- `FragnetSearchRouteBuilderCommon`: `/rest/ping` and `/rest/versions`, plus the REST
  configuration. OpenAPI 3 is served at `/rest/api-doc` (camel-openapi-java). It was Swagger 2
  before the Camel 4 migration.
- `v1/FragnetSearchRouteBuilder`: the legacy `/rest/v1/ping` and `/rest/v1/search/...` endpoints.
- `v2/FragnetSearchRouteBuilder`: `/rest/v2/ping`, `/rest/metrics` (Prometheus) and
  `/rest/v2/search/...`. This covers neighbourhood, molecule,
  expand, expand-multi, fragments, synthon-expand, availability, suppliers, userinfo and others.

Each REST verb calls `.to("direct:<name>")`, and a matching `from("direct:<name>")` route runs a
processor, which builds a query, runs it, and marshals the result to JSON with Jackson. Camel 4
removed inline `.route()` blocks in the REST DSL, which is why the routes are split this way.
`AbstractFragnetSearchRouteBuilder` holds shared helpers. For example, `getUsername()` reads
the `HttpServletRequest` from the Camel `HttpMessage` and falls back to the
`Exchange.HTTP_SERVLET_REQUEST` header, then uses its principal for query logging and userinfo.

**Queries and model.**
- `search/queries/{v1,v2}` build Cypher and walk the results.
- `search/model/{v1,v2}` hold the JSON response objects, using jakarta.validation annotations.
- `chem/` wraps RDKit for standardisation, property calculation and transform classification.

**Configuration** is read from environment variables or system properties via
`Utils.getConfiguration`:

| Variable | Purpose |
|---|---|
| `NEO4J_SCHEME` | Neo4j URI scheme (default `bolt`). Use `bolt+s` for TLS with a verified certificate, or `bolt+ssc` for TLS that trusts any certificate. `neo4j`, `neo4j+s` and `neo4j+ssc` are also accepted |
| `NEO4J_SERVER` | Neo4j host. With `bolt+s` this must be a name on the server's certificate |
| `NEO4J_PORT` | Neo4j Bolt port (default 7687) |
| `NEO4J_USER` | Neo4j user |
| `NEO4J_PASSWORD` | Neo4j password |
| `FRAGNET_KEYCLOAK_CONFIG` | path to `keycloak.json` |
| `LOG_ROOT` | query log location |

### Authentication

The Keycloak Tomcat adapter is no longer supported, so it has been removed. Authentication is
now handled by three classes in `org.squonk.fragnet.security`, using Nimbus JOSE+JWT:

- `KeycloakConfig` parses the adapter-format `keycloak.json`. The keys used are `realm`,
  `auth-server-url`, `realm-public-key`, `resource`, `principal-attribute` (default `sub`),
  `use-resource-role-mappings` and `verify-token-audience`.
  - The issuer is `{auth-server-url}/realms/{realm}`.
  - The JWKS URL is `{issuer}/protocol/openid-connect/certs`.
- `KeycloakTokenVerifier` checks the signature, using `realm-public-key` if it is set and
  otherwise the cached remote JWKS. It also checks `exp`, the exact issuer and, optionally, the
  audience. It then extracts the principal and the roles (`realm_access`, or `resource_access`
  for the client).
- `KeycloakBearerFilter` decides what happens to each request:

  | Situation | Result |
  |---|---|
  | No config file (`FRAGNET_KEYCLOAK_CONFIG`, otherwise `/WEB-INF/keycloak.json`) | Authentication is **disabled**. This is the plain image and docker-compose. |
  | Config file present but invalid | The webapp **fails to start** (fails closed). |
  | `OPTIONS` request | Open. |
  | `/rest/ping` or `/rest/metrics` (exact paths) | Open. |
  | No token | `401` with `WWW-Authenticate: Bearer realm="..."` |
  | Invalid token | `401` with `error="invalid_token"` |
  | Valid token without the `fragnet-search` role | `403` |
  | Valid token with the role | Request continues, wrapped so that `getUserPrincipal`, `getRemoteUser`, `isUserInRole` and `getAuthType` (`KEYCLOAK`) work. |

This behaviour, including principal = `sub`, was checked against the old adapter using
Keycloak 26, so tokens, URLs and responses are unchanged for clients.

### fragnet-depict

This module has two servlets, both under jakarta.servlet and mapped with `@WebServlet`:

- `CDKMolDepictServlet` (`/moldepict`) draws SVG or PNG from SMILES or a molfile, with
  options for size, background, alignment and highlighting.
- `CDKSmiles2MolfileServlet` (`/smiles2molfile`) converts SMILES to a molfile.

Both use the `cdk-depict` library. Tomcat's `CorsFilter` is configured in `web.xml`, and the
response encoding is ISO-8859-1 to match the old output. The module has no authentication.
The image runs as uid 501.

## Deployment

```mermaid
flowchart LR
    GH[GitHub Actions] -- push images --> DH[Docker Hub<br/>squonk/*]
    GH -- trigger-awx-action@v4 --> AWX
    AWX -- fragnet-ansible playbooks --> K8S[Kubernetes]
    DH --> K8S
```

| Workflow | Trigger | What it does |
|---|---|---|
| `build.yaml` | branches and PRs | `./gradlew buildDockerImages -x test` |
| `build-latest.yaml` | push to `master` | Pushes `latest`, then triggers the AWX `-staging-` templates |
| `build-tag.yaml` | any tag | Pushes the tag's images |
| `build-stable.yaml` | official `N.N[.N]` tags | Pushes `stable` and the tag, then triggers the production templates |

The AWX triggers use these GitHub environments:

- `awx/dls-dev` for search (working).
- `awx/im-main` for depict. As of 2026-12 its `AWX_HOST` points to a hostname that no longer
  resolves, so the depict triggers fail.

**fragnet-ansible** (a separate repo, role `fragnet`) deploys these images to Kubernetes.
For search it mounts `keycloak.json` and `logging.properties` from ConfigMaps into
`webapps/fragnet-search/`.

Images older than **0.7.0** still need the old Keycloak adapter. For those, the role also mounts
the adapter-era `context.xml`, `web.xml` and `server.xml`. The `fs_search_legacy_keycloak_adapter`
setting chooses between the two modes based on the image tag.

Those legacy files **break** the 0.7.0+ image: they reference Weld and the missing Keycloak valve.
After a deploy, the role checks that `/v2/search/suppliers` returns 401.

## Dependencies

| Area | Version |
|---|---|
| Java | 21 |
| Gradle | 8.14 |
| Tomcat | 10.1 (Jakarta EE 10, servlet 6.0) |
| Camel | 4.22.x (BOM) |
| Nimbus JOSE+JWT | 10.11 |
| slf4j-jdk14 | 2.0.x |
| Neo4j Java driver | 4.4.5; the test DB is Neo4j 4.4 |
| RDKit | Release_2026_09_1, via JNI from `/rdkit/gmwrapper` in the base image |
| CDK | 2.9 |
