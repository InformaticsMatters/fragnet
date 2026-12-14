# CLAUDE.md

Fragment network back-end services from Informatics Matters. See [architecture.md](architecture.md)
for how the pieces fit together.

## Modules
- `fragnet-search`: Camel 4 REST API over Neo4j plus RDKit, packaged as a WAR on Tomcat 10.1.
  It does its own Keycloak JWT auth.
- `fragnet-depict`: CDK depiction servlets, packaged as a WAR on Tomcat 10.1. No auth.
- `cdk-depict`: CDK depiction library and CLI, also used as a Squonk Data Manager job.

## Build and test
```sh
./gradlew build                       # compile + unit tests (JDK 21 is fetched via foojay if missing)
./gradlew buildDockerImages -x test   # what CI runs; builds squonk/fragnet-search, -depict, cdk-depict
./gradlew :fragnet-search:test --tests 'org.squonk.fragnet.security.*'   # auth specs (31), no RDKit/Neo4j needed
docker-compose up                     # test Neo4j (small data set) + both services on :8080 / :8090
```
- RDKit-dependent tests run only when `RDBASE` points at an RDKit build that has the Java
  wrappers. Without it they are skipped.
- `SuppliersQuerySpec` fails locally because its Neo4j test container has no port mapping. This
  is an existing failure.
- Tests are Spock (Groovy) under `src/test/groovy`.
- Use the curl examples in `docker-compose.yml` for manual endpoint checks.

## Things that will bite you
- **Java 21 everywhere.** `lib/rdkit/org.RDKit.jar` is Java 21 bytecode, extracted from
  `informaticsmatters/rdkit-tomcat-debian:<tag>`. If you bump `rdkitTomcatImage` in
  `fragnet-search/build.gradle`, replace that jar with the one from the new image
  (`/rdkit/gmwrapper/org.RDKit.jar`).
- **Keep the RDKit jar bundled in the WAR**, rather than making it `compileOnly`. The JNI library
  and its classes must load in the same webapp classloader.
- **Native libraries come from the RDKit base image.** `libGraphMolWrap.so` needs every library it
  links against to be in the image, including `libexpat1` (added in docker-rdkit#9). If a new
  RDKit image tag gives `UnsatisfiedLinkError`, check with
  `ldd /rdkit/gmwrapper/libGraphMolWrap.so | grep "not found"` and fix it in docker-rdkit,
  not here.
- **Jakarta, not javax.** Use `jakarta.servlet` and `jakarta.validation`. There is no CDI or Weld.
  `FragnetCamelListener` wires everything, and the route builders take `GraphDB` in their
  constructors.
- **Camel 4 REST DSL** has no inline `.route()`. Each REST verb does `.to("direct:x")`, and a
  matching `from("direct:x")` route holds the logic. Follow this pattern for new endpoints.
- **Auth must keep failing closed.** No `keycloak.json` means authentication is off, but a present
  and broken one must stop the webapp. Do not weaken this, and never add paths to the filter's
  `public-paths` without a reason. Only `/rest/ping`, `/rest/metrics` and `OPTIONS` are open.
- **External interface is a contract.** The UI and fragnet-ansible depend on the URLs, JSON
  shapes, the 401/403 behaviour and the principal (the token's `sub`). Compare old and new images
  before changing any of them.
- **Known behaviour, don't "fix" by accident:**
  - `/rest/api-doc` is OpenAPI 3.
  - `POST /v2/search/expand` with SMILES returns 500 (this also happened before Camel 4).
  - fragnet-depict only sends the CORS `Access-Control-Allow-Origin` header when the request has
    an `Origin` header.

## Deployment coupling (fragnet-ansible)
- fragnet-ansible (a separate repo, role `fragnet`) deploys these images.
- From image **0.7.0** on, it must mount only `WEB-INF/keycloak.json` and `logging.properties`.
- For older tags it also mounts the old Keycloak adapter files (`context.xml`, `web.xml` and
  `server.xml`). That choice is controlled by `fs_search_legacy_keycloak_adapter`.
- Mounting those old files over a new image stops it from starting.
- Before changing how config or auth is loaded, check the role's templates.

## CI / release
- Pushing to `master` builds and pushes `latest`, then triggers the AWX `-staging-` templates.
- An official tag `N.N[.N]` pushes `stable` and the tag, then triggers production.
- The AWX triggers use `informaticsmatters/trigger-awx-action@v4`. Older versions of the action
  are broken.
- The depict trigger's `awx/im-main` environment points to a hostname that no longer resolves.
  Search, through `awx/dls-dev`, works.
- Maven Central sometimes returns 429 in CI. Re-run the job before debugging.
- Versioning: master carries `X.Y.Z-SNAPSHOT` in the root `build.gradle`. To release, drop the
  suffix, then commit and tag. See the README.
