package eu.wohlben.qits.docs.ingress;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * A stand-in for qits-artifacts' docs plane, for the gate tests (qits-3260): one Storybook bundle
 * and the catalog that names it, as fixed text. The stories' {@code StoryStore} encodes its answers
 * with Vert.x' JSON codec, which does not load when the store starts inside a {@code @QuarkusTest}
 * profile; this one needs no codec.
 *
 * <p>The port is a system property, because Quarkus builds the profile in more than one class
 * loader, and each would otherwise start a store of its own.
 */
final class IngressStore {

  static final String SITE = "@qits/ui-components";

  static final String VERSION = "2026.829.0";

  static final String ENTRY = "index.html";

  static final String ASSET = "assets/main-a1b2c3d4.js";

  static final String ENTRY_BODY = "<!doctype html><title>ui-components</title>";

  private static final String ROOT = "/artifacts/docs/docs";

  private static final String PORT_PROPERTY = "qits.docs.test.ingress-store.port";

  private static final Map<String, String[]> ANSWERS =
      Map.of(
          ROOT,
          new String[] {
            "application/json",
            "{\"sites\":[{\"name\":\""
                + SITE
                + "\",\"versionCount\":1,\"latestVersion\":\""
                + VERSION
                + "\"}]}"
          },
          ROOT + "/" + SITE + "/-/" + VERSION + "/" + ENTRY,
          new String[] {"text/html", ENTRY_BODY},
          ROOT + "/" + SITE + "/-/" + VERSION + "/" + ASSET,
          new String[] {"text/javascript", "export const workbench = 'ui-components';\n"});

  private IngressStore() {}

  /** The store's address, started once per JVM. */
  static synchronized String address() {
    String port = System.getProperty(PORT_PROPERTY);
    if (port == null) {
      HttpServer server;
      try {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
      server.createContext(
          "/",
          exchange -> {
            String[] answer = ANSWERS.get(exchange.getRequestURI().getPath());
            byte[] body =
                (answer == null ? "not found" : answer[1]).getBytes(StandardCharsets.UTF_8);
            exchange
                .getResponseHeaders()
                .set("Content-Type", answer == null ? "text/plain" : answer[0]);
            exchange.sendResponseHeaders(answer == null ? 404 : 200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
              out.write(body);
            }
          });
      server.start();
      port = String.valueOf(server.getAddress().getPort());
      System.setProperty(PORT_PROPERTY, port);
    }
    return "http://127.0.0.1:" + port;
  }
}
