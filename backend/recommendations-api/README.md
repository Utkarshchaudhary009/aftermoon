# AfterLife Recommendations API (`ytmusic-api`)

A Vercel-ready Node.js service that powers AfterLife's unified Home discovery feed in a single API call using [`ytmusic-api`](https://www.npmjs.com/package/ytmusic-api).

## Endpoints

- `GET /health` — Health check
- `POST /v1/recommendations/home` — Returns all four discovery sections in one cached response:
  - `suggestedTracks` — Up-Next radio picks seeded from the user's top tracks/artists (owned & skipped tracks filtered out, artist-capped for variety)
  - `trendingTracks` — Regional charts/trending songs for `countryCode`
  - `recommendedPlaylists` — Curated & multi-artist playlists ranked by how many of the user's preferred artists appear in the lineup
  - `similarArtists` — Multi-seed similar artist discovery with explanations
- `GET /v1/recommendations/playlist?id=<playlistId>` — Returns the normalized tracklist for a tapped playlist

## Run Locally

```bash
cd backend/recommendations-api
npm install
npm test
npm start
```

Server listens on `http://localhost:8082` (override with `PORT`).

## Deploy to Vercel

1. Import this repository in Vercel and set **Root Directory** to `backend/recommendations-api`.
2. Deploy — no environment variables or cookies are required.
3. Paste your deployed URL (e.g. `https://your-reco-api.vercel.app`) either:
   - Directly inside **AfterLife → Settings → Recommendation Server URL**, or
   - As `RECOMMENDATIONS_API_URL` in your AI Studio Secrets panel / `.env`.
