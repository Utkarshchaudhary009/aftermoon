const CLIENT_ID = (process.env.SPOTIFY_CLIENT_ID || "").trim();
const CLIENT_SECRET = (process.env.SPOTIFY_CLIENT_SECRET || "").trim();

const SPOTIFY_ID_REGEX = /^[A-Za-z0-9]{22}$/;
const ALLOWED_SEARCH_TYPES = new Set(["track", "album", "artist"]);
const RATE_LIMIT_WINDOW_MS = 60_000;
const RATE_LIMIT_MAX_REQUESTS = 90;

let cachedToken = null;
let tokenExpiresAt = 0;
let inFlightTokenPromise = null;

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
  if (entry.count >= RATE_LIMIT_MAX_REQUESTS) {
    return false;
  }
  entry.count += 1;
  return true;
}

async function getSpotifyAccessToken() {
  const now = Date.now();
  if (cachedToken && now < tokenExpiresAt - 60_000) {
    return cachedToken;
  }
  if (inFlightTokenPromise) {
    return inFlightTokenPromise;
  }
  if (!CLIENT_ID || !CLIENT_SECRET) {
    throw new Error("Server Spotify credentials are not configured.");
  }

  inFlightTokenPromise = (async () => {
    const basicAuth = Buffer.from(`${CLIENT_ID}:${CLIENT_SECRET}`, "utf8").toString("base64");
    const response = await fetch("https://accounts.spotify.com/api/token", {
      method: "POST",
      headers: {
        Authorization: `Basic ${basicAuth}`,
        "Content-Type": "application/x-www-form-urlencoded",
      },
      body: "grant_type=client_credentials",
    });

    if (!response.ok) {
      throw new Error(`Spotify token request failed (${response.status})`);
    }
    const payload = await response.json();
    cachedToken = payload.access_token;
    tokenExpiresAt = Date.now() + Number(payload.expires_in || 3600) * 1000;
    return cachedToken;
  })().finally(() => {
    inFlightTokenPromise = null;
  });

  return inFlightTokenPromise;
}

function sendJson(res, statusCode, payload) {
  res.statusCode = statusCode;
  res.setHeader("Content-Type", "application/json; charset=utf-8");
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.end(JSON.stringify(payload));
}

async function forwardToSpotify(upstreamPath, res) {
  const token = await getSpotifyAccessToken();
  const upstreamUrl = new URL(upstreamPath, "https://api.spotify.com/v1/");
  if (upstreamUrl.origin !== "https://api.spotify.com") {
    sendJson(res, 400, { error: "Invalid upstream request." });
    return;
  }

  const response = await fetch(upstreamUrl.toString(), {
    method: "GET",
    headers: {
      Authorization: `Bearer ${token}`,
      Accept: "application/json",
    },
  });

  const bodyText = await response.text();
  res.statusCode = response.status;
  res.setHeader("Content-Type", "application/json; charset=utf-8");
  res.setHeader("Cache-Control", response.ok ? "public, s-maxage=300, max-age=300" : "no-store");
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.end(bodyText);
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

    const reqUrl = new URL(req.url || "/", `https://${req.headers.host || "localhost"}`);
    const pathname = reqUrl.pathname;

    if (pathname === "/" || pathname === "/health" || pathname === "/api" || pathname === "/api/index") {
      sendJson(res, 200, {
        service: "pulsedeck-spotify-proxy",
        ok: true,
        configured: Boolean(CLIENT_ID && CLIENT_SECRET),
      });
      return;
    }

    if (pathname === "/v1/search") {
      const q = (reqUrl.searchParams.get("q") || "").trim();
      if (!q || q.length > 120) {
        sendJson(res, 400, { error: "Query parameter 'q' must be 1-120 characters." });
        return;
      }
      const rawTypes = (reqUrl.searchParams.get("type") || "track,album,artist")
        .split(",")
        .map((t) => t.trim().toLowerCase())
        .filter((t) => ALLOWED_SEARCH_TYPES.has(t));
      const safeTypes = rawTypes.length > 0 ? Array.from(new Set(rawTypes)).join(",") : "track";
      const parsedLimit = Number.parseInt(reqUrl.searchParams.get("limit") || "10", 10);
      const safeLimit = Number.isFinite(parsedLimit)
        ? Math.min(Math.max(parsedLimit, 1), 10)
        : 10;

      const params = new URLSearchParams({
        q,
        type: safeTypes,
        limit: String(safeLimit),
      });
      await forwardToSpotify(`search?${params.toString()}`, res);
      return;
    }

    const trackMatch = pathname.match(/^\/v1\/tracks\/([A-Za-z0-9]{22})$/);
    if (trackMatch && SPOTIFY_ID_REGEX.test(trackMatch[1])) {
      await forwardToSpotify(`tracks/${trackMatch[1]}`, res);
      return;
    }

    const albumMatch = pathname.match(/^\/v1\/albums\/([A-Za-z0-9]{22})$/);
    if (albumMatch && SPOTIFY_ID_REGEX.test(albumMatch[1])) {
      await forwardToSpotify(`albums/${albumMatch[1]}`, res);
      return;
    }

    const artistMatch = pathname.match(/^\/v1\/artists\/([A-Za-z0-9]{22})$/);
    if (artistMatch && SPOTIFY_ID_REGEX.test(artistMatch[1])) {
      await forwardToSpotify(`artists/${artistMatch[1]}`, res);
      return;
    }

    const artistAlbumsMatch = pathname.match(/^\/v1\/artists\/([A-Za-z0-9]{22})\/albums$/);
    if (artistAlbumsMatch && SPOTIFY_ID_REGEX.test(artistAlbumsMatch[1])) {
      const parsedLimit = Number.parseInt(reqUrl.searchParams.get("limit") || "10", 10);
      const safeLimit = Number.isFinite(parsedLimit)
        ? Math.min(Math.max(parsedLimit, 1), 10)
        : 10;
      await forwardToSpotify(
        `artists/${artistAlbumsMatch[1]}/albums?include_groups=album,single&limit=${safeLimit}`,
        res
      );
      return;
    }

    const artistTopMatch = pathname.match(/^\/v1\/artists\/([A-Za-z0-9]{22})\/top-tracks$/);
    if (artistTopMatch && SPOTIFY_ID_REGEX.test(artistTopMatch[1])) {
      await forwardToSpotify(`artists/${artistTopMatch[1]}/top-tracks`, res);
      return;
    }

    sendJson(res, 404, { error: "Endpoint not found." });
  } catch (err) {
    console.error("Spotify proxy error:", err instanceof Error ? err.message : "Unknown error");
    sendJson(res, 502, { error: "Unable to reach Spotify catalog service." });
  }
}
