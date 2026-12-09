/**
 * Unified recommendation engine powered by `ytmusic-api`.
 *
 * Uses stratified Top-15 artist sampling (1 anchor shuffled from Top 5 + 2 explorers
 * shuffled from the wider Top-15 pool) combined with multi-artist crossover queries,
 * novelty-aware playlist scoring, skip suppression, and lead-artist diversity caps
 * so users are never trapped in only their Top 3 artists.
 *
 * Returns four discovery sections in a single response:
 *  1. suggestedTracks       (Up Next radio seeded from recent hits + stratified Top-15 artists)
 *  2. trendingTracks        (Regional trending / chart tracks via getHomeSections)
 *  3. recommendedPlaylists  (Curated & multi-artist playlists scored across all Top-15 artists)
 *  4. similarArtists        (Multi-seed similar artist discovery across anchor + explorer seeds)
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
  playlistVideos: new TtlCache(300),
  artistProfiles: new TtlCache(300),
  songSearches: new TtlCache(300),
  playlistSearches: new TtlCache(250)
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

export function createSeededRng(seed) {
  if (typeof seed !== "number" || !Number.isFinite(seed)) {
    return () => Math.random();
  }
  // Mulberry32 deterministic PRNG for reproducible tests & session-rotated refreshes
  let state = (Math.floor(seed) >>> 0) || 1;
  return () => {
    state = (state + 0x6d2b79f5) | 0;
    let t = Math.imul(state ^ (state >>> 15), 1 | state);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

export function shuffleArray(items, rng = Math.random) {
  const copy = [...items];
  for (let i = copy.length - 1; i > 0; i--) {
    const j = Math.floor(rng() * (i + 1));
    [copy[i], copy[j]] = [copy[j], copy[i]];
  }
  return copy;
}

/**
 * Stratified Top-15 artist sampler:
 *  - Takes up to the Top 15 preferred artists.
 *  - Picks 1 shuffled anchor from the Top 5 (high-confidence taste anchor).
 *  - Shuffles the broader Top-15 pool (prioritizing ranks 6–15 first, then remaining Top 5
 *    if the user has a small library) and picks 2 distinct exploration artists.
 *
 * Returns `{ anchor, explorers, combined, anchorKeySet }`.
 */
export function sampleStratifiedTop15Artists(preferredArtists, rng = Math.random) {
  const top15 = preferredArtists.slice(0, 15);
  if (top15.length === 0) {
    return { anchor: null, explorers: [], combined: [], anchorKeySet: new Set() };
  }

  const top5 = top15.slice(0, Math.min(5, top15.length));
  const anchorKeySet = new Set(top5.map((a) => normalizeText(a.name)));
  const shuffledTop5 = shuffleArray(top5, rng);
  const anchor = shuffledTop5[0];
  const anchorKey = normalizeText(anchor.name);

  // Prefer artists ranked 6–15 for the 2 exploration slots so users break out of Top-5 tunnel vision
  const midTier = top15.slice(5).filter((a) => normalizeText(a.name) !== anchorKey);
  const remainingTop5 = shuffledTop5.slice(1);

  const explorerPool = [
    ...shuffleArray(midTier, rng),
    ...remainingTop5
  ];

  const explorers = [];
  const pickedKeys = new Set([anchorKey]);
  for (const candidate of explorerPool) {
    if (explorers.length >= 2) break;
    const key = normalizeText(candidate.name);
    if (!key || pickedKeys.has(key)) continue;
    pickedKeys.add(key);
    explorers.push(candidate);
  }

  return {
    anchor,
    explorers,
    combined: [anchor, ...explorers],
    anchorKeySet
  };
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
  if (
    item.artists &&
    typeof item.artists === "object" &&
    typeof item.artists.name === "string" &&
    item.artists.name.trim()
  ) {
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

  const workers = Array.from(
    { length: Math.min(concurrency, Math.max(1, items.length)) },
    () => worker()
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
    sampledArtists,
    preferredArtists,
    ownedKeySet,
    skippedTrackKeySet,
    skippedArtistSet,
    excludeVideoIdSet,
    rng,
    limit
  } = ctx;

  // Blend 1–2 shuffled recent/favorite seed tracks + stratified Top-15 artist seeds
  // so Up Next radio rotates instead of repeating the same 3 tracks every session.
  const searchQueries = [];
  const shuffledSeeds = seedTracks.length > 2
    ? [seedTracks[0], ...shuffleArray(seedTracks.slice(1), rng)]
    : seedTracks;

  for (const st of shuffledSeeds.slice(0, 2)) {
    const q = `${st.title} ${st.artist}`.trim();
    if (q) searchQueries.push({ query: q, reason: st.artist || st.title });
  }

  const artistPool = sampledArtists.combined.length > 0
    ? sampledArtists.combined
    : preferredArtists;

  for (const a of artistPool) {
    if (searchQueries.length >= 4) break;
    const name = a.name.trim();
    if (name && !searchQueries.some((s) => s.query.toLowerCase().includes(name.toLowerCase()))) {
      searchQueries.push({ query: name, reason: name });
    }
  }

  if (searchQueries.length === 0) return [];

  const candidateBatches = await mapWithConcurrency(searchQueries, 4, async (seed) => {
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

  // Interleave round-robin across batches so every seed contributes early
  const picks = [];
  const seenVideoIds = new Set();
  const seenKeys = new Set();
  const perArtistCount = new Map();

  const maxLen = candidateBatches.reduce((max, b) => Math.max(max, b?.items?.length ?? 0), 0);
  for (let i = 0; i < maxLen && picks.length < limit; i++) {
    for (const batch of candidateBatches) {
      if (picks.length >= limit) break;
      const raw = batch?.items?.[i];
      if (!raw) continue;
      const dto = normalizeTrackDto(raw, "up_next");
      if (!dto) continue;
      if (seenVideoIds.has(dto.videoId) || excludeVideoIdSet.has(dto.videoId)) continue;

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

/**
 * Upgraded "Playlists for your taste" engine:
 *  - Uses stratified Top-15 sampling: 1 anchor from Top 5 + 2 shuffled explorers from Top 15.
 *  - Issues crossover pair queries (`anchor + explorerA`, `explorerA + explorerB`) plus
 *    mood/genre-aware queries so playlists genuinely blend deeper favorites with top picks.
 *  - Scores every inspected playlist across ALL Top 15 artists with:
 *      • Multi-artist overlap + anchor-to-explorer crossover bonus
 *      • Novelty ratio (rewards fresh unowned songs, penalizes >85% already-owned lists)
 *      • Single-artist dominance penalty (deprioritizes "Only Artist X Essentials" playlists)
 *      • Skip-artist & skipped-track penalties
 *      • Lead-artist diversity cap (max 2 playlists led by the same artist)
 */
async function fetchRecommendedPlaylists(ytmusic, ctx, caches) {
  const {
    preferredArtists,
    sampledArtists,
    topGenres,
    timeSlot,
    ownedKeySet,
    skippedArtistSet,
    skippedTrackKeySet,
    excludePlaylistIdSet,
    limit
  } = ctx;
  if (preferredArtists.length === 0) return [];

  const preferredMap = new Map();
  preferredArtists.slice(0, 15).forEach((a, idx) => {
    const key = normalizeText(a.name);
    if (key) {
      preferredMap.set(key, {
        name: a.name.trim(),
        score: Number(a.score) || 1,
        rank: idx + 1,
        isAnchorTier: idx < 5
      });
    }
  });

  const { anchor, explorers } = sampledArtists;
  const explorerA = explorers[0] ?? null;
  const explorerB = explorers[1] ?? null;
  const moodToken = normalizeText(timeSlot).includes("night")
    ? "late night"
    : normalizeText(timeSlot).includes("morning")
    ? "morning"
    : "";
  const topGenre = topGenres[0] ?? "";

  const playlistQueries = [];
  if (anchor && explorerA) {
    playlistQueries.push(`${anchor.name} ${explorerA.name} playlist`);
  }
  if (explorerA && explorerB) {
    playlistQueries.push(`${explorerA.name} ${explorerB.name} mix`);
  }
  if (anchor) {
    playlistQueries.push(
      moodToken ? `${anchor.name} ${moodToken} mix` : `${anchor.name} radio mix`
    );
  }
  if (explorerB) {
    playlistQueries.push(
      topGenre ? `${explorerB.name} ${topGenre} playlist` : `${explorerB.name} vibes mix`
    );
  } else if (explorerA) {
    playlistQueries.push(
      topGenre ? `${explorerA.name} ${topGenre} playlist` : `${explorerA.name} vibes mix`
    );
  }

  const dedupedQueries = Array.from(new Set(playlistQueries.map((q) => q.trim()).filter(Boolean)));
  if (dedupedQueries.length === 0) return [];

  const searchBatches = await mapWithConcurrency(dedupedQueries, 4, async (query) => {
    if (typeof ytmusic.searchPlaylists !== "function") return [];
    const list = await cachedCall(
      caches.playlistSearches,
      `plsearch:${query.toLowerCase()}`,
      TTL_SEARCH_MS,
      () => ytmusic.searchPlaylists(query)
    );
    return Array.isArray(list) ? list.slice(0, 5) : [];
  });

  // Interleave candidates across queries so explorer queries aren't crowded out by anchor queries
  const candidateMap = new Map();
  const maxBatchLen = searchBatches.reduce((m, b) => Math.max(m, Array.isArray(b) ? b.length : 0), 0);
  for (let i = 0; i < maxBatchLen && candidateMap.size < 12; i++) {
    for (const batch of searchBatches) {
      if (!Array.isArray(batch) || candidateMap.size >= 12) continue;
      const pl = batch[i];
      if (!pl) continue;
      const playlistId = String(pl?.playlistId ?? pl?.id ?? "").trim();
      const title = String(pl?.name ?? pl?.title ?? "").trim();
      if (!playlistId || !title || candidateMap.has(playlistId) || excludePlaylistIdSet.has(playlistId)) {
        continue;
      }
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

  const candidates = Array.from(candidateMap.values());
  if (candidates.length === 0) return [];

  const inspected = await mapWithConcurrency(candidates, 4, async (candidate) => {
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
    const artistFrequency = new Map();
    let affinitySum = 0;
    let hasAnchorMatch = false;
    let hasExplorerMatch = false;
    let ownedTracksInPlaylist = 0;
    let skippedHits = 0;

    for (const track of tracks) {
      const tKey = trackKey(track.title, track.artists);
      if (ownedKeySet.has(tKey)) ownedTracksInPlaylist++;
      if (skippedTrackKeySet.has(tKey)) skippedHits++;

      const tokens = splitArtistTokens(track.artists);
      const primaryKey = normalizeText(tokens[0] ?? track.artists);
      if (primaryKey) {
        artistFrequency.set(primaryKey, (artistFrequency.get(primaryKey) ?? 0) + 1);
      }

      for (const token of tokens) {
        const key = normalizeText(token);
        if (skippedArtistSet.has(key)) {
          skippedHits++;
        }
        const pref = preferredMap.get(key);
        if (pref && !matchedArtistsMap.has(key)) {
          matchedArtistsMap.set(key, pref);
          // Log-dampened affinity so #1 artist can't completely bury #6–#15 matches
          affinitySum += Math.log2(2 + Math.max(0, pref.score));
          if (pref.isAnchorTier) hasAnchorMatch = true;
          else hasExplorerMatch = true;
        }
      }
    }

    // Fallback check against playlist title if tracklist could not be fetched
    if (matchedArtistsMap.size === 0) {
      const titleNorm = normalizeText(candidate.title);
      for (const [key, pref] of preferredMap.entries()) {
        if (titleNorm.includes(key)) {
          matchedArtistsMap.set(key, pref);
          affinitySum += Math.log2(2 + Math.max(0, pref.score)) * 0.5;
          if (pref.isAnchorTier) hasAnchorMatch = true;
          else hasExplorerMatch = true;
        }
      }
    }

    const matchedEntries = Array.from(matchedArtistsMap.values());
    const matchedArtists = matchedEntries.map((m) => m.name);
    const overlapCount = matchedArtists.length;
    const distinctArtistsInPlaylist = artistFrequency.size;
    const maxSingleArtistShare =
      tracks.length > 0
        ? Math.max(...artistFrequency.values(), 0) / tracks.length
        : 0;
    const newTracksCount = Math.max(0, tracks.length - ownedTracksInPlaylist);
    const noveltyRatio = tracks.length > 0 ? newTracksCount / tracks.length : 0.5;

    // Composite quality score balancing taste overlap, crossover breadth, novelty & curation quality
    let compositeScore = 0;
    compositeScore += overlapCount * 20;
    compositeScore += affinitySum * 2.5;
    if (hasAnchorMatch && hasExplorerMatch) compositeScore += 16; // Bridges Top 5 with Top 6–15!
    if (hasExplorerMatch && !hasAnchorMatch) compositeScore += 8; // Fresh deep-cut playlist
    if (distinctArtistsInPlaylist >= 4) compositeScore += 10;
    if (tracks.length >= 2 && maxSingleArtistShare >= 0.78) compositeScore -= 16; // Avoid single-artist dumps
    if (tracks.length >= 8 && tracks.length <= 80) compositeScore += 6;
    compositeScore += noveltyRatio * 12;
    if (tracks.length >= 4 && noveltyRatio < 0.15) compositeScore -= 14;
    compositeScore -= skippedHits * 8;

    const leadArtistKey = matchedArtists.length > 0 ? normalizeText(matchedArtists[0]) : "discovery";
    const freshSuffix =
      newTracksCount >= 3 && tracks.length >= 4 ? ` • ${newTracksCount} new` : "";

    const matchReason =
      overlapCount >= 3
        ? `Blends ${matchedArtists[0]}, ${matchedArtists[1]} +${overlapCount - 2}${freshSuffix}`
        : overlapCount === 2
        ? `Blends ${matchedArtists[0]} & ${matchedArtists[1]}${freshSuffix}`
        : overlapCount === 1
        ? hasExplorerMatch
          ? `Deep cut • ${matchedArtists[0]}${freshSuffix}`
          : `Around ${matchedArtists[0]}${freshSuffix}`
        : `Curated discovery${freshSuffix}`;

    return {
      playlistId: candidate.playlistId,
      title: candidate.title,
      author: candidate.author || "YouTube Music",
      coverUrl: candidate.coverUrl || tracks[0]?.coverUrl || null,
      trackCount: tracks.length,
      matchedArtists,
      overlapCount,
      compositeScore,
      leadArtistKey,
      matchReason
    };
  });

  const valid = inspected.filter(Boolean);
  valid.sort((a, b) => {
    if (b.compositeScore !== a.compositeScore) return b.compositeScore - a.compositeScore;
    if (b.overlapCount !== a.overlapCount) return b.overlapCount - a.overlapCount;
    return b.trackCount - a.trackCount;
  });

  // Enforce lead-artist diversity (max 2 playlists per primary matched artist)
  const diverse = [];
  const leadCounts = new Map();
  const deferred = [];

  for (const item of valid) {
    const count = leadCounts.get(item.leadArtistKey) ?? 0;
    if (count < 2) {
      leadCounts.set(item.leadArtistKey, count + 1);
      diverse.push(item);
    } else {
      deferred.push(item);
    }
  }

  return [...diverse, ...deferred]
    .slice(0, limit)
    .map(({ compositeScore, overlapCount, leadArtistKey, ...pub }) => pub);
}

async function fetchSimilarArtists(ytmusic, ctx, caches) {
  const { preferredArtists, sampledArtists, skippedArtistSet, excludeArtistSet, limit } = ctx;
  if (preferredArtists.length === 0) return [];

  const topOwnedSet = new Set(preferredArtists.slice(0, 10).map((a) => normalizeText(a.name)));
  const seeds = sampledArtists.combined.length > 0
    ? sampledArtists.combined
    : preferredArtists.slice(0, 3);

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
      if (!key || topOwnedSet.has(key) || skippedArtistSet.has(key) || excludeArtistSet.has(key)) continue;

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
  const countryCode =
    String(payload.countryCode ?? "US")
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
        .slice(0, 15)
    : [];

  const seedTracks = Array.isArray(payload.seedTracks)
    ? payload.seedTracks
        .map((t) => ({
          title: String(t?.title ?? "").trim(),
          artist: String(t?.artist ?? "").trim()
        }))
        .filter((t) => t.title.length > 0)
        .slice(0, 6)
    : [];

  const topGenres = Array.isArray(payload.topGenres)
    ? payload.topGenres.map((g) => String(g ?? "").trim()).filter((g) => g.length >= 2).slice(0, 5)
    : [];

  const timeSlot = String(payload.timeSlot ?? "").trim();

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

  const refreshSeed =
    typeof payload.refreshSeed === "number" && Number.isFinite(payload.refreshSeed)
      ? payload.refreshSeed
      : undefined;
  const rng = createSeededRng(refreshSeed);
  const sampledArtists = sampleStratifiedTop15Artists(filteredPreferred, rng);

  const excludeVideoIdSet = new Set(
    (Array.isArray(payload.excludeVideoIds) ? payload.excludeVideoIds : [])
      .map((id) => String(id ?? "").trim())
      .filter(Boolean)
  );

  const excludePlaylistIdSet = new Set(
    (Array.isArray(payload.excludePlaylistIds) ? payload.excludePlaylistIds : [])
      .map((id) => String(id ?? "").trim())
      .filter(Boolean)
  );

  const excludeArtistSet = new Set(
    (Array.isArray(payload.excludeArtistNames) ? payload.excludeArtistNames : [])
      .map((a) => normalizeText(a))
      .filter(Boolean)
  );

  const ctx = {
    countryCode,
    preferredArtists: filteredPreferred,
    sampledArtists,
    seedTracks,
    topGenres,
    timeSlot,
    skippedArtistSet,
    skippedTrackKeySet,
    ownedKeySet,
    excludeVideoIdSet,
    excludePlaylistIdSet,
    excludeArtistSet,
    rng,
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
      source: "ytmusic-api",
      sampledSeedArtists: sampledArtists.combined.map((a) => a.name)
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
