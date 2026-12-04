package eu.wohlben.qits.docs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * The route grammar, as plain JUnit — no Quarkus, because this is a property of the regexes and the
 * cases that matter are cheap to be exhaustive about.
 *
 * <p>The load-bearing case is {@link #theReadingSpellingsDoNotOverlap}. Three routes share a prefix
 * and differ only by a trailing slash or by the {@code /-/} marker, so getting one wrong does not
 * produce an error — it produces a route that quietly answers for another, and the symptom is a
 * documentation page that redirects in a loop or serves an index where a file was asked for.
 */
class DocsPathsTest {

  @Test
  void aSiteNameMayBeScopedOrNested() {
    assertEquals(
        "@qits/ui-components",
        group(DocsPaths.VERSION_ROOT, "/docs/@qits/ui-components/-/1", "name"));
    assertEquals("ui-components", group(DocsPaths.VERSION_ROOT, "/docs/ui-components/-/1", "name"));
    assertEquals(
        "someproject/somelib",
        group(DocsPaths.VERSION_ROOT, "/docs/someproject/somelib/-/1", "name"));
    assertFalse(
        matches(DocsPaths.VERSION_ROOT, "/docs/a/b/c/d/e/-/1"), "five segments is past the cap");
  }

  @Test
  void aVersionPathSplitsIntoNameAndVersion() {
    String root = "/docs/@qits/ui-components/-/2026.807.0";
    assertEquals("@qits/ui-components", group(DocsPaths.VERSION_ROOT, root, "name"));
    assertEquals("2026.807.0", group(DocsPaths.VERSION_ROOT, root, "version"));

    String file = root + "/assets/iframe-BPG5Eshk.js";
    assertEquals("2026.807.0", group(DocsPaths.FILE, file, "version"));
    assertEquals("assets/iframe-BPG5Eshk.js", group(DocsPaths.FILE, file, "path"));
  }

  @Test
  void theReadingSpellingsDoNotOverlap() {
    String site = "/docs/@qits/ui-components";
    String siteSlash = site + "/";
    String root = site + "/-/2026.807.0";
    String rootSlash = root + "/";
    String file = rootSlash + "index.html";

    // Each matches its own route and no other. Written as a full matrix rather than spot checks,
    // because what breaks here breaks as one route silently answering for another. A bare site,
    // with
    // or without its slash, matches none: it has no route and answers 404.
    for (String bare : new String[] {site, siteSlash}) {
      assertFalse(matches(DocsPaths.VERSION_ROOT, bare));
      assertFalse(matches(DocsPaths.VERSION_INDEX, bare));
      assertFalse(matches(DocsPaths.FILE, bare));
    }

    assertTrue(matches(DocsPaths.VERSION_ROOT, root));
    assertFalse(matches(DocsPaths.VERSION_INDEX, root));
    assertFalse(matches(DocsPaths.FILE, root));

    assertTrue(matches(DocsPaths.VERSION_INDEX, rootSlash));
    assertFalse(matches(DocsPaths.VERSION_ROOT, rootSlash));
    assertFalse(matches(DocsPaths.FILE, rootSlash), "there is no file after the slash");

    assertTrue(matches(DocsPaths.FILE, file));
    assertFalse(matches(DocsPaths.VERSION_INDEX, file));
    assertFalse(matches(DocsPaths.VERSION_ROOT, file));
  }

  @Test
  void theMachineSurfaceIsNotASite() {
    // `q/` and `api/` are reserved out of the name grammar, so no bundle route can claim the
    // framework root or the catalog, however a path under them is spelled.
    assertFalse(matches(DocsPaths.FILE, "/docs/q/health/-/1.0.0/x"));
    assertFalse(matches(DocsPaths.VERSION_ROOT, "/docs/api/sites/-/1.0.0"));

    // The reservation is exactly two prefixes and does not leak into ordinary names.
    assertTrue(matches(DocsPaths.VERSION_ROOT, "/docs/quarkus-things/-/1"), "q is not q/");
    assertTrue(matches(DocsPaths.VERSION_ROOT, "/docs/apiary/-/1"));
    assertTrue(matches(DocsPaths.VERSION_ROOT, "/docs/@qits/api/-/1"), "reserved only at the root");
    assertTrue(matches(DocsPaths.VERSION_ROOT, "/docs/read/@qits/ui-components/-/1"));
  }

  @Test
  void everyGroupIsNamedOrNonCapturing() {
    // vertx-web compares Matcher.groupCount() against the named groups it scraped from the pattern
    // and falls back to positional param0..paramN when they disagree — so ONE bare (...) anywhere
    // in
    // these patterns breaks pathParam("name") on that route, at runtime, silently. This grammar is
    // the one most at risk of it: NAME nests a repeated group inside a named one.
    assertGroupsAllNamed(DocsPaths.VERSION_ROOT, 2);
    assertGroupsAllNamed(DocsPaths.VERSION_INDEX, 2);
    assertGroupsAllNamed(DocsPaths.FILE, 3);
  }

  private static void assertGroupsAllNamed(String regex, int expectedNamed) {
    long named = Pattern.compile("\\(\\?<[a-zA-Z][a-zA-Z0-9]*>").matcher(regex).results().count();
    assertEquals(expectedNamed, named, "named group count changed in: " + regex);
    assertEquals(
        expectedNamed,
        Pattern.compile(regex).matcher("").groupCount(),
        "a bare capturing group crept into: " + regex);
  }

  private static boolean matches(String regex, String path) {
    return Pattern.compile(regex).matcher(path).matches();
  }

  private static String group(String regex, String path, String group) {
    Matcher matcher = Pattern.compile(regex).matcher(path);
    assertTrue(matcher.matches(), regex + " did not match " + path);
    return matcher.group(group);
  }
}
