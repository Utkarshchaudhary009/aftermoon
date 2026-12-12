# AfterLife — Product & Engineering TODO

> Working roadmap based on source review of the current `main` branch.
> Scope: sync integrity, player/Jam UX, listening data, recommendations, lyrics, and downloads.
> Guideline: protect user data first; keep playback local-first; make cloud sync deterministic; remove duplicated interactions.
>
> **Audit boundary:** this is a code review, not a live Firestore audit. Existing cloud duplicates must be inspected read-only before any merge or deletion.

## Current architecture and findings

### Listening data already available

- Room `TrackEntity` stores title, artist, album, genre, duration, source type, catalog track/album/artist IDs, favorite state, play/skip counts, total listened time, last-played time, and optional lyrics.
- Room `ListeningEventEntity` stores track/catalog ID, title, artist, album, genre, start timestamp, hour/day, listened duration, track duration, completion/skip flags, and source context.
- `UserTasteProfile.build(...)` derives artist/genre affinities, skipped artists/tracks, completion statistics, and time-of-day preferences from library tracks plus listening events.
- `PlaybackPreferences` retains a small recent-search history and playback preferences.
- Local playlists are represented by `PlaylistEntity` and `PlaylistTrackCrossRef`.
- Firestore sync currently uploads aggregate taste information and saved-track/playlist data rather than the full raw listening-event stream.

### Existing discovery capabilities

- `RecommendationRepository.topSeedArtists()` ranks library artists using track count, play count, favorites, and recency. Track-count contribution can bias artists with large libraries.
- `recommendTracks()` searches catalog songs using up to four artist seeds, filters owned/skipped tracks, and limits repeated results from one artist.
- `buildSuggestedPlaylists()` creates local mixes such as time-of-day, recent, heavy rotation, rediscover, fresh, favorites, and a single-top-artist mix.
- `AfterLifeApiRepository` already supports playlist search, artist profiles, similar artists, discography, and resolving a track/album/playlist URL through track metadata.
- Playlist search results provide playlist metadata and URL; the candidate playlist's actual lineup must be inspected through its metadata/tracklist before calculating artist overlap.

### Lyrics behaviour already present

- `LyricsRepository.fetchBestLyrics()` searches LRCLIB with exact and flexible matching, preferring synced LRC and falling back to plain lyrics.
- `AfterLifeViewModel` watches the active playback track and automatically calls `ensureSyncedLyricsForTrack()` for both local and online-stream tracks.
- For online-stream tracks (synthetic negative Room IDs), fetched lyrics are currently held in `streamLyricsCache`, an in-memory map capped by clearing it at 40 entries.
- For local Room tracks, lyrics are persisted through `MusicRepository.saveTrackLyrics()`.
- Lyrics can also come from Afterlife track metadata and embedded local audio tags.
- Streamed tracks are separately scheduled for a background full download. That is distinct from lyrics retrieval and should remain independently controlled/tested.

### Download location

- `SongDownloadManager` writes completed audio into:
  `context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)/AfterLife/`
- If external app-specific storage is unavailable, it falls back to:
  `context.filesDir/music/AfterLife/`
- On Android this is app-specific external storage, normally under:
  `Android/data/<application-id>/files/Music/AfterLife/`
- These files are not automatically placed in the device-wide public Music folder. The manager embeds metadata/cover/lyrics where available and registers completed files in Room.

---

# P0 — Sync correctness and cloud data integrity

## [ ] SYNC-01 — One local-first sync contract
- Make Room/DataStore the immediate UI source and Firestore the remote replica.
- Make the sync worker the only writer for tracks, playlists, preferences, themes, and deletions. Remove direct cloud upserts from ViewModel/download callbacks.
- Add a durable outbox/change journal written atomically with the local mutation. Each operation needs a stable ID, canonical entity key, local revision, timestamp, and retry state.
- Define conflict resolution per entity; do not use a generic pull-then-push merge.
- If a remote collection read fails, abort reconciliation for that collection. Never treat a failed read as an empty collection.
- Persist retry/follow-up state across process death.

**Done when:** one local change produces one idempotent cloud result; failed reads cannot create duplicate uploads; no UI/ViewModel path writes synced collections.

## [ ] SYNC-02 — Fix theme direction and custom-theme deletion
**Observed:** sync currently applies cloud preferences before local upload. Clearing the active custom-theme ID can be mistaken for an uninitialized value, so a stale cloud theme can return. Empty custom-theme lists may also preserve old cloud JSON.

- A local theme change must render immediately and enqueue an upload before any stale cloud value can be applied.
- Version preferences with updated-at/revision and a deterministic conflict rule.
- Distinguish "no active custom theme" from "not initialized".
- Sync theme mode and active custom-theme ID atomically.
- Treat an empty custom-theme list as an intentional deletion; incoming deletions must remove local themes rather than append-merge them.
- Test offline edits, two devices, simultaneous edits, switching custom → built-in, and deleting the final custom theme.

**Done when:** theme changes never visibly revert; stale cloud settings cannot win; deleted custom themes stay deleted after reinstall/sync.

## [ ] SYNC-03 — Canonical track identity and Firestore duplicate audit
**Observed risk:** cloud IDs can be built from a provider catalog ID or a title/artist fallback. Enriching a previously ID-less song can therefore create another document. Cover art itself is not part of the current document ID; cover/no-cover duplicates need record-level investigation.

- Define canonical identity as provider + catalog track ID, with a cautious fallback fingerprint using normalized title, primary artist, duration, and optionally album.
- Keep catalog identity separate from Room's generated row ID; normalize provider-specific field names.
- Make identity enrichment update/merge the existing canonical document.
- Build a read-only audit report: candidate groups, canonical document, duplicate IDs, differing fields, confidence, and references.
- Add a dry-run merge that preserves favorites, playlists, metadata, and references. Back up first; do not delete until reviewed.
- Never merge remixes/live versions using title + artist alone. Cover art is metadata, never identity.

**Done when:** ID enrichment and artwork updates do not create a second cloud song; cleanup is reportable, reversible, and reference-safe.

## [ ] SYNC-04 — Deduplicate local Room tracks
- Check canonical catalog identity before inserting a completed download, not just the audio URI.
- Merge an existing row with the completed file transactionally; preserve favorites, playlists, listening stats, lyrics, and event references.
- Add safe nullable provider/catalog indexes and a migration.
- Make file cleanup reference-aware.

**Done when:** downloading the same catalog track twice creates one library entry; distinct recordings remain distinct.

## [ ] SYNC-05 — Prove deletion tombstones work end to end
- Trace each action separately: remove from library, delete downloaded file, remove from playlist, and permanently delete from cloud.
- Create permanent-deletion tombstones in the same local transaction as the delete.
- Use the same canonical key for local deletion, tombstone, and Firestore document.
- Retain tombstones until remote deletion is acknowledged; retry after failure/restart.
- Prevent stale cloud snapshots from restoring entities with newer tombstones.
- Test offline deletion, identity upgrades, retries, and stale-cloud resurrection.

**Done when:** a deleted song cannot return on sync; removing only a downloaded file does not silently delete the cloud/library song.

## [ ] SYNC-06 — Protect local data and test sync
- Remove unconditional destructive Room migration fallback for normal upgrades. A missing migration must not wipe the user's library.
- Test all supported Room migrations.
- Add Firestore emulator tests for new/existing accounts, two-device edits, offline changes, failed reads, duplicate identity upgrades, deletes, and retries.
- Add DataStore tests for theme and custom-theme conflict/deletion cases.
- Add a privacy-safe sync diagnostic: pending count, last success/error, and retry state; do not log full listening histories.

**Done when:** migration failures preserve local data; sync invariants are covered by repeatable tests.

## [ ] SYNC-07 — Make metadata updates complete and profile writes quiet
- Include every persisted track field in dirty-state comparison (including genre, duration, and provider/catalog IDs); avoid repeatedly missing legitimate metadata changes.
- Normalize values before comparison so harmless formatting differences do not create endless writes.
- Separate stable profile aggregates from high-frequency playback/session data; exclude volatile session JSON from the profile fingerprint.
- Write a profile only when a meaningful aggregate or user preference changes.
- Add tests proving metadata enrichment uploads once and unchanged playback does not cause repeated profile writes.

**Done when:** metadata changes reliably reach the cloud, while idle/unchanged profiles do not generate noisy writes.

---

# P1 — Player and Jam experience

**Design direction:** calm, editorial, and consistent. The song is the hero; playback controls are primary; Jam is a separate listening-together mode, not another badge competing for attention.

### Applied during this pass
- [x] Extracted SharedMiniPlayer and routed both Home and secondary-screen mini-player shells through it.
- [x] Replaced the Home live-Jam pill with a compact Groups icon and active-state dot.
- [x] Removed Jam from both Now Playing responsive header layouts and added a "Listen Together" item to the More options sheet.
- [ ] Run/inspect the Android build and add UI regression coverage before treating the UI pass as verified.

## [ ] UX-01 — Simplify Now Playing
- Keep a quiet top rail: collapse, audio output, queue.
- Give the artwork one stable hero area that adapts to available height.
- Use one track identity row: title, tappable artist, favorite, overflow.
- Keep one clear seek/progress control and one consistent transport row: shuffle, previous, dominant play/pause, next, repeat.
- Move lyrics, sleep timer, speed, cover repair, and collaboration into contextual actions/sheets.
- Put artist/song discovery below the core player; do not let editorial cards interrupt essential controls.
- Keep portrait as one coherent scroll surface; treat landscape as a responsive two-pane version of the same hierarchy.
- Make gestures optional; every essential action needs a visible, accessible control.

**Done when:** song, progress, and play/pause are immediately obvious; portrait and landscape behave consistently; small screens and large font sizes remain usable.

## [ ] UX-02 — Remove duplicated player UI code
- Extract one shared mini-player content component for the Home dock and secondary-screen dock.
- Keep only wrapper differences (shape, elevation, width, safe-area placement) in the wrappers.
- Share transport/metadata components across portrait and landscape without forcing identical geometry.
- Centralize test tags, accessibility labels, progress, and buffering visuals.

**Done when:** one mini-player implementation drives every surface and one action cannot trigger duplicate callbacks.

## [ ] UX-03 — Make Jam a distinct mode
**Before this pass:** a wide pulsing live-Jam pill appeared in both Home and Now Playing chrome. The entry-point cleanup is now applied: Home uses one compact icon with an active dot, and Now Playing exposes "Listen Together" from its overflow menu. The Jam sheet itself still needs a deeper information-architecture redesign.

- Keep one compact Home Jam entry point with a quiet active dot. Do not repeat the live listener pill in player chrome.
- Keep the Now Playing transport header focused on audio output and queue; put "Listen Together" in player overflow.
- Split the experience into two clear states:
  - **Lobby:** Start a Jam, Join by code/link, Nearby rooms as a secondary option.
  - **Active room:** shared now playing, who controls playback, participants, shared queue, invite/share, Leave/End.
- Hide QR/invite details until the user asks to share. Nearby discovery must never look mandatory.
- Separate host and guest permissions; distinguish "Leave" from "End for everyone".
- Avoid nested modal sheets for Add Songs; use one predictable navigation surface.
- Define host-disconnect and solo-queue restoration behaviour.
- Give loading, empty, offline, permission, reconnecting, and error states clear messaging.

**Done when:** a user can start/join quickly; the regular player stays uncluttered; every participant understands who controls playback and how to leave.

## [ ] UX-04 — Test the redesign
- Add Compose tests for Home entry, active indicator, Player overflow, Jam lobby/room, and back behaviour.
- Add screenshots for small/large portrait, landscape, large font scale, and light/dark/custom themes.
- Test accessibility labels, focus order, 48 dp targets, contrast, buffering, offline transitions, and Jam disconnects.

**Done when:** no overlapping/clipped controls, duplicate actions, inaccessible controls, or stuck Jam overlays.

---

# P0 — Listening data correctness

## [ ] 1. Establish stable identity for streamed and local versions of the same song

**Why:** Online-stream tracks use synthetic negative Room IDs. Listening events can retain a catalog ID, but track-level updates and lyrics persistence cannot safely target a negative ID as if it were a real Room row.

**Implementation areas**
- `data/local/Entities.kt`
- `data/local/MusicDaos.kt`
- `data/local/AfterLifeDatabase.kt`
- `data/MusicRepository.kt`
- `ui/viewmodel/AfterLifeViewModel.kt`
- `playback/PlaybackController.kt`

**Tasks**
- Define one canonical track identity strategy based on the provider/catalog track ID where available, with normalized title + primary artist + duration as a cautious fallback.
- Keep the Room auto-generated primary key separate from the external catalog identity; do not overload negative IDs as durable identities.
- Add indexed lookup for catalog identity and a safe migration.
- When a streamed song is downloaded/imported, merge its previous listening events and aggregate stats with the persisted Room track without duplicating events.
- Preserve multi-artist credits while using normalized artist tokens for matching.

**Acceptance criteria**
- Playing a stream and later downloading that same catalog track preserves its history, favorites, and recommendation signals.
- Two different recordings/remixes with similar titles are not merged solely because their titles match.
- Existing database installations migrate without losing tracks, playlists, downloads, or listening events.

## [ ] 2. Make play counting and listening-session recording deterministic

**Why:** `playTracks()`, media-item transitions, and `syncCurrentTrackFromPlayer(recordPlay = true)` are multiple possible play-count paths. Verify callback ordering rather than assuming the count is correct. The current session flush is transition-driven; pause/stop/process-death paths need explicit coverage.

**Implementation areas**
- `playback/PlaybackController.kt`
- `data/MusicRepository.kt`
- `data/local/MusicDaos.kt`
- `data/local/Entities.kt`

**Tasks**
- Choose one authoritative event for a genuine play and define a minimum engagement threshold (for example, playback actually starts and passes a short threshold).
- Ensure queue start, media-item transition, seek, resume, and repeat-one do not accidentally double-count.
- Flush a listening session on pause, stop, track transition, playback error, and service shutdown where possible.
- Persist incrementally or use a durable pending-session record so abrupt process termination does not discard a long session.
- Give each session a stable event/session ID or idempotency key to prevent duplicate flushes.
- Distinguish a deliberate skip from natural completion and from playback failure.

**Acceptance criteria**
- One song start produces at most one play increment.
- Pausing and resuming the same song does not create duplicate plays.
- A session is saved on pause/transition and recoverable after process recreation.
- Skip/completion labels match actual playback behaviour.

## [ ] 3. Improve taste-profile normalization and explainability

**Implementation areas**
- `data/discovery/UserTasteProfile.kt`
- `data/discovery/RecommendationRepository.kt`

**Tasks**
- Avoid rewarding an artist merely because the library contains many of their tracks. Use per-track averages, capped contributions, or normalized artist-level evidence.
- Normalize artist aliases and multi-artist credits consistently (case, punctuation, featuring credits, collaborations).
- Apply recency decay to listening evidence so old preferences gradually lose influence without disappearing abruptly.
- Separate positive signals (completion, replay, favorite, playlist add) from negative signals (early skip, repeated skip, explicit dislike).
- Weight explicit user actions more strongly than inferred signals; treat a search as weak intent, not proof of liking.
- Add a debug view/logging mode that explains why an artist/track received its affinity score.

**Acceptance criteria**
- Adding many unplayed songs by one artist does not make that artist the top preference by itself.
- Repeated full listens and favorites reliably increase affinity.
- Repeated early skips reduce affinity without one accidental skip destroying it.

---

# P1 — Lyrics: show now, fetch/cache for next time

## [ ] 4. Make lyrics for streamed/non-downloaded songs persistent

**Current gap:** The active-track observer already fetches lyrics in the background, but streamed-track results are stored only in `streamLyricsCache` in memory. The cache is cleared at a size threshold and is lost when the process is killed. A negative synthetic ID cannot be used as a normal Room track primary key.

**Implementation areas**
- `data/lyrics/LyricsRepository.kt`
- `data/local/Entities.kt`
- `data/local/MusicDaos.kt`
- `data/local/AfterLifeDatabase.kt`
- `data/MusicRepository.kt`
- `ui/viewmodel/AfterLifeViewModel.kt`
- `ui/components/LyricsComponents.kt`

**Tasks**
- Add a persistent lyrics cache keyed by canonical catalog identity (provider + catalog ID), with normalized title/artist/duration as a fallback key only when no stable ID exists.
- Store lyrics text, synced/plain type, source, language if available, fetch timestamp, and validation/version metadata.
- On track start: check in-memory cache, then persistent cache, display cached lyrics immediately, and only then schedule a background refresh if missing/stale/plain-only.
- Fetch LRCLIB and Afterlife metadata concurrently with bounded timeouts; retain the existing synced-first preference.
- Save fetched lyrics to the persistent cache even when the song has never been downloaded into the library.
- When the same track is downloaded later, attach cached lyrics to the Room track and embed them into the audio file where the current tagging pipeline supports it.
- Deduplicate concurrent requests for the same track; avoid canceling a useful fetch merely because a neighbouring track starts.
- Keep UI state per active track so late results for the previous song cannot overwrite the current song's lyrics.
- Add freshness/retry policy and avoid repeatedly requesting confirmed misses.
- Preserve a clear distinction between synced LRC and plain text. Never present plain text as time-synced lyrics.
- Review lyric-source matching and title/artist/duration validation to reduce wrong-song lyric matches.

**Acceptance criteria**
- A streamed song with lyrics displays cached/fetched lyrics without waiting for a download.
- Lyrics fetched for a streamed song remain available after app restart.
- Replaying the same song shows cached lyrics immediately and does not make an unnecessary duplicate request.
- Downloading the song later reuses the cached lyrics.
- A late response for song A never appears while song B is active.
- Synced lyrics are preferred; plain lyrics remain a usable fallback with correct UI labelling.

## [ ] 5. Test the lyrics lifecycle end to end

**Tasks**
- Test local imported file with embedded synced lyrics.
- Test local file with plain lyrics upgraded to synced LRCLIB lyrics.
- Test online stream with lyrics but no local Room track.
- Test online stream with no match, then retry after metadata correction.
- Test switching tracks while a lyrics request is in flight.
- Test pause/resume, process death, cache hit, cache expiry, and later download.
- Add repository tests for exact match, featured-artist fallback, duration mismatch, wrong-artist rejection, and plain fallback.
- Confirm network failures never block audio playback.

---

# P1 — Recommendation engine foundations

## [ ] 6. Build a unified candidate-generation and ranking pipeline

**Implementation areas**
- `data/discovery/UserTasteProfile.kt`
- `data/discovery/RecommendationRepository.kt`
- `data/api/AfterLifeApiRepository.kt`
- `ui/viewmodel/AfterLifeViewModel.kt`

**Tasks**
- Separate candidate generation from candidate ranking. Generate a bounded pool first, then score all candidates using the same scoring function.
- Candidate sources:
  - Favourite/top artists.
  - Similar artists already available from artist profiles.
  - Top genres and genre-adjacent discovery.
  - Track/album/playlist relationships available from the catalog.
  - User playlists and frequently co-occurring artists.
  - Exploration candidates outside the user's dominant taste.
- Rank using normalized features: artist affinity, genre affinity, track-level listening evidence, playlist/co-listening evidence, context, novelty, and recency.
- Apply penalties for repeated early skips, explicit dislikes, already-owned tracks, and tracks played very recently.
- Add diversity constraints: limit consecutive tracks by the same artist and avoid returning near-identical versions.
- Keep configurable weights behind one scoring component so they can be tuned with evaluation data instead of scattered constants.
- Add deterministic tests with a small fixture library and known expected ordering.

**Initial experimental weights (not final truths)**
- Artist affinity: 30%
- Genre affinity: 20%
- Track listening behaviour: 20%
- Playlist/co-listening relationships: 15%
- Time/context: 10%
- Novelty/exploration: 5%
- Apply separate skip and recent-repeat penalties after the base score.

**Acceptance criteria**
- Every ranked recommendation has an inspectable score breakdown.
- Candidate generation works with only local data and gracefully adds catalog results when online.
- Offline recommendations remain available.
- Repeated refreshes do not return the same small set indefinitely.

## [ ] 7. Add recommendation impression and feedback events

**Tasks**
- Record which recommendation IDs/tracks were actually shown, with surface/position and timestamp.
- Record meaningful actions: open, play, listen duration, skip, favorite, add to playlist, dismiss/not interested.
- Distinguish "shown but ignored" from "played and skipped"; absence of a click is weak evidence, not a dislike.
- Keep raw event retention bounded and local-first.
- Sync only privacy-conscious aggregates unless the user explicitly opts into broader sync.
- Use feedback to tune per-user affinity and ranking weights; do not train a model until there is enough clean data.

**Acceptance criteria**
- The engine can calculate impressions-to-plays, meaningful listen rate, saves, and early-skip rate per recommendation source.
- A recommendation that was never displayed does not receive a negative signal.
- Events are idempotent and do not inflate counts after sync/retry.

---

# P2 — Similar-artist and multi-artist playlist discovery

## [ ] 8. Add "More like the artists you listen to" discovery

**User intent:** Recommend artists related to the user's actual listening habits, not just more tracks by the same artist.

**Implementation areas**
- `data/api/AfterLifeApiRepository.kt` (artist profiles and similar-artist support already exist)
- `data/discovery/RecommendationRepository.kt`
- `ui/viewmodel/AfterLifeViewModel.kt`
- Home/discovery UI components

**Tasks**
- Seed from normalized top artists in the current taste profile, not only library track counts.
- Fetch similar-artist lists for a bounded number of high-affinity seeds, using existing artist-profile cache.
- Combine results across seeds; count how many liked artists independently point to the same candidate.
- Rank candidates by weighted support from the user's top artists, genre compatibility, and freshness.
- Suppress artists the user repeatedly skips or explicitly dismisses.
- Add a discovery row explaining the connection, e.g. "Similar to Artist A and Artist B".
- Avoid excessive API requests with caching, bounded concurrency, and refresh cooldowns.

**Acceptance criteria**
- An artist supported by several of the user's preferred artists ranks above a candidate supported by only one similarly scored seed, all else equal.
- Results explain which preferred artists led to the suggestion.
- Empty/offline/error states do not break the home feed.

## [ ] 9. Discover playlists containing multiple artists the user listens to

**User intent:** Search for playlists that contain two or more artists the listener already enjoys. The more distinct preferred artists found in one playlist, the higher its priority.

**Implementation areas**
- `data/api/AfterLifeApiRepository.kt`
- `data/api/AfterLifeApiService.kt`
- `data/discovery/RecommendationRepository.kt`
- `ui/viewmodel/AfterLifeViewModel.kt`
- Home/discovery playlist UI

**Proposed algorithm**
1. Build a ranked set of the user's preferred artists from the taste profile, including affinity strength.
2. Search playlist candidates using several top-artist seeds and, where useful, similar-artist seeds.
3. Deduplicate candidate playlists by stable playlist ID/URL.
4. Resolve each candidate playlist URL through the existing Afterlife track-metadata endpoint to obtain its actual tracklist and artist credits.
5. Normalize and tokenize artist credits so featured artists and collaborations can be matched without counting the same artist twice.
6. Intersect playlist artists with the user's preferred-artist set.
7. Require at least **two distinct matching preferred artists** for the primary multi-artist recommendation row.
8. Rank first by number of distinct matches, then by the sum/strength of matched artist affinities, then by playlist relevance and useful track count.
9. Apply a modest penalty for very large playlists if the matching artists are only a tiny fraction of the lineup; do not let playlist size alone dominate.
10. Cache resolved lineups and use bounded concurrency/rate limits. Refresh stale metadata rather than resolving the same playlist on every home-feed load.

**Ranking principle**
- Five matching preferred artists should outrank four, assuming comparable match strength and playlist quality.
- For equal overlap counts, a playlist matching the listener's strongest artists should rank higher.
- One-artist playlists can appear in a separate "Artist playlists" row, but must not outrank the multi-artist row.

**Suggested explanation shown in UI**
- "Matches 4 artists you listen to: Artist A, Artist B, Artist C, Artist D."
- Do not claim a match based only on the playlist title or curator field; verify against its actual tracklist.

**Acceptance criteria**
- No playlist enters the multi-artist row unless at least two distinct preferred artists are found in its resolved tracklist.
- Duplicate playlist results from multiple search seeds appear once.
- Collaborations do not inflate the distinct-artist count.
- Playlist rank is monotonic with distinct matching artist count when other factors are equal.
- Failed/unavailable tracklists are skipped or shown as unverified, never falsely ranked as verified matches.
- Add tests for 1/2/3/4+ artist overlap, duplicate playlist candidates, featured artists, aliases, missing tracklists, and affinity tie-breaks.

## [ ] 10. Improve local playlist suggestions

**Tasks**
- Add multi-artist local mixes using artists that co-occur in the user's listening events or existing playlists.
- Detect artist pairs/groups that recur together without assuming correlation means causation.
- Generate "Your mix: Artist A + Artist B" only when there are enough tracks to make a useful playlist.
- Use stable playlist IDs and avoid generating duplicate suggestions with the same artist group.
- Keep user-created playlists separate from generated suggestions; never silently edit a user's own playlist.

---

# P2 — Download and library behaviour

## [ ] 11. Make download destination and visibility clear

**Current behaviour**
- Primary directory: app-specific external Music directory under `AfterLife/`.
- Fallback: internal app files directory under `music/AfterLife/`.
- Downloads are registered in Room and shown in the app's library/download UI.
- App-specific external files are not automatically visible in every file manager or the public Music collection.

**Tasks**
- Show the resolved download directory in Settings/Downloads and provide an "Open folder" or "Share file" action where Android permits.
- Decide whether users need an optional "Export to public Music" action. Keep app-private/app-specific storage as the default.
- Explain storage permission/visibility behaviour for current Android versions; avoid requesting broad storage access unnecessarily.
- Test unique filenames, interrupted downloads, retry cleanup, metadata tagging, and Room registration.
- Verify that the requested M4A default from TubeLens is reflected by actual response headers/file bytes and by Android extension detection.
- Preserve the original downloaded file if metadata embedding fails; tagging failure must not corrupt or discard a valid audio file.

**Acceptance criteria**
- User can find the exact saved location from the app.
- A completed download appears once in the library and has valid metadata.
- An interrupted/failed task does not leave a corrupt final file.
- Optional export creates a user-accessible copy without breaking the app's managed copy.

## [ ] 12. Verify streamed-track background download behaviour

**Current behaviour:** the active-track observer schedules a background full download for `ONLINE_STREAM` tracks. This is separate from the lyrics fetch.

**Tasks**
- Confirm whether automatic full download is intentional product behaviour or should be user-configurable.
- Prevent duplicate background downloads for the same catalog track.
- Respect network type, battery/data saver, available storage, and user cancellation.
- Ensure streaming remains immediate and is never blocked by background download.
- Reuse streamed metadata and cached lyrics when the download completes.
- Show clear download state and allow the user to disable automatic saving.

**Acceptance criteria**
- Starting a stream never waits for a full-file download.
- Repeatedly opening the same track does not enqueue duplicate downloads.
- User can cancel/disable background saving.
- Completion upgrades the existing stream/library identity rather than creating a duplicate song.

---

# P3 — Evaluation, performance, and quality

## [ ] 13. Build a small offline recommendation evaluation suite

- Create deterministic test fixtures for users with different artist/genre tastes.
- Measure artist coverage, genre coverage, novelty, repeat rate, early-skip rate, save rate, and catalog result failure rate.
- Compare the current heuristic against the hybrid ranker.
- Tune weights from observed outcomes; don't label hand-picked weights as "AI".
- Test cold-start behaviour for a new install with little or no history.

## [ ] 14. Add observability without collecting unnecessary personal data

- Add debug-only explanations for candidate source and ranking factors.
- Track API latency, cache hit rate, failed playlist resolutions, and lyrics lookup success/failure.
- Avoid logging full listening histories, raw lyric text, or personally identifying account data.
- Bound caches and concurrency to protect memory/network usage on low-end devices.

## [ ] 15. Privacy and user controls

- Document what listening data stays local and what is synced to Firestore.
- Provide clear controls to clear local listening history and reset taste profile.
- Do not upload raw listening events by default.
- Keep recommendation feedback collection transparent and minimal.
- Ensure deletion/reset also invalidates derived recommendation caches.

---

## Suggested implementation sequence

1. Stop failed cloud reads from being reconciled as empty; establish one local-first sync contract.
2. Fix theme versioning and custom-theme deletion semantics.
3. Add canonical track identity and a read-only duplicate audit; back up before any merge.
4. Unify cloud writes behind the worker/outbox and verify tombstones.
5. Prevent duplicate Room rows when downloads complete.
6. Add sync state-machine, migration, and two-device tests.
7. Simplify Jam placement and lobby/active-room information architecture.
8. Consolidate duplicated mini-player components and refine Now Playing.
9. Continue listening-data, lyrics, recommendation, discovery, and download work.
10. Add evaluation, diagnostics, and privacy controls.

## Definition of done

- Sync never treats failed cloud reads as empty collections.
- Theme settings are local-first, versioned, and resistant to stale cloud overwrites.
- Track identity is consistent across stream, download, Room, and Firestore; duplicate cleanup is backed up and reversible.
- Acknowledged deletion tombstones prevent stale-cloud resurrection.
- Room migrations preserve user data.
- Home and Now Playing expose Jam without repeating a large live badge.
- Mini-player UI has one shared implementation and the player has a clear hierarchy.
- Jam lobby and active-room flows are independently understandable and tested.
- Every P0/P1 task has automated tests and migration coverage where relevant.
- Recommendation results have explainable score breakdowns.
- Multi-artist playlists are verified from tracklists and ranked by distinct artist overlap.
- Lyrics for streamed songs persist across app restarts and are reused after download.
- Playback and downloads remain responsive when metadata, recommendation, or lyrics services are unavailable.
- No feature silently uploads raw listening history or changes user-created playlists.
