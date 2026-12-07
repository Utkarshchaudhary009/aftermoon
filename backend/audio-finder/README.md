# PulseDeck Audio Finder API

A small, dependency-free Node.js service that:

1. searches the web for a `q` query (Google by default),
2. opens the **first** result,
3. scans the page for every audio file it can find (`<audio>`, `<source>`, `og:audio`, JSON-LD, and direct audio links), and
4. downloads the **first** playable audio file (or streams it back).

Only Node.js built-ins are used, so there is nothing to install.

## Run locally

```bash
cd backend/audio-finder
cp .env.example .env        # optional
node index.js               # listens on http://localhost:8081
```

or with Docker:

```bash
docker build -t audio-finder .
docker run -p 8081:8081 -v "$PWD/downloads:/app/downloads" audio-finder
```

## Endpoints

All endpoints are `GET`.

| Endpoint | Description |
| --- | --- |
| `/health` | Service status and configured search providers. |
| `/v1/audio/scan?q=QUERY` | Search, open the first result, and return the list of audio URLs found (no download). |
| `/v1/audio/find?q=QUERY` | Search, open the first result, download the first playable audio file, and return its metadata. |
| `/v1/audio/find?q=QUERY&stream=1` | Same as above but streams the audio bytes directly to the client. |
| `/v1/audio/file/FILENAME` | Serve a file previously saved by `/v1/audio/find`. |

### Query parameters

| Parameter | Default | Description |
| --- | --- | --- |
| `q` | required unless `url` | Search query, 1-200 characters. |
| `url` | - | Skip search and scan this page (or direct audio URL) instead. |
| `engine` | `auto` | `auto`, `google`, `duckduckgo`, `bing`, `brave`, `serpapi`, `searxng`. |
| `pages` | `1` | How many search results to try if earlier pages have no audio (1-5). |
| `maxCandidates` | `10` | Max audio candidates to attempt per page (1-25). |
| `stream` | `0` | Set to `1` to stream the audio instead of saving it. |

### Example

```bash
curl "http://localhost:8081/v1/audio/find?q=public+domain+podcast+mp3"
```

```json
{
  "ok": true,
  "query": "public domain podcast mp3",
  "engine": "google-api",
  "page": "https://example.com/episodes",
  "audioUrl": "https://example.com/episodes/001.mp3",
  "source": "audio",
  "contentType": "audio/mpeg",
  "bytes": 4812345,
  "filename": "2026-12-07T15-00-00-000Z_001.mp3",
  "fileUrl": "http://localhost:8081/v1/audio/file/2026-12-07T15-00-00-000Z_001.mp3",
  "candidatesScanned": 3
}
```

Stream straight to a player:

```bash
curl -L "http://localhost:8081/v1/audio/find?q=lofi+sample+mp3&stream=1" -o track.mp3
```

Scan or download from a known page without searching:

```bash
curl "http://localhost:8081/v1/audio/scan?url=https://example.com/podcast"
curl "http://localhost:8081/v1/audio/find?url=https://example.com/podcast"
```

## Search providers

Scraping Google/DuckDuckGo/Bing from a server is unreliable because those sites
block automated traffic. For production, configure at least one provider:

| Provider | Environment variables |
| --- | --- |
| Google Programmable Search | `GOOGLE_API_KEY`, `GOOGLE_CSE_ID` |
| Brave Search | `BRAVE_SEARCH_API_KEY` |
| SerpAPI (Google engine) | `SERPAPI_KEY` |
| Self-hosted SearXNG (JSON API) | `SEARXNG_URL` |

`engine=auto` tries configured providers first, then falls back to the keyless
HTML scrapers.

## Configuration

| Variable | Default | Description |
| --- | --- | --- |
| `PORT` | `8081` | Standalone server port. |
| `DOWNLOADS_DIR` | `./downloads` | Where downloaded audio is written. |
| `AUDIO_MAX_BYTES` | `52428800` | Max size per downloaded file (50 MiB). |

## Safety and limits

- Blocks private/loopback/link-local addresses and validates every redirect
  hop to reduce SSRF risk.
- Caps page size (5 MiB), audio size (`AUDIO_MAX_BYTES`), and request rate.
- Rejects non-audio responses and only follows `http`/`https`.
- Filenames are sanitized and file serving is confined to `DOWNLOADS_DIR`.
- Vercel's filesystem is ephemeral; use `stream=1` there, or run the Docker
  image where `DOWNLOADS_DIR` is persistent.

Only search for and download media you are allowed to use. Respect each site's
terms of service and `robots.txt`, and the rights of content owners.

## Tests

```bash
npm test
```
