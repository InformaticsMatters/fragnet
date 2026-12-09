# Fragnet

![build and push latest](https://github.com/InformaticsMatters/fragnet/workflows/build%20and%20push%20latest/badge.svg)
![build](https://github.com/InformaticsMatters/fragnet/workflows/build/badge.svg)
![build and push tag](https://github.com/InformaticsMatters/fragnet/workflows/build%20and%20push%20tag/badge.svg)
![build and push latest](https://github.com/InformaticsMatters/fragnet/workflows/build%20and%20push%20stable/badge.svg)

[![Build Status](https://travis-ci.com/InformaticsMatters/fragnet.svg?branch=master)](https://travis-ci.com/InformaticsMatters/fragnet)

![GitHub tag (latest SemVer)](https://img.shields.io/github/tag/informaticsmatters/fragnet)
[![project](https://img.shields.io/badge/Clubhouse%20Project-Fragnet%20Search-5000d2)](https://app.clubhouse.io/informaticsmatters/project/161)

![GitHub](https://img.shields.io/github/license/informaticsmatters/fragnet)

Fragment network tooling from Informatics Matters.
This is primarily Java based tooling using RDKit and the Neo4j graph database
and is the underlying service used by the Fragnet UI application.

Current components:

1. [fragnet-search](fragnet-search/) - fragment network query REST web service.
2. [fragnet-depict](fragnet-depict/) - Depicting smiles as SVG.
3. [orchestration](orchestration/) - legacy orchestration of fragnet-search to AWS.

For more information see:

* [Talk at 2018 RDKit UGM](https://github.com/rdkit/UGM_2018/blob/master/Lightning/tim_dudgeon_fragment-network.pdf).
* [Informatics Matters website](https://www.informaticsmatters.com/pages/fragment_network.html)
* [Fragnet Search application](https://fragnet.informaticsmatters.com/)

## Building and deploying (CI)
The project containers are built automatically using GitHub Actions
(see the project workflows in `.github/workflows` for details of the build).

- `latest` images pushed to Docker Hub for each change on the master branch.
- Tagged releases are built and pushed to  Docker hub, with `stable` images also
  produced when the release is _official_ (i.e. of the form `N.N[.N]`).

Deployment to the designated **staging** site is AUTOMATIC and occurs for every
change to Master.

Deployment to the designated **production** site is AUTOMATIC and occurs for
every _official_ tag (i.e. of the form `N.N[.N]`).

## Building (developer)
Run the buildDockerImages target  to build the container images `./gradlew buildDockerImages`.
This builds two Docker images running Tomcat and deploys the war files
for fragnet-search and fragnet-depict. These container images are `squonk/fragnet-search` and `squonk/fragnet-depict`.

fragnet-search is built with Java 21 (Camel 4, Tomcat 10.1). Gradle downloads a suitable JDK
automatically if one is not installed (see the toolchain in `fragnet-search/build.gradle`).

### Authentication (fragnet-search)
fragnet-search validates Keycloak bearer tokens itself, using a servlet filter
(`org.squonk.fragnet.security.KeycloakBearerFilter`). The Keycloak Tomcat adapter
is no longer used. Authentication is **disabled** unless a Keycloak configuration is provided,
which is what happens when you run the image as is (e.g. with docker-compose).

To enable it provide a `keycloak.json` file (the same format as was used by the Keycloak adapter)
at `/usr/local/tomcat/webapps/fragnet-search/WEB-INF/keycloak.json` (e.g. by mounting it),
or set the `FRAGNET_KEYCLOAK_CONFIG` environment variable to the path of the file:

```json
{
  "realm": "squonk",
  "bearer-only": true,
  "auth-server-url": "https://squonk.it/auth",
  "realm-public-key": "MIIBIjANBgkqh...",
  "ssl-required": "external",
  "resource": "fragnet-search-api",
  "confidential-port": 0
}
```

If `realm-public-key` is omitted the realm's signing keys are fetched from Keycloak
(`<auth-server-url>/realms/<realm>/protocol/openid-connect/certs`).
Requests then need a valid token (`Authorization: Bearer <token>`) with the `fragnet-search`
realm role. The exceptions are `/rest/ping`, `/rest/metrics` and `OPTIONS` requests.
The user name reported by the service is the token's `sub` claim, unless `principal-attribute`
is set (e.g. to `preferred_username`).

You no longer need to provide (or mount) a `web.xml` or a `META-INF/context.xml` to enable
authentication. Doing so with the old Keycloak adapter configuration will prevent the
application from starting.

Test the container using the [docker-compose.yml](docker-compose.yml)
file:

    docker-compose up

This uses a sample Neo4j database with a small amount of data. It takes a short time to initialise.

## Official deployments
Official deployments (to Kubernetes) use AWX and our [fragnet-ansible]
playbooks.

## Image versions
Official image versions are defined by and obtained from repository tags,
passed on the Travis build process through the `FRAGNET_IMAGE_TAG` environment
variable. This variable over-rides any built-in default present in the
gradle build (see below)...
 
The application version is defined in `build.gradle`'s `version` string.

During active development the version number (on the master branch)
is typically the next anticipated formal release and **must** have a
`-SNAPSHOT` suffix.

**BEFORE** making and pushing a *formal* release you **must**: -
1.  Remove the `-SNAPSHOT` suffix
1.  Adjust the version number accordingly (if required)
1.  Commit the change to Git
1.  Tag the Git repository using the chosen version number

**AFTER** making a formal release your next actions are to: -
1.  Increment the version number
1.  Append the `-SNAPSHOT` suffix
1.  Commit your change to Git

---

[awx server]: https://awx.informaticsmatters.org
[fragnet-ansible]: https://github.com/InformaticsMatters/fragnet-ansible
