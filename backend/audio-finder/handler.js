import dns from "node:dns/promises";
import net from "node:net";
import path from "node:path";
import fs from "node:fs/promises";
import { createReadStream, createWriteStream } from "node:fs";
import { Readable, Transform } from "node:stream";
import { pipeline } from "node:stream/promises";

const USER_AGENT =
  "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";

const AUDIO_EXTENSIONS = new Set([
  ".mp3", ".m4a", ".aac", ".ogg", ".oga", ".opus", ".wav", ".flac", ".weba", ".mid", ".midi",
]);

const EXTENSION_BY_TYPE = {
  "audio/mpeg": ".mp3",
  "audio/mp3": ".mp3",
  "audio/mp4": ".m4a",
  "audio/x-m4a": ".m4a",
  "audio/aac": ".aac",
  "audio/ogg": ".ogg",
  "audio/opus": ".opus",
  "audio/wav": ".wav",
  "audio/x-wav": ".wav",
  "audio/wave": ".wav",
  "audio/flac": ".flac",
  "audio/x-flac": ".flac",
  "audio/webm": ".weba",
};

const CONTENT_TYPE_BY_EXTENSION = {
  ".mp3": "audio/mpeg",
  ".m4a": "audio/mp4",
  ".aac": "audio/aac",
  ".ogg": "audio/ogg",
  ".oga": "audio/ogg",
  ".opus": "audio/opus",
  ".wav": "audio/wav",
  ".flac": "audio/flac",
  ".weba": "audio/webm",
  ".mid": "audio/midi",
  ".midi": "audio/midi",
};

const FETCH_TIMEOUT_MS = 15_000;
const MAX_PAGE_BYTES = 5 * 1024 * 1024;
const DEFAULT_MAX_AUDIO_BYTES = 50 * 1024 * 1024;
const MAX_REDIRECTS = 6;
const RATE_LIMIT_WINDOW_MS = 60_000;
const RATE_LIMIT_MAX_REQUESTS = 60;

const ipCounters = new Map();

function checkRateLimit(ip) {
  const now = Date.now();
  if (ipCounters.size > 5000) {
    for (const [key, val] of ipCounters) {
      if (now > val.resetAt) ipCounters.delete(key);
    }
  }
  const entry = ipCounters.get(ip);
  if (!entry || now > entry.resetAt) {
    ipCounters.set(ip, { count: 1, resetAt: now + RATE_LIMIT_WINDOW_MS });
    return true;
  }
  if (entry.count >= RATE_LIMIT_MAX_REQUESTS) return false;
  entry.count += 1;
  return true;
}

export function decodeHtmlEntities(input) {
  if (!input) return "";
  return String(input)
    .replace(/&#x([0-9a-f]+);/gi, (_, hex) => safeCodePoint(parseInt(hex, 16)))
    .replace(/&#(\d+);/g, (_, dec) => safeCodePoint(parseInt(dec, 10)))
    .replace(/&quot;/gi, '"')
    .replace(/&#39;|&apos;/gi, "'")
    .replace(/&lt;/gi, "<")
    .replace(/&gt;/gi, ">")
    .replace(/&nbsp;/gi, " ")
    .replace(/&amp;/gi, "&");
}

function safeCodePoint(value) {
  if (!Number.isFinite(value) || value < 0 || value > 0x10ffff) return "";
  try {
    return String.fromCodePoint(value);
  } catch {
    return "";
  }
}

function getAttr(tag, name) {
  const re = new RegExp(`\\b${name}\\s*=\\s*(?:"([^"]*)"|'([^']*)'|([^\\s>]+))`, "i");
  const match = tag.match(re);
  if (!match) return "";
  return match[1] ?? match[2] ?? match[3] ?? "";
}

function matchTags(html, re) {
  return html.match(re) || [];
}

export function isPrivateAddress(address) {
  const value = String(address || "").trim().replace(/^\[|\]$/g, "").toLowerCase();
  if (!value) return true;
  if (net.isIPv4(value)) return isPrivateIpv4(value);
  if (net.isIPv6(value)) return isPrivateIpv6(value);
  return true;
}

function isPrivateIpv4(ip) {
  const parts = ip.split(".").map(Number);
  if (parts.length !== 4 || parts.some((n) => !Number.isInteger(n) || n < 0 || n > 255)) {
    return true;
  }
  const [a, b] = parts;
  if (a === 0 || a === 10 || a === 127) return true;
  if (a === 169 && b === 254) return true;
  if (a === 172 && b >= 16 && b <= 31) return true;
  if (a === 192 && b === 168) return true;
  if (a === 100 && b >= 64 && b <= 127) return true;
  if (a >= 224) return true;
  return false;
}

function isPrivateIpv6(ip) {
  if (ip === "::1" || ip === "::") return true;
  if (ip.startsWith("fc") || ip.startsWith("fd")) return true;
  if (/^fe[89ab]/.test(ip)) return true;
  const mapped = ip.match(/^::ffff:(\d+\.\d+\.\d+\.\d+)$/);
  if (mapped) return isPrivateIpv4(mapped[1]);
  const hexMapped = ip.match(/^::ffff:([0-9a-f]{1,4}):([0-9a-f]{1,4})$/);
  if (hexMapped) {
    const hi = parseInt(hexMapped[1], 16);
    const lo = parseInt(hexMapped[2], 16);
    return isPrivateIpv4(`${hi >> 8}.${hi & 255}.${lo >> 8}.${lo & 255}`);
  }
  return false;
}

async function assertPublicUrl(rawUrl) {
  let url;
  try {
    url = new URL(rawUrl);
  } catch {
    throw new Error("Invalid URL.");
  }
  if (url.protocol !== "http:" && url.protocol !== "https:") {
    throw new Error(`Unsupported protocol: ${url.protocol}`);
  }
  const host = url.hostname.replace(/^\[|\]$/g, "").toLowerCase();
  if (!host) throw new Error("Missing host.");
  if (host === "localhost" || host.endsWith(".localhost") || host.endsWith(".internal")) {
    throw new Error("Blocked host.");
  }
  if (net.isIP(host)) {
    if (isPrivateAddress(host)) throw new Error("Blocked private address.");
    return url;
  }
  let addresses;
  try {
    addresses = await dns.lookup(host, { all: true });
  } catch {
    throw new Error(`Cannot resolve host: ${host}`);
  }
  if (addresses.length === 0) throw new Error(`Cannot resolve host: ${host}`);
  for (const entry of addresses) {
    if (isPrivateAddress(entry.address)) throw new Error("Blocked private address.");
  }
  return url;
}

async function fetchWithTimeout(url, options, timeoutMs = FETCH_TIMEOUT_MS) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetch(url, { ...options, signal: controller.signal });
  } finally {
    clearTimeout(timer);
  }
}

async function safeFetch(rawUrl, options = {}) {
  let current = rawUrl;
  for (let hop = 0; hop <= MAX_REDIRECTS; hop += 1) {
    const url = await assertPublicUrl(current);
    const response = await fetchWithTimeout(url, { ...options, redirect: "manual" });
    if ([301, 302, 303, 307, 308].includes(response.status)) {
      const location = response.headers.get("location");
      if (!location) return response;
      current = new URL(location, url).toString();
      continue;
    }
    return response;
  }
  throw new Error("Too many redirects.");
}

async function readTextLimited(response, maxBytes) {
  if (!response.body) return "";
  const reader = response.body.getReader();
  const chunks = [];
  let total = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.byteLength;
    if (total > maxBytes) {
      await reader.cancel();
      throw new Error("Page is larger than the allowed limit.");
    }
    chunks.push(Buffer.from(value));
  }
  return Buffer.concat(chunks).toString("utf8");
}

export function isAudioUrl(rawUrl) {
  let url;
  try {
    url = new URL(rawUrl, "https://example.invalid/");
  } catch {
    return false;
  }
  const ext = path.extname(url.pathname).toLowerCase();
  return AUDIO_EXTENSIONS.has(ext);
}

function guessTypeFromUrl(rawUrl) {
  try {
    const ext = path.extname(new URL(rawUrl).pathname).toLowerCase();
    return CONTENT_TYPE_BY_EXTENSION[ext] || "audio/unknown";
  } catch {
    return "audio/unknown";
  }
}

function isSearchEngineHost(hostname) {
  const host = hostname.toLowerCase();
  return (
    host === "google.com" ||
    host.endsWith(".google.com") ||
    /^google\.[a-z.]+$/.test(host) ||
    host === "gstatic.com" ||
    host.endsWith(".gstatic.com") ||
    host === "googleusercontent.com" ||
    host.endsWith(".googleusercontent.com") ||
    host === "duckduckgo.com" ||
    host.endsWith(".duckduckgo.com") ||
    host === "bing.com" ||
    host.endsWith(".bing.com") ||
    host === "msn.com" ||
    host.endsWith(".msn.com")
  );
}

function pushUnique(list, seen, url) {
  let parsed;
  try {
    parsed = new URL(url);
  } catch {
    return;
  }
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") return;
  if (isSearchEngineHost(parsed.hostname)) return;
  const key = parsed.toString().split("#")[0];
  if (seen.has(key)) return;
  seen.add(key);
  list.push(key);
}

export function parseGoogleResults(html) {
  const urls = [];
  const seen = new Set();
  const anchors = matchTags(html, /<a\b[^>]*>/gi);
  for (const tag of anchors) {
    const href = decodeHtmlEntities(getAttr(tag, "href")).trim();
    if (!href) continue;
    let target = null;
    if (href.startsWith("/url?")) {
      const query = href.slice(href.indexOf("?") + 1);
      target = new URLSearchParams(query).get("q");
    } else if (href.startsWith("/url/?")) {
      const query = href.slice(href.indexOf("?") + 1);
      target = new URLSearchParams(query).get("q");
    } else if (/^https?:\/\//i.test(href)) {
      target = href;
    }
    if (target) pushUnique(urls, seen, target);
  }
  return urls;
}

export function parseDuckDuckGoResults(html) {
  const urls = [];
  const seen = new Set();
  const anchors = matchTags(html, /<a\b[^>]*>/gi);
  for (const tag of anchors) {
    const className = getAttr(tag, "class");
    if (!/\bresult__a\b/.test(className)) continue;
    const href = decodeHtmlEntities(getAttr(tag, "href")).trim();
    if (!href) continue;
    let target = href;
    try {
      const url = new URL(href, "https://duckduckgo.com");
      if (url.hostname.endsWith("duckduckgo.com")) {
        const wrapped = url.searchParams.get("uddg");
        target = wrapped || null;
      } else {
        target = url.toString();
      }
    } catch {
      target = null;
    }
    if (target) pushUnique(urls, seen, target);
  }
  return urls;
}

export function decodeBingRedirect(href) {
  if (!href) return null;
  try {
    const url = new URL(href, "https://www.bing.com");
    if (url.hostname.endsWith("bing.com") && url.pathname.startsWith("/ck/a")) {
      const wrapped = url.searchParams.get("u");
      if (!wrapped || !wrapped.startsWith("a1")) return null;
      const base64 = wrapped.slice(2).replace(/-/g, "+").replace(/_/g, "/");
      const padded = base64 + "=".repeat((4 - (base64.length % 4)) % 4);
      const decoded = Buffer.from(padded, "base64").toString("utf8");
      return /^https?:\/\//i.test(decoded) ? decoded : null;
    }
    if (isSearchEngineHost(url.hostname)) return null;
    return url.toString();
  } catch {
    return null;
  }
}

export function parseBingResults(html) {
  const urls = [];
  const seen = new Set();
  const blocks = html.match(/<li class="b_algo"[\s\S]*?<\/li>/gi) || [];
  const chunks = blocks.length > 0 ? blocks : [html];
  for (const block of chunks) {
    const heading = block.match(/<h2[^>]*>[\s\S]*?<\/h2>/i);
    const tag = heading ? heading[0] : block;
    const href = getAttr(tag, "href");
    const target = decodeBingRedirect(href);
    if (target) pushUnique(urls, seen, target);
  }
  return urls;
}

export function extractAudioUrls(html, baseUrl) {
  const results = [];
  const seen = new Set();

  const add = (raw, source, type) => {
    if (!raw) return;
    const value = decodeHtmlEntities(raw).trim();
    if (!value || value.startsWith("data:") || value.startsWith("javascript:")) return;
    let absolute;
    try {
      absolute = new URL(value, baseUrl).toString();
    } catch {
      return;
    }
    if (!/^https?:\/\//i.test(absolute)) return;
    const key = absolute.split("#")[0];
    if (seen.has(key)) return;
    seen.add(key);
    results.push({
      url: key,
      source,
      type: type || guessTypeFromUrl(key),
    });
  };

  for (const tag of matchTags(html, /<audio\b[^>]*>/gi)) {
    add(getAttr(tag, "src"), "audio", undefined);
  }

  for (const tag of matchTags(html, /<source\b[^>]*>/gi)) {
    const src = getAttr(tag, "src");
    const type = getAttr(tag, "type");
    if (!src) continue;
    if (!type || /^audio\//i.test(type) || isAudioUrl(src)) {
      add(src, "source", type || undefined);
    }
  }

  const audioMetaProperties = new Set([
    "og:audio",
    "og:audio:secure_url",
    "og:audio:url",
    "twitter:player:stream",
    "music:song",
  ]);
  for (const tag of matchTags(html, /<meta\b[^>]*>/gi)) {
    const property = (getAttr(tag, "property") || getAttr(tag, "name") || "").toLowerCase();
    if (audioMetaProperties.has(property)) {
      add(getAttr(tag, "content"), "meta", undefined);
    }
  }

  for (const match of matchTags(html, /"contentUrl"\s*:\s*"([^"]+)"/gi)) {
    const value = match.match(/"contentUrl"\s*:\s*"([^"]+)"/i);
    if (value) add(value[1].replace(/\\\//g, "/"), "json-ld", undefined);
  }

  for (const tag of matchTags(html, /<a\b[^>]*>/gi)) {
    const href = getAttr(tag, "href");
    if (href && isAudioUrl(href)) add(href, "link", undefined);
  }

  return results;
}

function isAcceptableAudioResponse(contentType, url) {
  const type = String(contentType || "").toLowerCase();
  if (!type) return isAudioUrl(url);
  if (type.startsWith("audio/")) return true;
  if (type.startsWith("application/octet-stream")) return isAudioUrl(url);
  if (type.startsWith("video/") || type.startsWith("text/html") || type.startsWith("application/json")) {
    return false;
  }
  return isAudioUrl(url);
}

export function sanitizeFilename(name) {
  const base = String(name || "audio")
    .replace(/[^A-Za-z0-9._-]+/g, "_")
    .replace(/\.{2,}/g, ".")
    .replace(/^[._-]+/, "")
    .replace(/[._-]+$/, "");
  const trimmed = base.slice(-120);
  return trimmed || "audio";
}

function buildFilename(url, contentType) {
  let base = "audio";
  try {
    const pathname = new URL(url).pathname;
    base = decodeURIComponent(pathname.split("/").filter(Boolean).pop() || "audio");
  } catch {
    base = "audio";
  }
  base = sanitizeFilename(base);
  let ext = path.extname(base).toLowerCase();
  if (!AUDIO_EXTENSIONS.has(ext)) {
    ext = EXTENSION_BY_TYPE[String(contentType || "").toLowerCase()] || ".bin";
    base = `${base}${ext}`;
  }
  const stamp = new Date().toISOString().replace(/[:.]/g, "-");
  return `${stamp}_${base}`;
}

function env(name) {
  return (process.env[name] || "").trim();
}

async function readJsonLimited(response) {
  return JSON.parse(await readTextLimited(response, MAX_PAGE_BYTES));
}

async function searchGoogleApi(query) {
  const params = new URLSearchParams({
    key: env("GOOGLE_API_KEY"),
    cx: env("GOOGLE_CSE_ID"),
    q: query,
    num: "10",
    safe: "off",
  });
  const response = await safeFetch(`https://www.googleapis.com/customsearch/v1?${params}`, {
    headers: { Accept: "application/json" },
  });
  if (!response.ok) throw new Error(`Google CSE failed (${response.status})`);
  const data = await readJsonLimited(response);
  return (data.items || []).map((item) => item.link).filter(Boolean);
}

async function searchGoogleHtml(query) {
  const url = `https://www.google.com/search?q=${encodeURIComponent(query)}&num=10&hl=en&safe=off`;
  const response = await safeFetch(url, {
    headers: {
      "User-Agent": USER_AGENT,
      Accept: "text/html,application/xhtml+xml",
      "Accept-Language": "en-US,en;q=0.9",
    },
  });
  if (!response.ok) throw new Error(`Google search failed (${response.status})`);
  const html = await readTextLimited(response, MAX_PAGE_BYTES);
  return parseGoogleResults(html);
}

async function searchDuckDuckGo(query) {
  const response = await safeFetch("https://html.duckduckgo.com/html/", {
    method: "POST",
    headers: {
      "User-Agent": USER_AGENT,
      "Content-Type": "application/x-www-form-urlencoded",
      Accept: "text/html,application/xhtml+xml",
      "Accept-Language": "en-US,en;q=0.9",
    },
    body: new URLSearchParams({ q: query }).toString(),
  });
  if (!response.ok) throw new Error(`DuckDuckGo search failed (${response.status})`);
  const html = await readTextLimited(response, MAX_PAGE_BYTES);
  return parseDuckDuckGoResults(html);
}

async function searchBing(query) {
  const url = `https://www.bing.com/search?q=${encodeURIComponent(query)}&count=10&setlang=en`;
  const response = await safeFetch(url, {
    headers: {
      "User-Agent": USER_AGENT,
      Accept: "text/html,application/xhtml+xml",
      "Accept-Language": "en-US,en;q=0.9",
    },
  });
  if (!response.ok) throw new Error(`Bing search failed (${response.status})`);
  const html = await readTextLimited(response, MAX_PAGE_BYTES);
  return parseBingResults(html);
}

async function searchBrave(query) {
  const params = new URLSearchParams({ q: query, count: "10" });
  const response = await safeFetch(`https://api.search.brave.com/res/v1/web/search?${params}`, {
    headers: {
      Accept: "application/json",
      "X-Subscription-Token": env("BRAVE_SEARCH_API_KEY"),
    },
  });
  if (!response.ok) throw new Error(`Brave search failed (${response.status})`);
  const data = await readJsonLimited(response);
  return ((data.web && data.web.results) || []).map((item) => item.url).filter(Boolean);
}

async function searchSerpApi(query) {
  const params = new URLSearchParams({
    engine: "google",
    q: query,
    api_key: env("SERPAPI_KEY"),
    num: "10",
  });
  const response = await safeFetch(`https://serpapi.com/search.json?${params}`, {
    headers: { Accept: "application/json" },
  });
  if (!response.ok) throw new Error(`SerpAPI search failed (${response.status})`);
  const data = await readJsonLimited(response);
  return (data.organic_results || []).map((item) => item.link).filter(Boolean);
}

async function searchSearxng(query) {
  const base = env("SEARXNG_URL").replace(/\/+$/, "");
  const params = new URLSearchParams({ q: query, format: "json" });
  const response = await safeFetch(`${base}/search?${params}`, {
    headers: { Accept: "application/json" },
  });
  if (!response.ok) throw new Error(`SearXNG search failed (${response.status})`);
  const data = await readJsonLimited(response);
  return (data.results || []).map((item) => item.url).filter(Boolean);
}

const PROVIDERS = {
  "google-api": { search: searchGoogleApi, configured: () => env("GOOGLE_API_KEY") && env("GOOGLE_CSE_ID") },
  brave: { search: searchBrave, configured: () => env("BRAVE_SEARCH_API_KEY") },
  serpapi: { search: searchSerpApi, configured: () => env("SERPAPI_KEY") },
  searxng: { search: searchSearxng, configured: () => env("SEARXNG_URL") },
  google: { search: searchGoogleHtml, configured: () => true },
  duckduckgo: { search: searchDuckDuckGo, configured: () => true },
  bing: { search: searchBing, configured: () => true },
};

const ENGINE_PROVIDERS = {
  auto: null,
  google: ["google-api", "google"],
  duckduckgo: ["duckduckgo"],
  bing: ["bing"],
  brave: ["brave"],
  serpapi: ["serpapi"],
  searxng: ["searxng"],
};

function providerOrder(engine) {
  if (engine !== "auto") return ENGINE_PROVIDERS[engine] || [];
  const order = ["google-api", "brave", "serpapi", "searxng"];
  for (const name of ["duckduckgo", "bing", "google"]) order.push(name);
  return order;
}

async function runSearch(query, engine) {
  const errors = [];
  for (const name of providerOrder(engine)) {
    const provider = PROVIDERS[name];
    if (!provider || !provider.configured()) continue;
    try {
      const results = await provider.search(query);
      if (results.length > 0) return { engine: name, results };
      errors.push(`${name}: no results`);
    } catch (err) {
      errors.push(`${name}: ${err instanceof Error ? err.message : "failed"}`);
    }
  }
  throw new Error(`Web search failed (${errors.join("; ") || "no provider configured"})`);
}

async function loadPageAudio(pageUrl) {
  const response = await safeFetch(pageUrl, {
    headers: {
      "User-Agent": USER_AGENT,
      Accept: "text/html,application/xhtml+xml,audio/*;q=0.8,*/*;q=0.5",
      "Accept-Language": "en-US,en;q=0.9",
    },
  });
  if (!response.ok) throw new Error(`Failed to open page (${response.status})`);
  const contentType = (response.headers.get("content-type") || "").toLowerCase();
  const looksLikeAudio = !contentType.includes("html") && isAudioUrl(pageUrl);
  if (contentType.startsWith("audio/") || looksLikeAudio) {
    return { directAudio: true, audioUrl: pageUrl, contentType };
  }
  const html = await readTextLimited(response, MAX_PAGE_BYTES);
  return { directAudio: false, html, contentType };
}

function clampInt(value, fallback, min, max) {
  const parsed = Number.parseInt(value, 10);
  if (!Number.isFinite(parsed)) return fallback;
  return Math.min(Math.max(parsed, min), max);
}

async function openFirstAudio(query, { engine, pages, maxCandidates, url }) {
  if (url) {
    const page = await loadPageAudio(url);
    if (page.directAudio) {
      return {
        engine: "direct",
        pageUrl: url,
        audioUrl: page.audioUrl,
        candidates: [{ url: page.audioUrl, source: "direct", type: page.contentType }],
      };
    }
    const candidates = extractAudioUrls(page.html, url);
    if (candidates.length === 0) throw new Error(`No audio found at ${url}`);
    return { engine: "direct", pageUrl: url, audioUrl: null, candidates: candidates.slice(0, maxCandidates) };
  }

  const search = await runSearch(query, engine);
  const pageErrors = [];
  const pageCount = Math.min(pages, search.results.length);

  for (let index = 0; index < pageCount; index += 1) {
    const pageUrl = search.results[index];
    try {
      const page = await loadPageAudio(pageUrl);
      if (page.directAudio) {
        return {
          engine: search.engine,
          pageUrl,
          audioUrl: page.audioUrl,
          candidates: [{ url: page.audioUrl, source: "direct", type: page.contentType }],
        };
      }
      const candidates = extractAudioUrls(page.html, pageUrl);
      if (candidates.length > 0) {
        return {
          engine: search.engine,
          pageUrl,
          audioUrl: null,
          candidates: candidates.slice(0, maxCandidates),
        };
      }
      pageErrors.push(`${pageUrl}: no audio found`);
    } catch (err) {
      pageErrors.push(`${pageUrl}: ${err instanceof Error ? err.message : "failed"}`);
    }
  }

  throw new Error(
    `No audio found on the first ${pageCount} result(s). ${pageErrors.join("; ")}`.trim()
  );
}

export async function downloadCandidate(candidateUrl, { destDir, maxBytes }) {
  const response = await safeFetch(candidateUrl, {
    headers: {
      "User-Agent": USER_AGENT,
      Accept: "audio/*,application/octet-stream;q=0.9,*/*;q=0.5",
    },
  });
  if (!response.ok) {
    await response.body?.cancel().catch(() => {});
    throw new Error(`HTTP ${response.status}`);
  }
  const contentType = (response.headers.get("content-type") || "").toLowerCase();
  if (!isAcceptableAudioResponse(contentType, candidateUrl)) {
    await response.body?.cancel().catch(() => {});
    throw new Error(`Not audio (${contentType || "unknown content type"})`);
  }
  const declaredLength = Number(response.headers.get("content-length") || 0);
  if (declaredLength && declaredLength > maxBytes) {
    await response.body?.cancel().catch(() => {});
    throw new Error("Audio exceeds the size limit.");
  }

  const filename = buildFilename(candidateUrl, contentType);
  await fs.mkdir(destDir, { recursive: true });
  const finalPath = path.join(destDir, filename);
  const partialPath = `${finalPath}.part`;

  let bytes = 0;
  const limiter = new Transform({
    transform(chunk, _encoding, callback) {
      bytes += chunk.length;
      if (bytes > maxBytes) {
        callback(new Error("Audio exceeds the size limit."));
        return;
      }
      callback(null, chunk);
    },
  });

  try {
    const body = response.body ? Readable.fromWeb(response.body) : Readable.from([]);
    await pipeline(body, limiter, createWriteStream(partialPath));
    await fs.rename(partialPath, finalPath);
  } catch (err) {
    await fs.rm(partialPath, { force: true }).catch(() => {});
    throw err;
  }

  return {
    filename,
    filePath: finalPath,
    contentType: contentType || guessTypeFromUrl(candidateUrl),
    bytes,
  };
}

async function downloadFirstAvailable(candidates, options) {
  const errors = [];
  for (const candidate of candidates) {
    try {
      const saved = await downloadCandidate(candidate.url, options);
      return { ...saved, sourceUrl: candidate.url, source: candidate.source };
    } catch (err) {
      errors.push(`${candidate.url}: ${err instanceof Error ? err.message : "failed"}`);
    }
  }
  throw new Error(`No downloadable audio among ${candidates.length} candidate(s). ${errors.join("; ")}`);
}

function sendJson(res, statusCode, payload) {
  res.statusCode = statusCode;
  res.setHeader("Content-Type", "application/json; charset=utf-8");
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.end(JSON.stringify(payload));
}

function getDownloadsDir() {
  return process.env.DOWNLOADS_DIR || path.join(process.cwd(), "downloads");
}

function getMaxAudioBytes() {
  return clampInt(process.env.AUDIO_MAX_BYTES, DEFAULT_MAX_AUDIO_BYTES, 1024, 500 * 1024 * 1024);
}

function parseFindParams(reqUrl) {
  const query = (reqUrl.searchParams.get("q") || "").trim();
  const rawUrl = (reqUrl.searchParams.get("url") || "").trim();

  let url = null;
  if (rawUrl) {
    try {
      const parsed = new URL(rawUrl);
      if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
        return { error: "Query parameter 'url' must use http or https." };
      }
      url = parsed.toString();
    } catch {
      return { error: "Query parameter 'url' must be a valid URL." };
    }
  }

  if (!url && (!query || query.length > 200)) {
    return { error: "Provide 'q' (1-200 characters) or a 'url'." };
  }
  const engine = (reqUrl.searchParams.get("engine") || "auto").toLowerCase();
  if (!Object.prototype.hasOwnProperty.call(ENGINE_PROVIDERS, engine)) {
    return { error: "Query parameter 'engine' must be auto, google, duckduckgo, bing, brave, serpapi or searxng." };
  }
  return {
    query,
    url,
    engine,
    pages: clampInt(reqUrl.searchParams.get("pages"), 1, 1, 5),
    maxCandidates: clampInt(reqUrl.searchParams.get("maxCandidates"), 10, 1, 25),
    stream: reqUrl.searchParams.get("stream") === "1",
  };
}

async function handleScan(reqUrl, res) {
  const params = parseFindParams(reqUrl);
  if (params.error) {
    sendJson(res, 400, { error: params.error });
    return;
  }
  try {
    const found = await openFirstAudio(params.query, {
      engine: params.engine,
      pages: params.pages,
      maxCandidates: params.maxCandidates,
      url: params.url,
    });
    sendJson(res, 200, {
      ok: true,
      query: params.query || null,
      engine: found.engine,
      page: found.pageUrl,
      count: found.candidates.length,
      audio: found.candidates,
    });
  } catch (err) {
    sendJson(res, 404, { error: err instanceof Error ? err.message : "Audio scan failed." });
  }
}

async function handleFind(reqUrl, res) {
  const params = parseFindParams(reqUrl);
  if (params.error) {
    sendJson(res, 400, { error: params.error });
    return;
  }

  let found;
  try {
    found = await openFirstAudio(params.query, {
      engine: params.engine,
      pages: params.pages,
      maxCandidates: params.maxCandidates,
      url: params.url,
    });
  } catch (err) {
    sendJson(res, 404, { error: err instanceof Error ? err.message : "Audio search failed." });
    return;
  }

  if (params.stream) {
    const errors = [];
    let selected = null;
    for (const candidate of found.candidates) {
      try {
        const response = await safeFetch(candidate.url, {
          headers: {
            "User-Agent": USER_AGENT,
            Accept: "audio/*,application/octet-stream;q=0.9,*/*;q=0.5",
          },
        });
        if (!response.ok) {
          await response.body?.cancel().catch(() => {});
          throw new Error(`HTTP ${response.status}`);
        }
        const contentType = (response.headers.get("content-type") || "").toLowerCase();
        if (!isAcceptableAudioResponse(contentType, candidate.url)) {
          await response.body?.cancel().catch(() => {});
          throw new Error(`Not audio (${contentType || "unknown content type"})`);
        }
        selected = { candidate, response, contentType };
        break;
      } catch (err) {
        errors.push(`${candidate.url}: ${err instanceof Error ? err.message : "failed"}`);
      }
    }

    if (!selected) {
      sendJson(res, 404, {
        error: `No downloadable audio among ${found.candidates.length} candidate(s). ${errors.join("; ")}`,
      });
      return;
    }

    const { candidate, response, contentType } = selected;
    const filename = buildFilename(candidate.url, contentType);
    res.statusCode = 200;
    res.setHeader("Content-Type", contentType || guessTypeFromUrl(candidate.url));
    res.setHeader("Content-Disposition", `inline; filename="${filename}"`);
    res.setHeader("Cache-Control", "no-store");
    res.setHeader("X-Content-Type-Options", "nosniff");
    const length = response.headers.get("content-length");
    if (length) res.setHeader("Content-Length", length);
    const body = response.body ? Readable.fromWeb(response.body) : Readable.from([]);
    try {
      await pipeline(body, res);
    } catch {
      res.destroy();
    }
    return;
  }

  try {
    const saved = await downloadFirstAvailable(found.candidates, {
      destDir: getDownloadsDir(),
      maxBytes: getMaxAudioBytes(),
    });
    sendJson(res, 200, {
      ok: true,
      query: params.query || null,
      engine: found.engine,
      page: found.pageUrl,
      audioUrl: saved.sourceUrl,
      source: saved.source,
      contentType: saved.contentType,
      bytes: saved.bytes,
      filename: saved.filename,
      fileUrl: `${reqUrl.origin}/v1/audio/file/${encodeURIComponent(saved.filename)}`,
      candidatesScanned: found.candidates.length,
    });
  } catch (err) {
    sendJson(res, 404, { error: err instanceof Error ? err.message : "Audio download failed." });
  }
}

async function handleFile(filename, res) {
  const safeName = sanitizeFilename(filename);
  if (safeName !== filename) {
    sendJson(res, 400, { error: "Invalid file name." });
    return;
  }
  const dir = path.resolve(getDownloadsDir());
  const filePath = path.resolve(dir, safeName);
  if (path.dirname(filePath) !== dir) {
    sendJson(res, 400, { error: "Invalid file name." });
    return;
  }
  try {
    const stat = await fs.stat(filePath);
    if (!stat.isFile()) throw new Error("not a file");
    const ext = path.extname(filePath).toLowerCase();
    res.statusCode = 200;
    res.setHeader("Content-Type", CONTENT_TYPE_BY_EXTENSION[ext] || "application/octet-stream");
    res.setHeader("Content-Length", stat.size);
    res.setHeader("Content-Disposition", `inline; filename="${safeName}"`);
    res.setHeader("Cache-Control", "public, max-age=3600");
    res.setHeader("X-Content-Type-Options", "nosniff");
    await pipeline(createReadStream(filePath), res);
  } catch {
    sendJson(res, 404, { error: "File not found." });
  }
}

export default async function handler(req, res) {
  try {
    if (req.method !== "GET") {
      sendJson(res, 405, { error: "Method not allowed." });
      return;
    }

    const clientIp =
      String(req.headers["x-forwarded-for"] || req.socket?.remoteAddress || "unknown")
        .split(",")[0]
        .trim();
    if (!checkRateLimit(clientIp)) {
      sendJson(res, 429, { error: "Too many requests. Please slow down." });
      return;
    }

    const forwardedProto = String(req.headers["x-forwarded-proto"] || "").split(",")[0].trim();
    const protocol = forwardedProto || (req.socket?.encrypted ? "https" : "http");
    const reqUrl = new URL(req.url || "/", `${protocol}://${req.headers.host || "localhost"}`);
    const pathname = reqUrl.pathname.replace(/\/+$/, "") || "/";

    if (pathname === "/" || pathname === "/health" || pathname === "/api" || pathname === "/api/index") {
      sendJson(res, 200, {
        service: "pulsedeck-audio-finder",
        ok: true,
        providers: {
          configured: Object.entries(PROVIDERS)
            .filter(([, provider]) => provider.configured())
            .map(([name]) => name),
        },
        endpoints: {
          scan: "/v1/audio/scan?q=QUERY",
          find: "/v1/audio/find?q=QUERY",
          stream: "/v1/audio/find?q=QUERY&stream=1",
          file: "/v1/audio/file/FILENAME",
        },
      });
      return;
    }

    if (pathname === "/v1/audio/scan") {
      await handleScan(reqUrl, res);
      return;
    }

    if (pathname === "/v1/audio/find") {
      await handleFind(reqUrl, res);
      return;
    }

    const fileMatch = pathname.match(/^\/v1\/audio\/file\/([A-Za-z0-9._-]+)$/);
    if (fileMatch) {
      await handleFile(fileMatch[1], res);
      return;
    }

    sendJson(res, 404, { error: "Endpoint not found." });
  } catch (err) {
    console.error("Audio finder error:", err instanceof Error ? err.message : "Unknown error");
    if (!res.headersSent) {
      sendJson(res, 502, { error: "Unexpected error while processing the request." });
    } else {
      res.end();
    }
  }
}
