import YTMusic from "ytmusic-api";
import { buildHomeRecommendations, getPlaylistTracks } from "./recommendations.js";

const MAX_BODY_BYTES = 128 * 1024;
const clientPool = new Map();

async function defaultClientFactory(countryCode = "US") {
  const gl = String(countryCode || "US")
    .trim()
    .toUpperCase()
    .replace(/[^A-Z]/g, "")
    .slice(0, 2) || "US";

  let pending = clientPool.get(gl);
  if (!pending) {
    pending = (async () => {
      const client = new YTMusic();
      await client.initialize({ GL: gl, HL: "en" });
      return client;
    })().catch((err) => {
      clientPool.delete(gl);
      throw err;
    });
    clientPool.set(gl, pending);
  }
  return pending;
}

function sendJson(res, statusCode, data) {
  res.statusCode = statusCode;
  res.setHeader("Content-Type", "application/json; charset=utf-8");
  res.setHeader("Access-Control-Allow-Origin", "*");
  res.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
  res.setHeader("Access-Control-Allow-Headers", "Content-Type, Authorization");
  res.end(JSON.stringify(data));
}

async function readJsonBody(req) {
  if (req.body && typeof req.body === "object") {
    return req.body;
  }
  if (typeof req.body === "string") {
    return req.body.trim() ? JSON.parse(req.body) : {};
  }

  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on("data", (chunk) => {
      total += chunk.length;
      if (total > MAX_BODY_BYTES) {
        reject(Object.assign(new Error("Payload too large"), { statusCode: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => {
      if (chunks.length === 0) {
        resolve({});
        return;
      }
      try {
        const text = Buffer.concat(chunks).toString("utf8");
        resolve(text.trim() ? JSON.parse(text) : {});
      } catch {
        reject(Object.assign(new Error("Invalid JSON body"), { statusCode: 400 }));
      }
    });
    req.on("error", reject);
  });
}

export function createHandler({ clientFactory = defaultClientFactory, caches } = {}) {
  return async function handleRequest(req, res) {
    if (req.method === "OPTIONS") {
      res.statusCode = 204;
      res.setHeader("Access-Control-Allow-Origin", "*");
      res.setHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
      res.setHeader("Access-Control-Allow-Headers", "Content-Type, Authorization");
      res.end();
      return;
    }

    const parsedUrl = new URL(req.url || "/", "http://localhost");
    const pathname = parsedUrl.pathname.replace(/\/+$/, "") || "/";

    try {
      if (req.method === "GET" && (pathname === "/" || pathname === "/health")) {
        sendJson(res, 200, {
          ok: true,
          service: "afterlife-recommendations-api",
          endpoints: [
            "GET /health",
            "POST /v1/recommendations/home",
            "GET /v1/recommendations/playlist?id=<playlistId>"
          ]
        });
        return;
      }

      if (req.method === "POST" && pathname === "/v1/recommendations/home") {
        const body = await readJsonBody(req);
        const ytmusic = await clientFactory(body?.countryCode || "US");
        const result = await buildHomeRecommendations(ytmusic, body, caches);
        res.setHeader("Cache-Control", "public, max-age=120");
        sendJson(res, 200, result);
        return;
      }

      if (req.method === "GET" && pathname === "/v1/recommendations/playlist") {
        const playlistId = parsedUrl.searchParams.get("id")?.trim();
        const countryCode = parsedUrl.searchParams.get("gl")?.trim() || "US";
        if (!playlistId) {
          sendJson(res, 400, { error: "Missing required query parameter: id" });
          return;
        }
        const ytmusic = await clientFactory(countryCode);
        const result = await getPlaylistTracks(ytmusic, playlistId, caches);
        res.setHeader("Cache-Control", "public, max-age=600");
        sendJson(res, 200, result);
        return;
      }

      sendJson(res, 404, { error: "Not found" });
    } catch (err) {
      const status = err?.statusCode || 500;
      sendJson(res, status, {
        error: err?.message || "Recommendation service error"
      });
    }
  };
}

export default createHandler();
