import test from "node:test";
import assert from "node:assert/strict";

import {
  decodeBingRedirect,
  decodeHtmlEntities,
  extractAudioUrls,
  isAudioUrl,
  isPrivateAddress,
  parseBingResults,
  parseDuckDuckGoResults,
  parseGoogleResults,
  sanitizeFilename,
} from "../handler.js";

test("decodeHtmlEntities handles named and numeric entities", () => {
  assert.equal(decodeHtmlEntities("a &amp; b &lt;c&gt; &#39;d&#39; &#x2F;"), "a & b <c> 'd' /");
  assert.equal(decodeHtmlEntities(""), "");
});

test("isAudioUrl matches audio extensions only", () => {
  assert.equal(isAudioUrl("https://example.com/song.mp3"), true);
  assert.equal(isAudioUrl("https://example.com/song.M4A?x=1"), true);
  assert.equal(isAudioUrl("https://example.com/song.flac"), true);
  assert.equal(isAudioUrl("https://example.com/page.html"), false);
  assert.equal(isAudioUrl("not a url"), false);
});

test("isPrivateAddress flags loopback, private and link-local ranges", () => {
  for (const ip of ["127.0.0.1", "10.0.0.5", "172.16.4.1", "192.168.1.1", "169.254.1.1", "::1", "fd00::1"]) {
    assert.equal(isPrivateAddress(ip), true, ip);
  }
  for (const ip of ["8.8.8.8", "1.1.1.1", "2606:4700:4700::1111"]) {
    assert.equal(isPrivateAddress(ip), false, ip);
  }
});

test("sanitizeFilename removes unsafe characters and keeps it bounded", () => {
  assert.equal(sanitizeFilename("../../etc/passwd"), "etc_passwd");
  assert.equal(sanitizeFilename("my song (1).mp3"), "my_song_1_.mp3");
  assert.equal(sanitizeFilename(""), "audio");
});

test("parseGoogleResults extracts /url?q= and direct links, skipping Google hosts", () => {
  const html = `
    <a href="/url?q=https://example.com/article&amp;sa=U">Example</a>
    <a href="https://direct.example.org/page">Direct</a>
    <a href="https://www.google.com/preferences">Settings</a>
    <a href="/url?q=https://example.com/article#section">Dup</a>
  `;
  assert.deepEqual(parseGoogleResults(html), [
    "https://example.com/article",
    "https://direct.example.org/page",
  ]);
});

test("parseDuckDuckGoResults unwraps uddg redirect links", () => {
  const html = `
    <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fpost&amp;rut=abc">Post</a>
    <a class="result__a" href="https://plain.example.net/x">Plain</a>
    <a class="other" href="https://ignored.example.com/">Ignored</a>
  `;
  assert.deepEqual(parseDuckDuckGoResults(html), [
    "https://example.com/post",
    "https://plain.example.net/x",
  ]);
});

test("decodeBingRedirect unwraps ck/a base64 links", () => {
  const wrapped =
    "https://www.bing.com/ck/a?!&&p=abc&u=a1aHR0cHM6Ly9leGFtcGxlLmNvbS9yZXN1bHQ_eD0x&ntb=1";
  assert.equal(decodeBingRedirect(wrapped), "https://example.com/result?x=1");
  assert.equal(decodeBingRedirect("https://example.com/plain"), "https://example.com/plain");
  assert.equal(decodeBingRedirect("https://www.bing.com/search?q=x"), null);
});

test("parseBingResults extracts and decodes b_algo result links", () => {
  const html = `
    <li class="b_algo" data-id iid=SERP.1>
      <h2><a target="_blank" href="https://www.bing.com/ck/a?!&&u=a1aHR0cHM6Ly9leGFtcGxlLmNvbS9yZXN1bHQ_eD0x&ntb=1">Example</a></h2>
    </li>
    <li class="b_algo" data-id iid=SERP.2>
      <h2><a href="https://direct.example.net/page">Direct</a></h2>
    </li>
  `;
  assert.deepEqual(parseBingResults(html), [
    "https://example.com/result?x=1",
    "https://direct.example.net/page",
  ]);
});

test("extractAudioUrls finds audio, source, meta, json-ld and link audio", () => {
  const html = `
    <audio src="/media/intro.mp3"></audio>
    <audio><source src="https://cdn.example.com/track.ogg" type="audio/ogg"></audio>
    <meta property="og:audio" content="https://cdn.example.com/og.wav">
    <script type="application/ld+json">{"@type":"AudioObject","contentUrl":"https:\\/\\/cdn.example.com\\/ld.flac"}</script>
    <a href="relative/clip.m4a">download</a>
    <a href="relative/page.html">not audio</a>
    <audio src="/media/intro.mp3"></audio>
  `;
  const found = extractAudioUrls(html, "https://example.com/blog/post");
  assert.deepEqual(
    found.map((entry) => entry.url),
    [
      "https://example.com/media/intro.mp3",
      "https://cdn.example.com/track.ogg",
      "https://cdn.example.com/og.wav",
      "https://cdn.example.com/ld.flac",
      "https://example.com/blog/relative/clip.m4a",
    ]
  );
  assert.equal(found[0].source, "audio");
  assert.equal(found[1].source, "source");
  assert.equal(found[2].source, "meta");
  assert.equal(found[3].source, "json-ld");
  assert.equal(found[4].source, "link");
});
