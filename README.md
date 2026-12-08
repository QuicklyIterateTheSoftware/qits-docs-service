# qits-docs-service

**The environment's reading room**, deployed as the `qits-docs` application. One address where every
documentation site published into this environment can be read, at
`docs.<env>.<domain>/docs/<site>/-/<version>/`. qits-landing-app frames those bundles.

An **environment service**: it is deployed once per environment and reads that environment's own
`qits-artifacts`. It was platform-scoped only because the store was.

A small, stateless Quarkus 3 (Java 25) application that compiles to a **GraalVM native binary**. It
has no database, no ORM, no cache and no state of its own: it resolves a readable URL to a
version-addressed one and streams the bytes qits-artifacts holds.

    ./mvnw verify                                  # no docker, no database, no qits-artifacts
    ./mvnw package && java -jar target/quarkus-app/quarkus-run.jar
    ./mvnw verify -Dnative && ./target/qits-docs

`verify` also launches the packaged artifact: every integration test here is a **userflow story**,
and the six of them are what emit `target/userstories/`, published per release request as the docs site
`@userflows/qits-docs` — into the store this service reads. They need no docker and no running
qits-artifacts (the far side is an in-process stand-in on loopback), but they do need **Maven** to
reach the platform's own repository for the one test-scope jar `qits-userflows`, which is the only
qits dependency this pom has. On a workstation that is the login `qits help guide --for
workstation` sets up (`qits registry-login --configure`): its block in `~/.m2/settings.xml` mirrors
the pom's `qits-maven` repository, so a plain `./mvnw verify` resolves it.
`.qits-maven-settings.xml` is the CI and image build's settings file, not a workstation's.

## Why this exists rather than a path on qits-artifacts

qits-artifacts is the byte plane: it holds a docs bundle exploded into content-addressed blobs and
serves any file of any published version at
`/artifacts/docs/docs/<site>/-/<version>/<path>`. That is a complete, correct API and a poor
address. It has no notion of "the newest version", no opinion about which file is a site's entry
point, and no reason to grow one — an artifact store that started redirecting readers would be
a store with a reading experience welded to it.

So the split is: **the store answers what exists, this service answers what to read.** Everything
this process adds is a redirect or a header, and the section below is the whole of it.

## The routes

| Route | What it does |
| --- | --- |
| `GET /docs/<site>/-/<version>` | 302 → the same path **with a trailing slash** |
| `GET /docs/<site>/-/<version>/` | the bundle's `index.html` |
| `GET /docs/<site>/-/<version>/<path>` | one file, streamed |
| `GET /docs/api/sites` | the catalog, grouped by scope |
| `GET /docs/api/versions?site=<name>` | one site's versions, newest first |

A `<site>` is whatever namespacing the publishing project already uses: `@qits/ui-components` where
there is an npm package, `someproject/somelib` where there is not, up to four segments deep. The
`/-/` between the name and the version is what makes a multi-segment name unambiguous, and it is
**npm's separator, reused deliberately** — `/artifacts/npm/<repo>/<pkg>/-/<file>` has had it all
along. The grammar is byte-for-byte the one qits-artifacts serves under `/artifacts/docs`, so a
version copied out of a release log resolves here by pasting a different prefix in front of it.

### The trailing slash is load-bearing

A documentation bundle refers to its own assets **relatively** — Storybook emits `./assets/…`, and
so does every other generator worth using, which is what makes a bundle location-independent and
therefore publishable as an artifact at all. The cost is that the browser must end up on a
**directory** URL. Serving content at `…/-/2026.807.0` rather than redirecting to
`…/-/2026.807.0/` gives a page that loads and is then blank, with every asset 404ing one level too
high — the least readable failure this service could have. Hence the redirect, and hence
`DocsPathsTest`'s full route matrix.

A bare `/docs/<site>` has no route and answers 404, like any other path no route serves. It used to
redirect to the docs reader, which went with the SPA (qits-3058).

### `latest` is a query, not a pointer

There is no alias table, no `latest` tag and nothing to keep in step. The newest version is the
first element of qits-artifacts' own version list (`/docs/api/versions`), read on every request. A
release becomes the latest the instant its publish lands, and a redeploy of this service loses
nothing because there was nothing to lose.

### Caching is restated here, not passed through

Every URL is version-addressed, so its bytes can never change — but `index.html` is what a `latest`
redirect lands on, and a browser holding it for a year would keep rendering an old release's entry
point after following a redirect to a new one. So the entry point revalidates
(`max-age=0, must-revalidate`) and everything the bundle references, whose names carry a content
hash, is `immutable`. Only this service knows which URL the reader is on, which is why upstream's
header is replaced rather than forwarded.

### Errors are plain text, always

The client is a browser assembling a website, so an HTML error body is exactly what it will render
in place of the page that was asked for — a failed stylesheet would come back looking like a page.
Nothing calls `rc.fail()`, because Quarkus' own failure handler answers with HTML.

**404 and 502 are kept apart on purpose.** 404 means the URL names nothing; 502 means qits-artifacts
could not be asked. Collapsing them sends whoever is debugging to the wrong service, which is the
most expensive wrong answer a component in the middle can give.

## Configuration

| Key | Default | What |
| --- | --- | --- |
| `qits.docs.artifacts-url` | `https://registry.qits.${QITS_DOMAIN}` | the store's **address** — its edge host, no path |
| `qits.docs.connect-timeout` | `PT2S` | |
| `qits.docs.request-timeout` | `PT30S` | bounds the response *head*, not the transfer |

**The address is configured; the path is not.** `/artifacts/docs/docs` is
`DocsUpstream.REPOSITORY_PATH`, composed onto the address in the code that dials it. The split is
who knows what: which host and port qits-artifacts answers on is estate topology, differs per
environment and is the platform's to state, while the docs plane's route and its one repository are
this service's knowledge of its peer's API — as configurable as the `/-/` version separator, which
is to say not at all.

The store's address is **derived** from `QITS_DOMAIN`, which the deployer injects into every
container: it is qits-artifacts' edge host, `https://registry.qits.${QITS_DOMAIN}` (qits-1419,
feature qits-1406 — every service dials its peers at `<label>.qits.<domain>`, never a wire alias).
`QITS_DOMAIN` has no default, so a process without it refuses to start. A per-installation
override would be a deployer setting; see
[`docs/guides/deployment-settings.md`](docs/guides/deployment-settings.md).

**Every read carries this service's own bearer.** The edge refuses an anonymous request on the
store's vhost (`qits.edge.auth.anonymous-read-apps` names no app), so `.config/qits/deployments.yml`
declares `resources: idp:client` and the named oidc client `qits` mints a `qits:system` token from
it (`DocsBearer`, the qits-githost pattern). The mint is pacted against qits-idp in
`pacts/qits-docs-service_qits-idp-service.json` (`IdpConsumerPactTest`, run through the real client
by `IdpTokenMintPactTest`); the client is off under `%dev`, `%test` and the story profile.

*Transitional*: qits-bootstrap's `ComposeTemplate` EXTRAS block may still supply the old
path-bearing `QITS_DOCS_ARTIFACTS_URL`. `DocsUpstream.storeRoot`
therefore appends nothing when the configured URL already carries a path. That branch is deleted
with the block.

qits-ci injects the same store root into a publishing step as `$QITS_DOCS_URL`, from a key of its
own. It stays path-bearing there — a step container is handed a URL to `curl`, not an address to
compose against — so the two are no longer the same *value*, and they are still the same *root*:
the publisher and the reader cannot disagree about where documentation lives.

### Telemetry

Spans, logs and metrics go to qits-observability **through the edge**, at
`https://observability.qits.${QITS_DOMAIN}/observability/api/otel` (epic qits-428; this service was
the first adopter). The exporters are
[`qits-telemetry-core`](https://github.com/QuicklyIterateTheSoftware/qits-integrations-quarkus-javalib)'s
CDI beans, not Quarkus' own: the edge refuses an anonymous POST to the receiver's vhost, and Quarkus'
exporter takes only static headers, so each export instead carries the **`qits` oidc client's
current bearer** — the same client, and the same token, as every read of the store.

| Key | Default | What |
| --- | --- | --- |
| `qits.telemetry.endpoint` | `https://observability.qits.${QITS_DOMAIN}/observability/api/otel` | the OTLP/HTTP base; `/v1/{traces,logs,metrics}` is appended. The library's default, not set here |
| `quarkus.otel.{traces,logs,metrics}.exporter` | `cdi` | spelled out; `cdi` is what makes the SDK take the library's beans |

`qits.observability.url` and `quarkus.otel.exporter.otlp.endpoint`/`.protocol` are **gone**: with
the library on the classpath none of Quarkus' OTLP exporters is built, so they reached nothing.
(qits-bootstrap's compose template still injects `QITS_OBSERVABILITY_URL`; it now maps to no key.)
The SDK is off under `%dev`, `%test` and the story profile, so none of them needs `QITS_DOMAIN` or
the client for telemetry. `telemetry/OtelLogConfigTest` pins the keys; `telemetry/TelemetryExportIT`
boots the packaged artifact (the binary under `-Dnative`) with the SDK on against a loopback idp and
receiver (`telemetry/TelemetryStub`) and asserts a POST carrying `Authorization: Bearer …` to each
of `/v1/traces`, `/v1/logs` and `/v1/metrics`.

No `quarkus.ssl.native`: under Quarkus 3.40.1 that key only adds the `https` **URL** protocol
handler (`--enable-url-protocols=https`), and the exporters' sender is `java.net.http`, which does
not use one — the same client `DocsUpstream` already reads `https://registry.qits.<domain>` with in
the deployed binary.

## Deployment

One published port, and one host of its own: `docs.<env>.<domain>`. The edge serves **the client at
`/`** there and path-routes `/docs/**` to this service from every host on the platform, verbatim —
there is no unprefixed spelling of the machine surface, on `qits-net` either. The segment is a
literal in `DocsPaths` and no config key moves it.

A release's deploy can be held for a person (`qits release-request hold-deploy`, qits-2268). The
held deployment request is then approved (`qits deployments requests approve`) or declined (`qits
deployments requests decline`, qits-2271). A decline ends the release request WITHDRAWN and keeps its
commits off `main`; to ship them again, push a branch made from the release's tag.

Readiness is the stock `/docs/q/health/ready`, and it is stock **deliberately**: this
service has no state whose health could differ from "the process is up", and a check that dialled
qits-artifacts would take this container down for an outage it is designed to survive by answering
502.

> **`q/` and `api/` are reserved out of the site grammar, and that is not tidiness.**
> `q/health/ready` is three perfectly valid site-name segments. Without the lookahead in
> `DocsPaths.NOT_RESERVED`, a readiness probe resolves as a request for a site called
> `q/health/ready`, answers 404, and the deployment's health gate never goes green against a process
> that is running perfectly. Route order would also fix it, and would keep being right exactly until
> someone reordered `DocsRoutes.init` for readability.

## Direct ingress (qits-3260)

`docs.qits.<domain>` is served by the private edge today. With `qits-ingress-core` the service takes
its callers itself, so the edge can leave. Two switches, one release each:

| `deployments.yml` | What happens |
| --- | --- |
| no `tls` key | Plain HTTP on 8080 behind the edge, no gate. |
| `tls: wildcard` (now) | The deployer hands over the platform certificate. At run time the library turns on TLS on 443 (`certificate_reload: restart`), the gate on 8080 and 443, the session gate, CORS, 421 for a TLS request to another name, and a 5 s shutdown delay. The edge still owns the name and proxies to 8080 with the caller's bearer or session cookie, which the gate accepts. |
| `tls: wildcard` and `ingress: direct` | The cutover: qits-dns points the name at the service. Nothing changes inside it. |

**Who reaches what**, as the edge allowed it: health (`/docs/q/health/*`) is open, for the
deployer's probe. Every `/docs` path opens with a bearer (a `qits-platform` JWT, a `qits_tok_`, a
Basic client id and secret) or with the `qits-session` cookie alone
(`qits.ingress.session-paths=/docs/*`): qits-landing-app's docs reader frames a bundle's
`index.html` from this host, and a frame and its files carry only the cookie. A frame with no session
is sent to idp's login; anything else without a credential is 401. No path is anonymous. The service
reads no identity: any credential idp vouches for may read, as behind the edge.

**Callers, proven on 8080 and 443** (`ingress/IngressCallersTest`): the framed bundle and its asset
with the cookie (and their cache headers), the login redirect without it, the catalog with a JWT, a
`qits_tok_` and a Basic client, a page under the domain with CORS, a revoked token, the anonymous
probe, and 421 for another name. The gate's idp calls are in
`pacts/qits-docs-service_qits-idp-service.json`, made by the library's own `IdpCalls` in
`IngressIdpPactTest`.

**What the native image resolves.** A native image reads `application.properties` at ordinal 0;
the JVM build at 250. `ingress/NativeConfigResolutionTest` resolves the configuration the way the
native image does and fails on a line that sets one of the library's keys.

**Revert:** delete `tls: wildcard`, or set `QITS_INGRESS_TLS_ENABLED=false` with `qits deployments
settings set` and deploy again.

## The UI

There is none here. The UI is qits-landing-app, which frames bundles from the `/docs` routes on this
host. The root `/` serves nothing, and a path no route serves answers 404.

A bare site or scope (`/docs/@qits`, `/docs/@qits/ui-components`) is not a bundle path and answers
404 too. `read/` is not reserved out of the site grammar. `q/` and `api/` are.

## User stories

`src/test/java/.../stories/` is this repository's whole integration suite, written as
[userflows](https://github.com/QuicklyIterateTheSoftware/qits-userflows-javalib): each test is a
`@UserStory` method that asserts *and* emits its own documentation — steps, a narrative, and a
**network diagram drawn from traffic that was observed rather than narrated**. `mvn verify`
regenerates `target/userstories/`, and the verify step of `.config/qits/release.yml`'s
release-request phase — the `java-service` archetype's, which this repository does not override —
publishes it once per release-request fold as `@userflows/qits-docs`, which is a site this service
then serves. That step **gates**, like every step of that pipeline: a red story is a red verdict for
the whole fold and holds the request. A reader following the stories
arrives at the stories.

| Story | Category | What it pins |
| --- | --- | --- |
| The catalog groups every published site by its scope | `reading` | the flat list is grouped **here**; the unscoped group; the store asked once — and, because this class drains first, that the boot dialled nothing |
| The branch filter is the store's question, not this service's | `reading` | `?branch=` leaves as `?meta.git.branch.name=`, percent-encoded; filtered-to-nothing is 200 and not 404 |
| A version published a second ago is the one a reader lands on | `reading` | publish → read, end to end: `latest` as a query, the trailing-slash redirect, a bare site is a 404, `ETag` passed through and `Cache-Control` replaced |
| The stories this run publishes are read back through the same door | `reading` | a userflows bundle's `files` and dotted `metadata`, verbatim; the bundle wire three segments deep |
| A store that cannot answer is never an empty shelf | `refusals` | 404 vs 502, and the three different ways a store fails: a status, a payload, and silence |
| The answers that cost the store nothing | `refusals` | the three answers decided from the URL alone — with a live recorder on the store proving it was never dialled |

Three things are worth knowing before adding one:

- **One `@TestProfile` for all of them** (`stories/support/StoryProfile`), because a profile is what
  failsafe launches a process for. Two profiles would be two qits-docs and a diagram whose traffic
  landed in whichever one was running. (`telemetry/TelemetryExportIT` is the one non-story IT, and
  the one second process: it needs the SDK on, which the stories must not have.)
- **The far side is `stories/support/StoryStore`**, a real listener speaking qits-artifacts' docs
  plane — the `/-/` grammar parsed, the `?meta.…` filter honoured, per-file content types and
  ETags, and a `PUT` that really publishes. It replaced a generic recording mock, because every
  property these stories are about lives exactly where a canned-JSON stub cannot go.
- **Nothing narrates an edge.** The incoming half is the framework's shipped RestAssured tap; the
  outgoing half is the store's own access log. A story asserts and notes; it draws nothing.

## The guides bundle

`docs/guides/` holds the platform's **contract pages** — the ones that describe a file kind or a
protocol every repository in the estate has to follow, and therefore belong to no single service.

- `deployment-settings.md` — where a per-installation value lives now that
  `.config/qits/configuration.yml` is gone: code defaults derived from `QITS_ENVIRONMENT`, deployer
  settings (`qits deployments settings`), and the deployment shape in `.config/qits/deployments.yml`.
- `agent-configuration.md` — what a coding-agent session runs as: the session surface, the stored
  per-surface configuration, the document a container is born with, and how harness capabilities are
  discovered. The contract shared by `qits-coding-agents`, both daemons, qits-projects and
  qits-workspaces.

**One file, one page.** The bundle is tarred flat (`-C docs/guides .`), and the client's markdown
renderer reads a flat bundle as one uncategorised page list named for each file — so a new contract
page is a new `.md` at the root of this directory and nothing else. There is no index, no
front-matter and no navigation file to register it in.

`.config/qits/release.yml`'s own `release:` slot — the one thing this repository overrides — tars the
directory at the released tag and submits it as
`@guides/qits-platform`, publish-if-absent (409 is success — docs versions are immutable and releases
replay), the same shape as qits-ci's `@apidocs` publish. The client renders the `@guides` scope with
its existing markdown renderer and addresses the section at `/guides`.

**Why here.** These pages are not this repository's documentation, and the site name says so —
`@guides/qits-platform`, which the client's `siteBelongsToRepository` heuristic deliberately does not
match to `qits-docs-service`, so the Guides section reads empty under this repository's scoped
address and the pages live unscoped where they belong. What this repository contributes is a release
cadence: qits-docs is the reading room, so a contract page ships the moment the thing that renders it
does. Publishing them from any other repository would tie the estate's contracts to an unrelated
service's release schedule.

## Not built yet

- **A native IT.** `mvn verify -Dnative` compiles the binary but nothing yet drives it. The claim
  worth proving that way is that `java.net.http` streaming survives the compile. (The stories above
  would run against it unchanged — the `native` profile launches the same catalogue.)
- **A percent-encoded site name.** `/docs/%40qits/ui-components` does **not** resolve:
  `DocsPaths`' character classes admit no `%`, so it falls past the site route and reaches Quarkus'
  own HTML 404 — the one body shape this service otherwise never produces. No browser or `curl`
  encodes `@` in a path, so nothing real hits it, and it was found only because RestAssured does.
  Worth a decision (decode before matching, or catch the fall-through) rather than a surprise.
- **The telemetry export in a story.** It is the only dial-out besides the store and it is
  disabled in the story profile, exactly as `%dev` and `%test` disable it: an exporter flushes on
  its own schedule and would draw an arrow into whichever diagram happened to be open. It is
  covered instead by `telemetry/TelemetryExportIT`, in a profile (and process) of its own that
  draws no diagram.
- **Anything but Storybook.** Every bundle so far is one, and the reader assumes only that a bundle
  has an `index.html` and refers to its assets relatively. A generator that does neither would need
  the reader to learn something.
