/**
 * Unified recommendation engine powered by `ytmusic-api`.
 *
 * Returns four discovery sections in a single response:
 *  1. suggestedTracks       (Up Next radio seeded from user's recent hits & top artists)
 *  2. trendingTracks        (Regional trending / chart tracks via getHomeSections)
 *  3. recommendedPlaylists  (Curated & multi-artist playlists ranked by preferred-artist overlap)
 *  4. similarArtists        (Multi-seed similar artist discovery with explanation)
 */

const ARTIST_SPLIT_REGEX = /\s*(?:,|&|\bfeat\.?|\bft\.?|\bfeaturing\b|×|\bx\b)\s*/i;

class TtlCache {
  constructor(maxEntries = 300) {
    this.maxEntries = maxEntries;
    this.store = new Map();
  }

  get(key) {
    const entry = this.store.get(key);
    if (!entry) return undefined;
    if (Date.now() > entry.expiresAt) {
      this.store.delete(key);
      return undefined;
    }
    // Refresh insertion order for lightweight LRU behavior
    this.store.delete(key);
    this.store.set(key, entry);
    return entry.value;
  }

  set(key, value, ttlMs) {
    if (this.store.has(key)) {
      this.store.delete(key);
    } else if (this.store.size >= this.maxEntries) {
      const oldestKey = this.store.keys().next().value;
      if (oldestKey !== undefined) this.store.delete(oldestKey);
    }
    this.store.set(key, { value, expiresAt: Date.now() + ttlMs });
  }

  clear() {
    this.store.clear();
  }
}

export const defaultCaches = {
  homeSections: new TtlCache(40),
  playlistVideos: new TtlCache(250),
  artistProfiles: new TtlCache(250),
  songSearches: new TtlCache(250)
};

const TTL_CHARTS_MS = 20 * 60 * 1000;
const TTL_PLAYLIST_MS = 30 * 60 * 1000;
const TTL_ARTIST_MS = 60 * 60 * 1000;
const TTL_SEARCH_MS = 15 * 60 * 1000;

export function normalizeText(raw) {
  return String(raw ?? "")
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, " ")
    .trim();
}

export function trackKey(title, artist) {
  const primary = splitArtistTokens(artist)[0] ?? normalizeText(artist);
  return `${normalizeText(title)}|${normalizeText(primary)}`;
}

export function splitArtistTokens(raw) {
  if (!raw) return [];
  const parts = Array.isArray(raw)
    ? raw.flatMap((item) => {
        if (typeof item === "string") return [item];
        if (item && typeof item.name === "string") return [item.name];
        return [];
      })
    : [String(raw)];

  const tokens = [];
  const seen = new Set();
  for (const part of parts) {
    for (const piece of part.split(ARTIST_SPLIT_REGEX)) {
      const cleaned = piece.replace(/^[\(\[\s]+|[\)\]\s]+$/g, "").trim();
      const key = cleaned.toLowerCase();
      if (cleaned.length >= 2 && key !== "unknown artist" && !seen.has(key)) {
        seen.add(key);
        tokens.push(cleaned);
      }
    }
  }
  return tokens;
}

export function bestThumbnailUrl(thumbnails) {
  if (!Array.isArray(thumbnails) || thumbnails.length === 0) return null;
  let best = thumbnails[0];
  let bestArea = (best?.width ?? 0) * (best?.height ?? 0);
  for (const thumb of thumbnails) {
    const area = (thumb?.width ?? 0) * (thumb?.height ?? 0);
    if (area >= bestArea && thumb?.url) {
      best = thumb;
      bestArea = area;
    }
  }
  return best?.url ?? null;
}

function extractArtistString(item) {
  if (!item) return "Unknown Artist";
  if (typeof item.artists === "string" && item.artists.trim()) return item.artists.trim();
  if (Array.isArray(item.artists) && item.artists.length > 0) {
    const names = item.artists
      .map((a) => (typeof a === "string" ? a : a?.name))
      .filter((n) => typeof n === "string" && n.trim().length > 0);
    if (names.length > 0) return names.join(", ");
  }
  if (item.artists && typeof item.artists === "object" && typeof item.artists.name === "string" && item.artists.name.trim()) {
    return item.artists.name.trim();
  }
  if (typeof item.artist === "string" && item.artist.trim()) return item.artist.trim();
  if (item.artist && typeof item.artist.name === "string" && item.artist.name.trim()) {
    return item.artist.name.trim();
  }
  if (typeof item.author === "string" && item.author.trim()) return item.author.trim();
  return "Unknown Artist";
}

function parseDurationMs(item) {
  if (!item) return 0;
  if (typeof item.durationMs === "number" && Number.isFinite(item.durationMs) && item.durationMs > 0) {
    return Math.round(item.durationMs);
  }
  if (typeof item.duration === "number" && Number.isFinite(item.duration) && item.duration > 0) {
    // ytmusic-api returns duration in seconds for SongDetailed / UpNextsDetails
    return Math.round(item.duration * 1000);
  }
  if (typeof item.duration === "string" && item.duration.includes(":")) {
    const parts = item.duration.split(":").map((p) => Number(p));
    if (parts.every((n) => Number.isFinite(n))) {
      if (parts.length === 2) return (parts[0] * 60 + parts[1]) * 1000;
      if (parts.length === 3) return (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000;
    }
  }
  return 0;
}

export function normalizeTrackDto(item, sourceTag = "ytmusic") {
  if (!item) return null;
  const videoId = String(item.videoId ?? item.id ?? "").trim();
  const title = String(item.name ?? item.title ?? "").trim();
  if (!videoId || !title) return null;

  const artists = extractArtistString(item);
  const albumName =
    typeof item.album === "string"
      ? item.album.trim()
      : String(item.album?.name ?? "").trim();
  const coverUrl = bestThumbnailUrl(item.thumbnails) ?? item.coverUrl ?? null;

  return {
    id: `ytm_${videoId}`,
    videoId,
    title,
    artists,
    albumName,
    releaseYear: String(item.year ?? "").trim(),
    durationMs: parseDurationMs(item),
    explicit: Boolean(item.isExplicit ?? item.explicit),
    coverUrl,
    trackUrl: `ytm:${videoId}`,
    source: sourceTag
  };
}

async function mapWithConcurrency(items, concurrency, fn) {
  const results = new Array(items.length);
  let cursor = 0;

  async function worker() {
    while (cursor < items.length) {
      const idx = cursor++;
      try {
        results[idx] = await fn(items[idx], idx);
      } catch {
        results[idx] = null;
      }
    }
  }

  const workers = Array.from({ length: Math.min(concurrency, Math.max(1, items.length)) }, () =>
    worker()
  );
  await Promise.all(workers);
  return results;
}

async function cachedCall(cache, key, ttlMs, loader) {
  const hit = cache.get(key);
  if (hit !== undefined) return hit;
  const value = await loader();
  if (value !== undefined && value !== null) {
    cache.set(key, value, ttlMs);
  }
  return value;
}

async function fetchSuggestedTracks(ytmusic, ctx, caches) {
  const {
    seedTracks,
    preferredArtists,
    ownedKeySet,
    skippedTrackKeySet,
    skippedArtistSet,
    limit
  } = ctx;

  const searchQueries = [];
  for (const st of seedTracks.slice(0, 3)) {
    const q = `${st.title} ${st.artist}`.trim();
    if (q) searchQueries.push({ query: q, reason: st.artist || st.title });
  }
  if (searchQueries.length < 3) {
    for (const a of preferredArtists) {
      if (searchQueries.length >= 3) break;
      const name = a.name.trim();
      if (name && !searchQueries.some((s) => s.query.toLowerCase().includes(name.toLowerCase()))) {
        searchQueries.push({ query: name, reason: name });
      }
    }
  }

  if (searchQueries.length === 0) return [];

  const candidateBatches = await mapWithConcurrency(searchQueries, 3, async (seed) => {
    const songs = await cachedCall(
      caches.songSearches,
      `songs:${seed.query.toLowerCase()}`,
      TTL_SEARCH_MS,
      () => ytmusic.searchSongs(seed.query)
    );
    const list = Array.isArray(songs) ? songs : [];
    const firstValid = list.find((s) => s?.videoId);

    let upNext = [];
    if (firstValid?.videoId && typeof ytmusic.getUpNexts === "function") {
      try {
        const radio = await ytmusic.getUpNexts(firstValid.videoId);
        if (Array.isArray(radio)) upNext = radio;
      } catch {
        // Fall back to searchSongs results below
      }
    }

    return {
      seed,
      items: upNext.length > 0 ? [...upNext, ...list.slice(0, 6)] : list
    };
  });

  const picks = [];
  const seenVideoIds = new Set();
  const seenKeys = new Set();
  const perArtistCount = new Map();

  for (const batch of candidateBatches) {
    if (!batch?.items) continue;
    for (const raw of batch.items) {
      if (picks.length >= limit) break;
      const dto = normalizeTrackDto(raw, "up_next");
      if (!dto) continue;
      if (seenVideoIds.has(dto.videoId)) continue;

      const tKey = trackKey(dto.title, dto.artists);
      if (seenKeys.has(tKey) || ownedKeySet.has(tKey) || skippedTrackKeySet.has(tKey)) continue;

      const artistTokens = splitArtistTokens(dto.artists).map((a) => a.toLowerCase());
      if (artistTokens.some((a) => skippedArtistSet.has(a))) continue;

      const primaryKey = artistTokens[0] ?? normalizeText(dto.artists);
      const count = perArtistCount.get(primaryKey) ?? 0;
      if (count >= 2) continue;

      seenVideoIds.add(dto.videoId);
      seenKeys.add(tKey);
      perArtistCount.set(primaryKey, count + 1);
      picks.push(dto);
    }
  }

  return picks;
}

async function fetchTrendingTracks(ytmusic, ctx, caches) {
  const { countryCode, skippedArtistSet, skippedTrackKeySet, limit } = ctx;
  let sections = [];
  try {
    sections = await cachedCall(
      caches.homeSections,
      `home:${countryCode}`,
      TTL_CHARTS_MS,
      () => (typeof ytmusic.getHomeSections === "function" ? ytmusic.getHomeSections() : [])
    );
  } catch {
    sections = [];
  }

  const normalizedSections = Array.isArray(sections) ? sections : [];
  const prioritized = [...normalizedSections].sort((a, b) => {
    const score = (s) => {
      const title = String(s?.title ?? "").toLowerCase();
      if (/chart|trending|top songs|quick picks|popular/.test(title)) return 2;
      if (/new|hits|discover/.test(title)) return 1;
      return 0;
    };
    return score(b) - score(a);
  });

  const results = [];
  const seenVideoIds = new Set();
  const seenKeys = new Set();

  for (const section of prioritized) {
    const contents = Array.isArray(section?.contents) ? section.contents : [];
    for (const item of contents) {
      if (results.length >= limit) break;
      if (!item || (!item.videoId && item.type !== "SONG" && item.type !== "VIDEO")) continue;
      const dto = normalizeTrackDto(item, "trending");
      if (!dto) continue;
      if (seenVideoIds.has(dto.videoId)) continue;

      const tKey = trackKey(dto.title, dto.artists);
      if (seenKeys.has(tKey) || skippedTrackKeySet.has(tKey)) continue;

      const artistTokens = splitArtistTokens(dto.artists).map((a) => a.toLowerCase());
      if (artistTokens.some((a) => skippedArtistSet.has(a))) continue;

      seenVideoIds.add(dto.videoId);
      seenKeys.add(tKey);
      results.push(dto);
    }
    if (results.length >= limit) break;
  }

  return results;
}

async function fetchRecommendedPlaylists(ytmusic, ctx, caches) {
  const { preferredArtists, limit } = ctx;
  if (preferredArtists.length === 0) return [];

  const preferredMap = new Map();
  for (const a of preferredArtists) {
    const key = normalizeText(a.name);
    if (key) {
      preferredMap.set(key, { name: a.name.trim(), score: Number(a.score) || 1 });
    }
  }

  const seedArtists = preferredArtists.slice(0, 3);
  const searchBatches = await mapWithConcurrency(seedArtists, 3, async (artist) => {
    if (typeof ytmusic.searchPlaylists !== "function") return [];
    const list = await ytmusic.searchPlaylists(`${artist.name} mix`);
    return Array.isArray(list) ? list : [];
  });

  const candidateMap = new Map();
  for (const batch of searchBatches) {
    if (!Array.isArray(batch)) continue;
    for (const pl of batch) {
      const playlistId = String(pl?.playlistId ?? pl?.id ?? "").trim();
      const title = String(pl?.name ?? pl?.title ?? "").trim();
      if (!playlistId || !title) continue;
      if (!candidateMap.has(playlistId)) {
        candidateMap.set(playlistId, {
          playlistId,
          title,
          author:
            typeof pl.artist === "string"
              ? pl.artist
              : String(pl.artist?.name ?? pl.author ?? "YouTube Music").trim(),
          coverUrl: bestThumbnailUrl(pl.thumbnails) ?? pl.coverUrl ?? null
        });
      }
    }
  }

  const candidates = Array.from(candidateMap.values()).slice(0, 8);
  if (candidates.length === 0) return [];

  const inspected = await mapWithConcurrency(candidates, 3, async (candidate) => {
    const videos = await cachedCall(
      caches.playlistVideos,
      `pl:${candidate.playlistId}`,
      TTL_PLAYLIST_MS,
      () =>
        typeof ytmusic.getPlaylistVideos === "function"
          ? ytmusic.getPlaylistVideos(candidate.playlistId)
          : []
    );
    const tracks = Array.isArray(videos)
      ? videos.map((v) => normalizeTrackDto(v, "playlist")).filter(Boolean)
      : [];

    const matchedArtistsMap = new Map();
    let affinitySum = 0;

    for (const track of tracks) {
      for (const token of splitArtistTokens(track.artists)) {
        const key = normalizeText(token);
        const pref = preferredMap.get(key);
        if (pref && !matchedArtistsMap.has(key)) {
          matchedArtistsMap.set(key, pref.name);
          affinitySum += pref.score;
        }
      }
    }

    // Fallback check against playlist title if tracklist could not be fetched
    if (matchedArtistsMap.size === 0) {
      const titleNorm = normalizeText(candidate.title);
      for (const [key, pref] of preferredMap.entries()) {
        if (titleNorm.includes(key)) {
          matchedArtistsMap.set(key, pref.name);
          affinitySum += pref.score * 0.5;
        }
      }
    }

    const matchedArtists = Array.from(matchedArtistsMap.values());
    const overlapCount = matchedArtists.length;
    const matchReason =
      overlapCount >= 3
        ? `Includes ${matchedArtists[0]}, ${matchedArtists[1]} +${overlapCount - 2} more`
        : overlapCount === 2
        ? `Includes ${matchedArtists[0]} & ${matchedArtists[1]}`
        : overlapCount === 1
        ? `Curated for ${matchedArtists[0]}`
        : "Curated discovery mix";

    return {
      playlistId: candidate.playlistId,
      title: candidate.title,
      author: candidate.author || "YouTube Music",
      coverUrl: candidate.coverUrl || tracks[0]?.coverUrl || null,
      trackCount: tracks.length,
      matchedArtists,
      overlapCount,
      affinitySum,
      matchReason
    };
  });

  const valid = inspected.filter(Boolean);
  valid.sort((a, b) => {
    if (b.overlapCount !== a.overlapCount) return b.overlapCount - a.overlapCount;
    if (b.affinitySum !== a.affinitySum) return b.affinitySum - a.affinitySum;
    return b.trackCount - a.trackCount;
  });

  const multiArtist = valid.filter((p) => p.overlapCount >= 2);
  const ordered =
    multiArtist.length >= 2
      ? [...multiArtist, ...valid.filter((p) => p.overlapCount < 2)]
      : valid;

  return ordered.slice(0, limit).map(({ affinitySum, overlapCount, ...pub }) => pub);
}

async function fetchSimilarArtists(ytmusic, ctx, caches) {
  const { preferredArtists, skippedArtistSet, limit } = ctx;
  if (preferredArtists.length === 0) return [];

  const topOwnedSet = new Set(preferredArtists.slice(0, 8).map((a) => normalizeText(a.name)));
  const seeds = preferredArtists.slice(0, 3);

  const seedProfiles = await mapWithConcurrency(seeds, 3, async (seed) => {
    if (typeof ytmusic.searchArtists !== "function" || typeof ytmusic.getArtist !== "function") {
      return null;
    }
    const profile = await cachedCall(
      caches.artistProfiles,
      `artist:${normalizeText(seed.name)}`,
      TTL_ARTIST_MS,
      async () => {
        const matches = await ytmusic.searchArtists(seed.name);
        const best = Array.isArray(matches) ? matches.find((a) => a?.artistId) : null;
        if (!best?.artistId) return null;
        return ytmusic.getArtist(best.artistId);
      }
    );
    return profile ? { seedName: seed.name, profile } : null;
  });

  const aggregated = new Map();

  for (const entry of seedProfiles) {
    if (!entry?.profile) continue;
    const similarList = Array.isArray(entry.profile.similarArtists)
      ? entry.profile.similarArtists
      : [];
    for (const sim of similarList) {
      const name = String(sim?.name ?? "").trim();
      const key = normalizeText(name);
      if (!key || topOwnedSet.has(key) || skippedArtistSet.has(key)) continue;

      const existing = aggregated.get(key) ?? {
        artistId: String(sim?.artistId ?? key),
        name,
        imageUrl: bestThumbnailUrl(sim?.thumbnails) ?? sim?.imageUrl ?? null,
        seedNames: []
      };
      if (!existing.imageUrl) {
        existing.imageUrl = bestThumbnailUrl(sim?.thumbnails) ?? sim?.imageUrl ?? null;
      }
      if (!existing.seedNames.includes(entry.seedName)) {
        existing.seedNames.push(entry.seedName);
      }
      aggregated.set(key, existing);
    }
  }

  const ranked = Array.from(aggregated.values()).sort(
    (a, b) => b.seedNames.length - a.seedNames.length
  );

  return ranked.slice(0, limit).map((item) => ({
    artistId: item.artistId,
    name: item.name,
    imageUrl: item.imageUrl,
    reason:
      item.seedNames.length >= 2
        ? `Similar to ${item.seedNames[0]} & ${item.seedNames[1]}`
        : `Similar to ${item.seedNames[0]}`
  }));
}

export async function buildHomeRecommendations(ytmusic, payload = {}, caches = defaultCaches) {
  const countryCode = String(payload.countryCode ?? "US")
    .trim()
    .toUpperCase()
    .replace(/[^A-Z]/g, "")
    .slice(0, 2) || "US";

  const preferredArtists = Array.isArray(payload.preferredArtists)
    ? payload.preferredArtists
        .map((a) =>
          typeof a === "string"
            ? { name: a.trim(), score: 1 }
            : { name: String(a?.name ?? "").trim(), score: Number(a?.score) || 1 }
        )
        .filter((a) => a.name.length >= 2)
        .slice(0, 12)
    : [];

  const seedTracks = Array.isArray(payload.seedTracks)
    ? payload.seedTracks
        .map((t) => ({
          title: String(t?.title ?? "").trim(),
          artist: String(t?.artist ?? "").trim()
        }))
        .filter((t) => t.title.length > 0)
        .slice(0, 4)
    : [];

  const skippedArtistSet = new Set(
    (Array.isArray(payload.skippedArtists) ? payload.skippedArtists : [])
      .map((a) => normalizeText(a))
      .filter(Boolean)
  );

  const skippedTrackKeySet = new Set(
    (Array.isArray(payload.skippedTrackKeys) ? payload.skippedTrackKeys : [])
      .map((k) => {
        const [title, artist] = String(k).split("|");
        return trackKey(title ?? "", artist ?? "");
      })
      .filter((k) => k !== "|")
  );

  const ownedKeySet = new Set(
    (Array.isArray(payload.ownedTrackKeys) ? payload.ownedTrackKeys : [])
      .map((k) => {
        const [title, artist] = String(k).split("|");
        return trackKey(title ?? "", artist ?? "");
      })
      .filter((k) => k !== "|")
  );

  const filteredPreferred = preferredArtists.filter(
    (a) => !skippedArtistSet.has(normalizeText(a.name))
  );

  const ctx = {
    countryCode,
    preferredArtists: filteredPreferred,
    seedTracks,
    skippedArtistSet,
    skippedTrackKeySet,
    ownedKeySet,
    limit: Math.min(Math.max(Number(payload.limit) || 12, 4), 24)
  };

  const [suggestedTracks, trendingTracks, recommendedPlaylists, similarArtists] =
    await Promise.all([
      fetchSuggestedTracks(ytmusic, ctx, caches).catch(() => []),
      fetchTrendingTracks(ytmusic, ctx, caches).catch(() => []),
      fetchRecommendedPlaylists(ytmusic, { ...ctx, limit: 8 }, caches).catch(() => []),
      fetchSimilarArtists(ytmusic, { ...ctx, limit: 10 }, caches).catch(() => [])
    ]);

  return {
    suggestedTracks,
    trendingTracks,
    recommendedPlaylists,
    similarArtists,
    meta: {
      countryCode,
      generatedAt: new Date().toISOString(),
      source: "ytmusic-api"
    }
  };
}

export async function getPlaylistTracks(ytmusic, playlistId, caches = defaultCaches) {
  const cleanedId = String(playlistId ?? "").trim();
  if (!cleanedId) {
    throw new Error("Missing playlist id");
  }
  const videos = await cachedCall(
    caches.playlistVideos,
    `pl:${cleanedId}`,
    TTL_PLAYLIST_MS,
    () => ytmusic.getPlaylistVideos(cleanedId)
  );
  const tracks = (Array.isArray(videos) ? videos : [])
    .map((v) => normalizeTrackDto(v, "playlist"))
    .filter(Boolean);

  return {
    playlistId: cleanedId,
    tracks
  };
}
