package eu.wohlben.qits.docs;

import eu.wohlben.qits.pact.consumer.ConsumerPact;
import eu.wohlben.qits.pact.consumer.GoldenInteraction;
import eu.wohlben.qits.pact.consumer.GoldenMasters;
import eu.wohlben.qits.pact.consumer.Trigger;
import org.junit.jupiter.api.Test;

/**
 * <b>The consumer pact against qits-idp</b> (qits-1419), {@code
 * pacts/qits-docs-service_qits-idp-service.json}: the client-credentials mint of the named client
 * {@code qits} — {@code POST /idp/token} with HTTP Basic, {@code grant_type=client_credentials} and
 * {@code audience=qits-platform} — recorded by qits-idp as {@code issueToken} in {@value
 * #A_SERVICE_CLIENT_CALLING_ITS_PEERS}. qits-githost-service's row of the same name, copied.
 *
 * <p><b>No tenant rows</b>: this service has no oidc tenant, so it never reads the discovery
 * document or the keys through quarkus-oidc. {@link DocsBearer} spends the token on every read of
 * qits-artifacts, so those reads are the mint row's trigger. {@link IdpTokenMintPactTest} runs it
 * through the real oidc client, because the client only exists inside the application; {@code
 * -Dgolden.update=true} rewrites the file.
 *
 * <p><b>The gate's rows</b> (qits-3260), made only with {@code tls: wildcard}: a caller's Basic
 * client id and secret spent as it came, a {@code qits_tok_} value introspected with this service's
 * own client, and a {@code qits-session} cookie on a session path (every {@code /docs} path).
 * {@link IngressIdpPactTest} makes them with qits-ingress-core's own {@code IdpCalls}.
 */
class IdpConsumerPactTest {

  static {
    // pact-jvm reports usage metrics over the network unless told not to; a test never should.
    System.setProperty("pact_do_not_track", "true");
  }

  static final GoldenMasters IDP = GoldenMasters.of("qits-idp-service", "qits-idp");

  /** The qits-idp state that records the client-credentials mint of a service client. */
  static final String A_SERVICE_CLIENT_CALLING_ITS_PEERS = "a service client calling its peers";

  /** The mint, caused by whichever read of qits-artifacts needs a bearer first. */
  static final GoldenInteraction MINT =
      GoldenInteraction.of(
              Trigger.of("call", "call", "DocsUpstream (every read of qits-artifacts)"),
              A_SERVICE_CLIENT_CALLING_ITS_PEERS,
              "issueToken")
          .header("Authorization", "{authorization}")
          .consumes("access_token", "expires_in");

  /** A caller's Basic client id and secret, relayed verbatim to {@code POST /idp/token}. */
  static final GoldenInteraction GRANT =
      GoldenInteraction.of(
              Trigger.of("call", "call", "qits-ingress-core's gate (a Basic client id and secret)"),
              "a service client with the system role",
              "issueToken")
          .header("Authorization", "{authorization}")
          .consumes("access_token");

  /** A {@code qits_tok_} value, asked about with this service's own client. */
  static final GoldenInteraction INTROSPECT =
      GoldenInteraction.of(
              Trigger.of("call", "call", "qits-ingress-core's gate (a qits_tok_ value)"),
              "a commissioned token",
              "introspectToken")
          .header("Authorization", "{authorization}")
          .consumes("accessToken", "expiresIn");

  /** idp's refusal of a deleted token: only the status is read. */
  static final GoldenInteraction INTROSPECT_REFUSED =
      GoldenInteraction.of(
              Trigger.of("call", "call", "qits-ingress-core's gate (a deleted qits_tok_ value)"),
              "a commissioned token that was deleted",
              "introspectToken")
          .header("Authorization", "{authorization}");

  /** A browser's {@code qits-session} cookie on a session path: a framed bundle and its files. */
  static final GoldenInteraction SESSION =
      GoldenInteraction.of(
              Trigger.of("call", "call", "qits-ingress-core's session gate (a session cookie)"),
              "a signed-in person",
              "introspectSession")
          .header("Authorization", "{authorization}")
          .consumes("userId", "expiresAt");

  /** idp's answer for a session it does not know: only the status is read. */
  static final GoldenInteraction SESSION_REFUSED =
      GoldenInteraction.of(
              Trigger.of("call", "call", "qits-ingress-core's session gate (an unknown cookie)"),
              "no session with the given token",
              "introspectSession")
          .header("Authorization", "{authorization}");

  static final ConsumerPact PACT =
      ConsumerPact.of(
          ArtifactsContract.CONSUMER,
          IDP,
          MINT,
          GRANT,
          INTROSPECT,
          INTROSPECT_REFUSED,
          SESSION,
          SESSION_REFUSED);

  @Test
  void theCommittedPactIsWhatTheRowsWrite() {
    PACT.assertEveryInteractionCarriesBothReferences();
    PACT.compareOrWritePactFile();
  }
}
