package eu.wohlben.qits.docs.ingress;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.vertx.core.http.HttpMethod;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * qits-docs' callers through the gate (qits-3260), on 8080 (where the edge proxies, and the
 * deployer probes) and on 443 (where a caller lands after the cutover). Behind the edge every path
 * on this host needed a bearer or a live {@code qits-session} cookie, and nothing was anonymous;
 * the gate keeps exactly that:
 *
 * <ul>
 *   <li><b>qits-landing-app's docs reader</b> frames a Storybook bundle's {@code index.html} from
 *       this host ({@code PlatformOrigins.api('docs')}), and the frame loads the bundle's files. A
 *       frame carries the session cookie alone: session path {@code /docs/*}.
 *   <li><b>A machine</b> (the {@code qits} CLI, an agent, a service) reading the catalog under
 *       {@code /docs/api}: a JWT, a {@code qits_tok_} introspected at idp, or a Basic client id and
 *       secret spent at idp.
 *   <li><b>A page under the domain</b> reading the catalog with its bearer: CORS, as the edge
 *       answered it.
 *   <li><b>The deployer's probe</b>: {@code /docs/q/health/ready}, with no credential.
 * </ul>
 *
 * <p>The far side is {@link IngressStore}, a stand-in for qits-artifacts' docs plane, so a request
 * the gate lets through gets the bytes and the cache header a reader really gets.
 */
@QuarkusTest
@TestProfile(DirectIngressProfile.class)
class IngressCallersTest extends IngressCallers {

  private static final String BUNDLE =
      "/docs/" + IngressStore.SITE + "/-/" + IngressStore.VERSION + "/";

  private static final String ENTRY = BUNDLE + IngressStore.ENTRY;

  private static final String ASSET = BUNDLE + IngressStore.ASSET;

  private static final String CATALOG = "/docs/api/sites";

  /** What a browser sends when it loads a page into a frame. */
  private static Map<String, String> frame(Map<String, String> headers) {
    return with(headers, "Sec-Fetch-Mode", "navigate", "Sec-Fetch-Dest", "iframe");
  }

  /** What a browser sends for a frame's script or stylesheet. */
  private static Map<String, String> subresource(Map<String, String> headers) {
    return with(headers, "Sec-Fetch-Mode", "no-cors", "Sec-Fetch-Dest", "script");
  }

  @Test
  void theDocsReaderFramesABundleWithTheSessionCookie() throws Exception {
    stubSession();
    Map<String, String> cookie = headers("Cookie", SESSION, "Referer", LANDING + "/");
    for (boolean ssl : PORTS) {
      Answer entry = send(ssl, HttpMethod.GET, ENTRY, frame(cookie));
      assertEquals(200, entry.status(), port(ssl) + ": " + entry.text());
      assertTrue(entry.text().equals(IngressStore.ENTRY_BODY), port(ssl) + ": " + entry.text());
      assertEquals(
          "public, max-age=0, must-revalidate", entry.headers().get("Cache-Control"), port(ssl));

      Answer asset = send(ssl, HttpMethod.GET, ASSET, subresource(cookie));
      assertEquals(200, asset.status(), port(ssl) + ": " + asset.text());
      assertEquals(
          "public, max-age=31536000, immutable", asset.headers().get("Cache-Control"), port(ssl));

      // The version without its trailing slash still redirects, decided before the store is asked.
      Answer bare =
          send(ssl, HttpMethod.GET, BUNDLE.substring(0, BUNDLE.length() - 1), frame(cookie));
      assertEquals(302, bare.status(), port(ssl));
      assertTrue(bare.headers().get("Location").endsWith(BUNDLE), port(ssl));
    }
  }

  @Test
  void aFrameWithoutASessionIsSentToTheLoginAndItsFilesAreRefused() throws Exception {
    for (boolean ssl : PORTS) {
      Answer entry = send(ssl, HttpMethod.GET, ENTRY, frame(Map.of()));
      assertEquals(302, entry.status(), port(ssl) + ": " + entry.text());
      assertTrue(
          entry.headers().get("Location").contains("/idp/login"),
          String.valueOf(entry.headers().get("Location")));
      assertEquals(401, send(ssl, HttpMethod.GET, ASSET, subresource(Map.of())).status());
    }
  }

  @Test
  void aMachineReadsTheCatalogWithAJwt() throws Exception {
    for (boolean ssl : PORTS) {
      Answer answer = send(ssl, HttpMethod.GET, CATALOG, bearer(jwt("qits:agent")));
      assertEquals(200, answer.status(), port(ssl) + ": " + answer.text());
      assertTrue(answer.text().contains(IngressStore.SITE), answer.text());
    }
  }

  @Test
  void aCommissionedTokenIsIntrospected() throws Exception {
    stubIntrospection("qits:agent");
    for (boolean ssl : PORTS) {
      Answer answer = send(ssl, HttpMethod.GET, CATALOG, bearer("qits_tok_agent-0001"));
      assertEquals(200, answer.status(), port(ssl) + ": " + answer.text());
    }
  }

  @Test
  void aBasicClientIdAndSecretIsSpentAtIdp() throws Exception {
    stubGrant("qits:system");
    for (boolean ssl : PORTS) {
      Answer answer = send(ssl, HttpMethod.GET, CATALOG, basic("dev-qits-ci:ci-secret"));
      assertEquals(200, answer.status(), port(ssl) + ": " + answer.text());
    }
  }

  @Test
  void aPageUnderTheDomainReadsTheCatalogWithCors() throws Exception {
    for (boolean ssl : PORTS) {
      Answer preflight =
          send(
              ssl,
              HttpMethod.OPTIONS,
              CATALOG,
              headers(
                  "Origin", LANDING,
                  "Access-Control-Request-Method", "GET",
                  "Access-Control-Request-Headers", "authorization"));
      assertEquals(204, preflight.status(), port(ssl));
      assertEquals(LANDING, preflight.headers().get("Access-Control-Allow-Origin"), port(ssl));
      Answer answer =
          send(ssl, HttpMethod.GET, CATALOG, with(bearer(jwt("qits:admin")), "Origin", LANDING));
      assertEquals(200, answer.status(), port(ssl) + ": " + answer.text());
      assertEquals(LANDING, answer.headers().get("Access-Control-Allow-Origin"), port(ssl));
    }
  }

  @Test
  void onlyHealthIsAnonymous() throws Exception {
    for (boolean ssl : PORTS) {
      assertEquals(
          200, send(ssl, HttpMethod.GET, "/docs/q/health/ready", Map.of()).status(), port(ssl));
      Answer refused = send(ssl, HttpMethod.GET, CATALOG, Map.of());
      assertEquals(401, refused.status(), port(ssl));
      assertTrue(
          refused.headers().get("WWW-Authenticate").startsWith("Bearer"),
          String.valueOf(refused.headers().getAll("WWW-Authenticate")));
      assertEquals(401, send(ssl, HttpMethod.GET, "/docs/q/openapi", Map.of()).status());
      assertEquals(401, send(ssl, HttpMethod.GET, "/", Map.of()).status());
    }
  }

  @Test
  void aRevokedTokenIsRefused() throws Exception {
    idp.service().stub("POST", "/idp/api/tokens/introspect", 404, Map.of());
    for (boolean ssl : PORTS) {
      assertEquals(
          401,
          send(ssl, HttpMethod.GET, CATALOG, bearer("qits_tok_deleted-0001")).status(),
          port(ssl));
    }
  }

  @Test
  void aTlsRequestForAnotherNameIs421() throws Exception {
    assertEquals(
        421,
        send(true, HttpMethod.GET, "/docs/q/health/ready", Map.of(), null, "ci.qits.example.test")
            .status());
  }
}
