# AfterLife — Product & Engineering TODO

> Working roadmap based on source review of the current `main` branch.
> Scope: artwork/image pipeline reliability, sync integrity, player/Jam UX, listening data, recommendations, lyrics, and downloads.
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

# P0 — Artwork pipeline reliability, instant local covers, and memory stability

**Product objective:** make artwork feel immediate and stable throughout AfterLife. A cover that has already loaded must not be fetched, decoded, or visibly reloaded again during ordinary foreground scrolling without a real reason. Keep memory bounded; do not solve this by retaining every bitmap forever or disabling Android memory-pressure handling.

**Important engineering boundary:** “never reload under any circumstance” is not a valid Android guarantee. The OS can reclaim memory, a process can be killed, files can be removed, URI permissions can be revoked, and a user can replace artwork. The requirement is **no unjustified reload**: while the app is foregrounded, the source and artwork revision have not changed, and the bitmap is still in the configured cache, revisiting an item must reuse the existing decoded image. After a legitimate eviction, local art must be decoded from its local source and cached remote art must be served from Coil's disk cache when available; it must not make an unnecessary network request.

**What the current source review has established (verify against the current branch before editing):**

- SharedComponents.kt: prefetchArtworkUrls() creates keys as \${modelKey}_\${tier.name}, while MosaicTile() creates keys as \${path}_MOSAIC_\${maxPx}. These are different keys, so mosaic prefetch cannot satisfy the visible mosaic request through the intended memory-cache lookup.
- PlaylistMosaicArtwork() uses ArtworkTier.THUMBNAIL.maxPx (the enum's fixed 192 px value) for its single-cover branch rather than the device-resolved thumbnail dimension. This can produce a different size/cache variant from normal thumbnail requests and from the current adaptive budget.
- resolveArtworkModel() calls File.exists(). It is called from AlbumArtwork() during composition. isUsableArtworkPath() also calls File.exists(), and PlaylistMosaicArtwork() filters the entire supplied cover-path list before taking four entries. These checks can perform filesystem metadata I/O on the UI thread.
- AlbumArtwork(), ArtworkBannerImage(), and MosaicTile() remember whether a custom cache key is present. That Boolean is only a snapshot; it does not observe later Coil cache eviction. AlbumArtwork() also uses this snapshot to gate its loading-state callback.
- ArtworkPaletteExtractor.kt performs a separate 96 × 96 Coil decode with memory caching disabled when extracting dynamic player colours. The display request and palette request can therefore read/decode the same artwork separately; concurrent misses are not explicitly deduplicated.
- AfterLifeViewModel.prefetchShelvesArtwork() prefetches an initial group of thumbnail and portrait artwork. Individual Home rails also prefetch lookahead images, the mixes rail prefetches collage tiles, and playback prewarms upcoming Hero artwork and palettes. These paths need one bounded, deduplicated scheduling policy.
- MemoryBudget.kt sizes Coil's memory cache using physical RAM and a heap fraction, but also uses largeMemoryClassMb as a high-memory tier signal. The manifest enables android:largeHeap="true". This can influence tier selection, thumbnail bitmap format, and decode/fetch parallelism without proving that the device has more physical RAM.
- WrappedCardImageRenderer.kt has a separate BitmapFactory.decodeStream() / decodeFile() artwork path without target-size sampling. It is not the ordinary scrolling path, but all manual image decoders must be inventoried and bounded.
- The app already uses one application-level Coil ImageLoader, adaptive artwork tiers, an artwork memory cache, a Coil disk cache, local cover files, and memory-trim callbacks. Preserve these useful foundations unless profiling proves a specific part is harmful. Do not add a second image loader or a second redundant HTTP disk cache.

## [ ] ART-00 — Establish a reproducible image-performance baseline before changing behaviour

**Implementation areas**
- AfterLifeApplication.kt
- MemoryMonitor.kt
- SharedComponents.kt
- HomeFeedComponents.kt
- AfterLifeViewModel.kt

**Tasks**
- Record the exact commit, Android/API level, physical RAM, ActivityManager.isLowRamDevice, normal memory class, large memory class, app heap limit, device density, and display refresh rate used for each baseline run.
- Profile the current build before modifying it. Capture startup-to-first-artwork, cold local-art load, warm local-art revisit, warm remote-art revisit, Home initial render, long Library scroll, back-scroll, screen switch/return, Now Playing track skip, and return from background.
- Use Android Studio Memory Profiler/heap dumps and Perfetto or Android Macrobenchmark/FrameTiming metrics. Capture total PSS, native heap, Java heap, Coil memory-cache bytes, bitmap allocation bytes where available, GC activity, decode work, main-thread stalls, and frame timing.
- Test with a realistic library and mixed source set: local private cover files, MediaStore/content URIs, remote URLs, missing files, corrupt files, repeated artwork, and artwork at different dimensions.
- Establish baseline counts for visible requests, prefetch requests, memory-cache hits/misses, disk-cache hits, source fetches, decodes, failures, cancellations, and repeated loads of the same canonical artwork key.
- Distinguish a real process crash/OS process kill from an artwork request failure, an AsyncImage state transition, and a normal lazy-item disposal/recomposition. Use Logcat and ApplicationExitInfo where available; do not call every missing image a crash.

**Acceptance criteria**
- A repeatable baseline report exists for at least one low-memory device and one mainstream device.
- Every later performance claim is compared against the same dataset, device, build type, and scroll journey.
- No optimisation is accepted merely because the code looks faster; profile evidence must show what improved and what regressed.

## [ ] ART-01 — Create one canonical artwork identity and cache-key system

**Primary file:** SharedComponents.kt

**Tasks**
- Introduce one non-UI artwork identity/key builder used by every visible request, placeholder lookup, prefetch request, palette lookup, and cache diagnostic.
- Separate source identity from presentation variant. The canonical source identity should distinguish local file, content URI, and remote URL without accidentally treating different sources as the same image.
- Include the presentation variant in the key: resolved target pixel dimensions, tier, transformations/crop semantics, and any bitmap configuration that changes the cached output.
- Include a content revision so replacing an image at the same path/URL cannot silently keep displaying stale cached pixels. For local files, use a reliable revision (for example canonical path + last-modified + length, or a persisted artwork revision/content hash). For remote assets, prefer a versioned URL or explicit server revision/ETag policy where available.
- Normalize equivalent local source representations only when they truly identify the same file. Do not conflate file://, absolute paths, and content:// URIs without proving equivalence.
- Fix the confirmed prefetch/display mismatch: mosaic prefetch and MosaicTile must build exactly the same key.
- Fix the single-cover PlaylistMosaicArtwork variant: use a device-resolved tier/size and the same request factory/key as the corresponding prefetch. Do not use the enum's fixed maxPx if the actual display request uses an adaptive budget.
- Remove ad-hoc string interpolation for cache keys from individual composables and helper functions.
- Add key-versioning so a future change in transformations/decoding cannot reuse incompatible entries from an older key scheme.
- Ensure placeholderMemoryCacheKey points to a real, compatible lower-resolution variant of the same canonical source.

**Acceptance criteria**
- A single artwork source + variant produces the same key from visible rendering, prefetching, placeholder lookup, palette lookup (where applicable), and diagnostics.
- Tests prove mosaic prefetch is a memory-cache hit when MosaicTile displays the same source.
- Different sizes/transformations/revisions never collide.
- Replacing a local cover at the same path displays the new artwork rather than stale cached pixels.

## [ ] ART-02 — Centralize ImageRequest construction

**Primary file:** SharedComponents.kt

**Tasks**
- Add a small ArtworkRequestFactory (or equivalent) that builds all artwork ImageRequests. It must be the only place that decides source model, canonical key, resolved size, bitmap config, precision, transformations, memory/disk policy, placeholder variant, and crossfade.
- Route AlbumArtwork, ArtworkBannerImage, MosaicTile, and prefetchArtworkUrls through this factory. Do not leave a second request-building implementation hidden in a screen or repository.
- Keep the existing single application-level Coil ImageLoader. Confirm every image callsite uses that loader; search for accidental ImageLoader.Builder, ImageLoader(context), or other independent loaders and remove unintended instances.
- Keep request dimensions in physical pixels. Convert from dp using current density only at a well-defined boundary; do not mix enum dp assumptions with pixel values.
- Request no more pixels than the rendered component needs, allowing only a small quality headroom. Hero/portrait/thumbnail/mosaic variants must be bounded and explicitly tested on high-density screens.
- Keep memory caching enabled for normal visible artwork. Keep Coil disk caching enabled for cacheable remote artwork. Do not disable cache policies on normal display requests.
- Use hardware bitmaps for normal UI display only where supported and compatible with the transformations. Use software bitmaps only for operations that genuinely require pixel access (such as palette analysis).
- Ensure all transformations are part of request identity and that the same output variant is requested by prefetch and display.
- Avoid unnecessary crossfade on a warm memory-cache hit or a previously displayed stable image. A crossfade must not make every ordinary revisit look like a reload.
- Verify Coil 2.7.0 API behaviour before using version-specific request priority, cache, or cancellation APIs. Do not copy Coil 3-only APIs into this Coil 2.7.0 project.
- Keep network and local fetch/decode work off the main thread using Coil's dispatchers. Do not manually decode images in composable bodies.

**Acceptance criteria**
- All ordinary artwork requests are built through the same factory.
- No image request uses an unbounded/original-size decode for a thumbnail or card.
- A warm memory-cache hit displays without a shimmer/crossfade flash.

## [ ] ART-03 — Remove filesystem and source-validation work from composition

**Primary file:** SharedComponents.kt

**Tasks**
- Remove File.exists() and other filesystem operations from resolveArtworkModel() when called from composables. A composable should receive a resolved source model or pass a path/URI directly to Coil and let the asynchronous fetcher report failure.
- Move source validation, canonical-file resolution, and any directory/stat work to a repository or background dispatcher. Cache the resolved result where its lifetime and invalidation are explicit.
- Fix PlaylistMosaicArtwork() so it does not call isUsableArtworkPath() on every supplied path during composition. If only four images are displayed, select a bounded candidate set before background validation; preferably use already-validated artwork metadata from the caller.
- Audit every callsite of resolveArtworkModel() and isUsableArtworkPath() to ensure none performs disk I/O on Main.
- Do not open streams, query ContentResolver, read file bytes, call BitmapFactory, or inspect image dimensions synchronously from a composable.
- Add a debug StrictMode test/run that detects disk reads on the main thread while opening Home, Library, Search, Playlists, Artist, and Now Playing.
- Keep file existence checks out of hot scroll paths. Coil should receive a File/Uri model and handle missing/unreadable sources asynchronously.

**Acceptance criteria**
- No artwork composable performs filesystem, ContentResolver, network, or bitmap-decoding work on the main thread.
- Opening and scrolling artwork-heavy screens produces no StrictMode disk-read violations attributable to artwork.
- A missing local file results in a controlled error/fallback rather than blocking composition.

## [ ] ART-04 — Make image state lifecycle-safe and eliminate false reload visuals

**Primary file:** SharedComponents.kt

**Tasks**
- Rework AlbumArtwork, ArtworkBannerImage, and MosaicTile so Coil's request/painter state is the source of truth for loading, success, and failure.
- Remove the remembered isAlreadyInMemoryCache Boolean as a long-lived authority. A memory-cache lookup is only a point-in-time observation and must never prevent a real loading transition after eviction.
- Do not set the visual state to LOADED merely because a cache lookup returned a value before the actual request completed. Conversely, do not show a shimmer for an image already available in the memory cache.
- Ensure state is keyed by the canonical artwork identity + presentation variant, not by list position, item index, or a title that may be reused.
- Ensure an old request finishing after the item model changes cannot update the new item's visual state. Tie callbacks/state to the exact request identity.
- Ensure changing localPath, remoteUrl, source revision, tier, or rendered dimensions creates the appropriate new request and state transition.
- On ordinary lazy-item disposal/recomposition, allow Coil's memory cache to satisfy the new request without a visible fallback/shimmer flash.
- Keep the last valid image visible during a non-essential replacement request only when it belongs to the same UI item and product behaviour requires continuity; never let recycled list rows show another track's artwork.
- Show a fallback only after a definitive failure or when there is genuinely no artwork. Do not show a fallback between a memory-cache miss and a successful disk/local decode.
- Make retry policy source-aware: do not repeatedly retry a missing local file; allow bounded retry for genuinely transient URI/network failures; do not create infinite request loops.
- Log the real Coil error in debug builds. Distinguish missing file, permission-denied URI, unsupported/corrupt format, HTTP failure, timeout, cancellation, and memory-pressure eviction.
- Remove shimmer/crossfade on a warm cache hit. Do not animate a stable image just because its composable was recreated.

**Acceptance criteria**
- Scrolling away and back to a recently seen image while its bitmap remains cached never shows a blank, shimmer, fallback, or unnecessary crossfade.
- A model change can never briefly display the previous row item's image.
- A genuine failure is diagnosable from its error category and request key without exposing full private paths/URLs in production logs.

## [ ] ART-05 — Replace scattered prefetch calls with one bounded artwork prefetch scheduler

**Implementation areas**
- SharedComponents.kt
- HomeFeedComponents.kt
- AfterLifeViewModel.kt
- AfterLifeApplication.kt

**Tasks**
- Inventory all current prefetch sites: initial Home shelves, Quick Picks, album/artist/playlist rails, online mixes/mosaic covers, and next/next-next playback Hero covers.
- Route all prefetch requests through one application-scoped scheduler. Keep visible requests higher priority than speculative requests; verify the supported priority API in Coil 2.7.0 before applying it.
- Deduplicate by the exact canonical request key, including in-flight requests. Do not schedule the same source/variant repeatedly while an earlier request is queued or decoding.
- Bound both queue size and concurrent speculative decodes. Derive sensible limits from device tier and available memory; do not enqueue an unbounded collection.
- Prefetch only a small lookahead near the visible viewport. Do not prefetch an entire shelf merely because its composable entered composition.
- Use distinct() on canonical artwork requests before enqueueing. Cap the total number of requests generated by each scroll update, including collage cover lists.
- Cancel or discard obsolete prefetch work when the user rapidly scrolls in the opposite direction, leaves the screen, changes account/feed, or the app enters the background.
- Do not allow speculative requests to occupy all decoder/fetcher capacity while visible items are waiting.
- Do not prefetch low-value content during memory pressure, data saver, or constrained cellular conditions. Local artwork may be treated separately from network prefetch.
- Re-check the current memory cache before enqueueing and again before doing expensive work where possible.
- Coordinate the upcoming-track Hero prewarm with visible player artwork so the same image is not decoded concurrently under two different variants without a deliberate reason.
- Keep prefetching opportunistic: if it fails or is canceled, visible image loading must still work normally.

**Acceptance criteria**
- Repeated scroll updates do not schedule duplicate in-flight requests for the same key.
- Visible requests are not delayed behind a large speculative queue.
- Prefetch request count and memory usage remain bounded on low-memory devices.
- Prefetching a source followed by displaying the same variant produces a memory-cache hit.

## [ ] ART-06 — Correct memory budgets, device-tier selection, and memory trimming

**Implementation areas**
- MemoryBudget.kt
- MemoryMonitor.kt
- AfterLifeApplication.kt
- AndroidManifest.xml

**Tasks**
- Re-evaluate the 0.9% physical-RAM artwork budget, minimum/maximum cache sizes, and 25% heap guard using measurements from real devices. Do not assume one percentage is optimal for every OEM/device.
- Base low/standard/high image tiers on reliable signals: isLowRamDevice, normal app memory class, runtime heap limit, and observed process memory pressure. Do not treat largeMemoryClass as proof of more physical RAM.
- Audit the interaction between android:largeHeap="true" and largeMemoryClassMb >= 512. Remove largeHeap unless profiling proves it is required for a separate feature and its impact is acceptable. If it remains, do not let it silently upgrade image quality/concurrency tier.
- Ensure memory-cache target calculations cannot exceed a defensible app/process budget after accounting for playback, Compose, native allocations, database, audio buffers, and non-Coil bitmaps.
- Do not claim that a Java-heap fraction guarantees safety: bitmap pixel buffers can live in native memory. Monitor total PSS/native memory as well as Java heap and Coil cache bytes.
- Re-evaluate decoder/fetcher parallelism. More parallel decoders are not automatically faster on a low-end CPU or memory-constrained phone; measure queue latency, allocation spikes, and frame jank.
- Keep thumbnail formats consistent and deliberate. Do not use ARGB_8888 on thumbnails merely because largeHeap made the reported heap class look larger. Verify transparency, image quality, and memory trade-offs before choosing RGB_565.
- Keep Hero dimensions bounded and only use Hero variants in genuinely large artwork surfaces. Avoid loading Hero-sized bitmaps into list rows.
- Review the background grace timer and onTrimMemory() policy. Preserve cache while foregrounded and avoid unnecessary manual clears, but continue to respect real OS memory pressure so background audio playback is not endangered.
- Ensure a user-visible “clear image cache” action is explicit and does not run automatically during normal browsing.
- Update memory comments/documentation to describe measured behaviour accurately; remove statements such as “OOM is impossible” that a cache fraction cannot guarantee.

**Acceptance criteria**
- Low-memory devices remain within a measured PSS/native-memory budget during long scrolling and background audio playback.
- largeHeap no longer causes an unjustified high-memory artwork tier.
- Memory trimming happens for legitimate pressure/background policy, not as a side effect of ordinary in-app navigation.
- Image quality remains crisp at actual display size without allocating hero-sized bitmaps for thumbnails.

## [ ] ART-07 — Remove duplicate artwork decoding from dynamic palette extraction

**Primary file:** ArtworkPaletteExtractor.kt

**Tasks**
- Deduplicate concurrent palette work by canonical artwork identity/revision. If multiple UI surfaces or preload jobs request the same palette, share one in-flight result.
- Avoid a second full source read/decode when a compatible decoded image result is already available from Coil.
- Prefer extracting swatches from an existing successful result or a deliberately bounded small decode. Do not retain a second large bitmap solely for colour extraction.
- Keep palette extraction on Dispatchers.IO/default CPU work as appropriate; never run Palette generation on the main thread.
- Preserve correct bitmap ownership: never recycle a bitmap owned by Coil or currently used by the UI. Only recycle bitmaps created exclusively for palette extraction.
- Keep the swatch cache lightweight and bounded. Key it with the same canonical artwork revision so changed cover art cannot reuse stale colours.
- Avoid racing rememberArtworkDynamicPalette() and preloadArtworkPalette() for the same track.
- Preload only the active/upcoming tracks needed for a genuinely immediate player transition; cancel obsolete palette work after rapid track skips.
- Make palette failures non-blocking and fall back to the normal theme without retry loops.

**Acceptance criteria**
- One uncached artwork does not trigger multiple simultaneous palette decodes.
- Palette extraction does not reread/redecode the same artwork when a reusable decoded result is already available.
- Track skips remain responsive and palette work never blocks audio playback or UI rendering.

## [ ] ART-08 — Make local artwork storage reliable, bounded, and cache-invalidating

**Implementation areas**
- LocalAudioMetadataParser.kt
- MusicRepository.kt
- Entities.kt
- MusicDaos.kt

**Tasks**
- Preserve the current good design: extract embedded artwork at import/repair time and save it under the app's private covers directory. Do not reopen the original audio file or extract embedded artwork when rendering a list row.
- Verify that local TrackEntity artwork paths point to a durable stored image when artwork has been extracted. Keep remote URLs separate from local paths.
- Make cover writes atomic: write to a temporary file, finish/flush, then rename/replace so Coil never reads a partially written JPEG.
- Persist an artwork revision or otherwise invalidate memory/disk entries when a saved cover is replaced at the same destination path.
- Ensure two tracks sharing one album reuse one stored album-cover file where appropriate; avoid creating multiple identical files for every track.
- Bound incoming artwork byte size, dimensions, pixel count, and decode allocation before allocating a bitmap. Treat malformed or oversized metadata as a failed cover, not a crash.
- Keep the existing dimension cap/sample decode, but validate orientation, image format, alpha/transparency expectations, and output quality on representative MP3/M4A/FLAC/OGG/Opus files.
- Check SAF/content URI permission lifetime. If a URI is required after import, persist permission where permitted or store an app-private artwork copy so later UI reads do not depend on a temporary grant.
- Do not run repairMissingLocalCovers() as part of ordinary screen composition or scrolling. It must remain an explicit/background maintenance task with bounded work.
- Verify that artwork files are not deleted while Room tracks, playlists, playback state, or notification metadata still reference them.
- Add safe cleanup for orphaned cover files only after proving they are unreferenced; never delete a shared album cover still used by another track.

**Acceptance criteria**
- Scrolling a local library reads the already-extracted cover file, not the original audio file or MediaStore album art.
- Replacing artwork updates the visible image and palette.
- Interrupted imports cannot leave a partial cover file that is mistaken for a valid cached image.
- A missing/permission-revoked source degrades gracefully and is diagnosable.

## [ ] ART-09 — Audit every non-Coil image decoder and artwork consumer

**Implementation areas**
- WrappedCardImageRenderer.kt
- PlaybackService.kt
- NotificationArtworkFallback.kt
- Search the entire app for BitmapFactory, ImageDecoder, MediaMetadataRetriever, toBitmap, BitmapDrawable, decodeStream, decodeFile, and direct image/network reads.

**Tasks**
- Create an inventory of every bitmap decoder, including export/share cards, notification artwork, dynamic palette extraction, metadata import, and any screen-specific image helpers.
- Keep Coil as the default loader for UI artwork. Manual decoders must be limited to operations that genuinely need a standalone bitmap (for example, exporting a share image).
- For manual decoding, read bounds first, decode to the actual target dimensions with sampling, cap input bytes/pixel count, and execute off the main thread.
- Inspect WrappedCardImageRenderer.loadArtworkBitmap(): it currently decodes local/remote image streams without explicit target-size sampling. Bound the result to the rectangle being drawn and avoid allocating the source's full resolution.
- Ensure any remote image read in a share/export path has timeouts, response-size limits, cancellation, and a deterministic fallback. It must not be used by normal scrolling UI.
- Inspect notification artwork handling: bound compressed input bytes and decoded dimensions; keep notification image work separate from the main UI cache where appropriate, but avoid redundant full-size decoding.
- Do not recycle shared Coil bitmaps. Do not keep large temporary bitmaps after export or notification creation.
- Ensure imported audio metadata parsing remains background work and is never triggered by rendering a list item.

**Acceptance criteria**
- Every decoder has a documented reason, target dimensions, threading policy, size bounds, and ownership/recycling rule.
- No manual full-resolution decode occurs in an ordinary scroll/render path.
- Export/notification artwork works without causing memory spikes or blocking playback/UI.

## [ ] ART-10 — Make lazy lists and Compose artwork composition stable

**Implementation areas**
- SharedComponents.kt
- HomeFeedComponents.kt
- LibraryScreen.kt
- PlaylistsScreen.kt
- UnifiedSearchOverlay.kt
- All other screens/components that call AlbumArtwork, ArtworkBannerImage, PlaylistMosaicArtwork, or MosaicTile.

**Tasks**
- Search every artwork composable callsite and audit its surrounding LazyColumn/LazyRow/LazyGrid item identity.
- Ensure lazy items use stable, unique, Bundle-saveable keys based on track/album/playlist/artist identity. Do not use list index, mutable display title, or a non-unique hash as the key.
- Ensure heterogeneous lazy lists provide accurate contentType so Compose does not reuse incompatible slots.
- Check that a recycled slot cannot retain the previous item's image state, loading state, retry counter, or palette.
- Keep artwork component parameters stable/immutable where practical. Avoid passing newly allocated request/model objects on every unrelated recomposition.
- Confirm playback position ticks, download byte-progress ticks, theme animations, and unrelated screen state do not rebuild every artwork request.
- Preserve the existing position-free ActiveTrackStatus projection; verify artwork-heavy screens collect only the state they need.
- Keep list data transformation, path filtering, deduplication, and expensive sorting outside item composables.
- Avoid unnecessary nested Lazy layouts and unbounded Column item construction in large lists.
- Do not add key() or remember() indiscriminately; prove slot identity and request stability with Compose tracing/tests.

**Acceptance criteria**
- Updating one row does not cause unrelated artwork rows to issue new image requests.
- Moving/reordering a track preserves the correct item state and artwork.
- Reusing a lazy slot never flashes the previous item's cover or fallback.

## [ ] ART-11 — Add artwork diagnostics that explain every reload

**Implementation areas**
- MemoryMonitor.kt
- SharedComponents.kt
- AfterLifeApplication.kt
- Settings/debug diagnostics UI as appropriate.

**Tasks**
- Add debug-only structured artwork events with a short opaque source ID/canonical-key hash, request variant, target dimensions, request start/end, result, Coil data source (memory/disk/network/local as exposed by Coil 2.7), cancellation, failure category, and elapsed time.
- Record memory-cache hit/miss and cache eviction/trim events where observable. Do not log full private file paths, raw content URIs, signed URLs, account IDs, or other sensitive data.
- Record the reason a request was started again: new source identity, new artwork revision, new size/variant, prior request canceled, composable disposed/recreated, memory eviction, disk/local reload, network fetch, explicit retry, or process restart.
- Record in-flight duplicate requests and cache-key mismatches in debug builds.
- Add a compact diagnostics snapshot: Coil cache bytes/max bytes, process PSS, Java/native heap, outstanding decode/prefetch counts, recent failures, and recent reload reasons.
- Make it possible to distinguish a memory-cache hit from a local-file reread and from a remote network download.
- Add ApplicationExitInfo/crash/ANR inspection where supported to separate an actual process death from an image-level fallback.
- Keep diagnostics low overhead and disabled or privacy-sanitized in release builds.

**Acceptance criteria**
- A developer can explain why a given artwork was loaded again without guessing.
- Debug output identifies whether the repeat was caused by request identity, cache eviction, composition lifecycle, local source I/O, or network.
- Diagnostics do not expose user file paths or private URLs in production.

## [ ] ART-12 — Add automated correctness and lifecycle tests for the artwork pipeline

**Implementation areas**
- Existing AdaptiveMemoryPerformanceRobolectricTest.kt
- Add focused unit/instrumentation/Compose/Macrobenchmark tests as appropriate.

**Tasks**
- Test canonical key equality between prefetch and display for MOSAIC_TILE, THUMBNAIL, PORTRAIT, and HERO variants across low/standard/high memory budgets.
- Test that MosaicTile and the single-cover PlaylistMosaicArtwork branch consume the exact prefetched variant.
- Test that changing source revision at the same file path invalidates stale artwork and palette entries.
- Test that two different files/URIs with similar names do not collide.
- Test that a memory-cache hit is recognised by the actual Coil request, not a stale remembered Boolean.
- Test local missing file, corrupt image, oversized image, unsupported format, content URI access, and revoked permission.
- Test that local image rendering never invokes a network fetch.
- Test that repeated prefetch calls share/deduplicate in-flight work and remain queue-bounded.
- Test that a visible request is not starved by speculative prefetch.
- Test model changes during an in-flight request; late results must not update the new item's UI state.
- Test ordinary scroll-away/scroll-back with memory cache warm: no new source read/decode, no visible shimmer/fallback/crossfade.
- Test legitimate memory eviction: no stale/wrong artwork; reload from local source or disk cache is allowed and must be identified as an eviction-driven reload.
- Test background/foreground, app process recreation, explicit cache clear, onTrimMemory, theme change, account change, and fast track skipping.
- Add Compose tests for Library, Home rails, Search, Playlists, Artist, mini-player, and Now Playing artwork.
- Add Macrobenchmark journeys for a large library, repeated vertical/horizontal scrolling, fast fling, reverse scroll, open/close Now Playing, and background/foreground.
- Run low-memory tests while music is playing to verify that image work does not cause audio underruns, ANRs, or process termination.

**Acceptance criteria**
- Tests cover both warm-cache reuse and legitimate reload behaviour.
- The confirmed mosaic cache-key mismatch has a regression test.
- No test relies only on asserting that a placeholder exists; assert the actual cache/data-source/request behaviour.

## [ ] ART-13 — Define measurable artwork UX release gates

**Tasks**
- Use ART-00 measurements to set device-specific p50/p95 targets for cold local decode, warm revisit, remote disk-cache revisit, and first visible artwork.
- For a warm memory-cache hit, require the image to be immediately available without source read/decode, shimmer, fallback, or crossfade flash.
- During repeated foreground scrolling with unchanged artwork and no memory-pressure eviction, target zero duplicate fetches/decodes for an already-warm canonical request key.
- For a previously cached remote cover after memory eviction, verify offline display from Coil disk cache without a network request.
- For local artwork after memory eviction, allow one bounded local file decode; do not mislabel this legitimate decode as a network reload.
- Set a maximum bounded prefetch queue and an image-memory budget for each tested device tier; prove both remain bounded throughout a long scroll.
- Use Android Macrobenchmark frame timing to ensure artwork loading does not introduce main-thread stalls or sustained scroll jank. Compare against baseline on the same hardware.
- Track image failure rate, duplicate decode rate, memory-cache hit rate, disk-cache hit rate, network request rate, and visible placeholder duration in debug/benchmark builds.
- Do not claim “1000× faster” without measured evidence. The release gate is a substantially lower repeat-load/decode count and measurable p95/jank improvement, with no regression to audio playback or process stability.

**Definition of success for artwork**
- Revisit a warm artwork item: memory-cache hit, no new source read/decode, no visible reload animation.
- Scroll through a large library: only visible and near-visible artwork is requested; prefetch stays bounded and does not starve visible work.
- Return to a recently viewed screen: cached artwork is reused if it remains in cache.
- After legitimate cache eviction: the source is correctly reloaded, with the cause observable; local artwork never triggers a network request.
- Change a cover: the new image and matching palette appear; stale cache entries are not shown.
- Under memory pressure: cache trims safely, background playback remains stable, and the app does not retain unbounded bitmaps.

**Engineering references**
- Android bitmap memory guidance: https://developer.android.com/topic/performance/memory/bitmaps
- Android efficient bitmap decoding: https://developer.android.com/topic/performance/graphics/load-bitmap.html
- Compose performance and stable lazy-layout keys: https://developer.android.com/develop/ui/compose/performance/bestpractices
- Compose performance overview: https://developer.android.com/develop/ui/compose/performance
- Coil documentation: https://coil-kt.github.io/coil/

**Agent execution rules**
- Re-read the current file and current source before every implementation pass; line numbers and code may have changed.
- Fix one coherent ticket at a time. Do not combine a broad image rewrite with unrelated sync, player, Jam, or recommendation changes.
- Before changing code, state the observed failure mechanism and the measurement/test that proves it.
- Preserve the single shared Coil ImageLoader and existing offline/local-first playback behaviour.
- Do not increase cache sizes, enable largeHeap, disable memory trimming, or increase decoder concurrency as a substitute for fixing cache identity and duplicate work.
- Do not delete existing memory-management behaviour until profiling proves it is wrong and background playback safety is re-tested.
- After each ticket: run focused tests, full unit tests, build the app, inspect the diff, and update this TODO with exact files changed, test results, and any remaining uncertainty.
- Do not mark a ticket complete because code was edited. Mark it complete only after its acceptance criteria pass on a real device or an appropriate automated test.

---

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


# P0/P1 — Download pipeline speed, reliability, and correctness

**Product objective:** make a user-requested download start quickly, fetch the intended recording, survive interruptions, reuse bytes already received during playback, produce a verified offline asset, and register it exactly once. Downloads must never make playback, scrolling, search, or other foreground interactions feel slower.

**Current implementation findings from source review (re-verify before editing):**

- `AfterLifeApiRepository.searchSongs()` calls the AfterLife catalogue API at `/api/v1/search`, defaulting to `source=apple`. Results become `OnlineTrack` objects containing a catalogue URL and metadata.
- `SongDownloadManager.executeDownload()` uses the catalogue URL to build `/api/v1/track/download`. `buildAudioEndpointUrl()` currently sends `url`, `format`, `fetch_lyrics=false`, and `enrich_album_data=false`, but does not send `stream=true`.
- The TubeLens AfterLife backend defaults `/api/v1/track/download` to `stream=false`. In this mode, `download_by_url()` resolves the track, asks Antra to download/process it, and returns a completed file through `FileResponse`. The phone waits for this server-side work before receiving the completed file.
- The backend also has an opt-in `stream=true` path. It can relay native bytes for supported source/format combinations (currently Apple AAC/M4A/ALAC, Qobuz FLAC, and Tidal FLAC/AAC/M4A). Unsupported combinations and relay failures fall back to the normal Antra download path. This is not a universal fast path and must not be assumed to work for every track.
- The Android app already has a useful shared Media3 `SimpleCache` (250 MB LRU), playback prewarming, and `CacheWriter` export/completion. The download manager can reuse cached stream bytes, but cache reuse depends on playback and download using the exact same cache key/URL, including query parameters and format.
- `SongDownloadManager` currently limits work to one active download. Its jobs live in an in-memory `CoroutineScope(SupervisorJob() + Dispatchers.IO)`; Room stores task rows, but Room persistence alone does not restart the actual coroutine after process death.
- The direct OkHttp path uses a blocking `Call.execute()`, writes a temporary `.part` file, and deletes that file on transfer exceptions. There is no persisted HTTP Range/validator-based resume protocol in this path.
- `DownloadTaskDao.updateTaskState()` writes `bytesDownloaded` and `totalBytes` on every call, defaulting both to zero. Stage-only updates can therefore erase previously recorded byte counters. This should be separated from progress updates or changed to preserve existing counters when no new values are supplied.
- Progress is based mostly on audio bytes. When content length is unknown, the current implementation advances a synthetic percentage; the UI does not show measured throughput or a reliable ETA. Tagging, metadata, artwork and MediaStore publication are not represented as separately measurable work.
- Metadata/lyrics lookup and cover preparation happen after the audio transfer. Some work can start earlier and run concurrently, provided concurrency is bounded and the audio path is not starved.
- Metadata embedding failures are currently swallowed with `runCatching`. Public Music publication is best-effort, and `PublicMusicExporter` inserts a new MediaStore row rather than using a durable idempotency key. Failures between publication, Room registration and task completion can leave orphaned files or duplicate public entries on retry.
- `findBestTrackMatch()` scores title/artist matches and returns the highest-scoring candidate (or the first result) even when no meaningful confidence threshold is met. Download resolution can therefore select the wrong version. Recommendation items with `ytm:` identifiers are also re-resolved by text rather than preserving a provider-specific source identity.
- Manual downloads currently pass `skipIfAlreadyInLibrary = false`; completed downloads are not reliably deduplicated before another manual download is queued.
- The public `/afterlife/*` entry point in TubeLens redirects to a Cloudflare Quick Tunnel published by a long-running GitHub Actions runner. This is a development/temporary-hosting dependency and should not be treated as the final production media-delivery architecture.

**Design constraints**
- Keep the current Room primary keys and playlist/history foreign keys. The canonical cross-device `trackUid` work belongs to the track-identity roadmap; download tasks must carry that identity when known, not invent a competing one.
- Keep the current shared Media3 cache unless measurements prove it is harmful. Do not add a second competing full-audio cache.
- Native relay is an optimisation, not a correctness requirement. Fall back safely when a source, format, range request, or upstream mirror cannot support it.
- Never merge tracks or declare a successful restore based only on title/artist similarity.
- Do not make a download wait for optional lyrics, artwork, or cloud sync before the verified audio asset becomes playable offline.
- Preserve user-edited metadata and the original valid audio if optional tagging/enrichment fails.

## [ ] DL-00 — Establish a reproducible download-performance baseline

**Implementation areas**
- `data/download/SongDownloadManager.kt`
- `data/api/AfterLifeApiRepository.kt`
- `playback/StreamCacheManager.kt`
- `playback/PlaybackController.kt`
- `data/download/PublicMusicExporter.kt`
- TubeLens `afterlife/app/routers/metadata.py` and `afterlife/app/streaming.py`

**Tasks**
- Record the exact Android commit, backend commit, device/API level, physical RAM, low-RAM classification, available storage, network type, signal quality, and selected audio format for every benchmark.
- Measure cold download, warm catalogue resolution, download after partial playback cache, download after 100% playback cache, retry after a network interruption, restore from cloud, and bulk download.
- Capture client timings separately: tap-to-task-created, task-created-to-resolving, source-resolution duration, request-to-first-byte, transfer duration, bytes transferred, cache bytes reused, metadata/lyrics duration, artwork duration, tagging duration, MediaStore duration, Room registration duration, and total tap-to-offline-ready.
- Capture backend timings separately: redirect/tunnel time, metadata resolution, source/mirror resolution, time to upstream first byte, total upstream transfer, processing/transcoding/tagging time, and response completion.
- Record P50/P95 latency, throughput, failure rate, wrong-recording rate, duplicate bytes, cache hit/reuse rate, resume success, and percentage of completed files that can actually be opened/played.
- Benchmark at least one low-memory/slow-network device and one mainstream device. Include server cold starts, busy mirror, unknown content length, HTTP errors, expired URLs, and backend unavailability.
- Do not claim a 100x speed improvement without measuring the same track, format, device, network, backend and cache state before and after.

**Acceptance criteria**
- A repeatable baseline report exists for the app and backend.
- Every later optimisation is compared against that baseline, including regressions in playback startup, UI frame timing, memory, battery and data use.
- Logs use a task ID/request ID correlation key and do not expose account secrets or signed source URLs.

## [ ] DL-01 — Use the backend native-stream path where it is genuinely supported

**Implementation areas**
- `data/api/AfterLifeApiRepository.kt`
- `ui/viewmodel/AfterLifeViewModel.kt`
- `data/download/SongDownloadManager.kt`
- TubeLens `afterlife/app/routers/metadata.py`
- TubeLens `afterlife/app/streaming.py`

**Tasks**
- Add an explicit, documented request option for native relay (for example `stream=true`) to the audio endpoint builder. Do not silently change unrelated metadata/search endpoints.
- Make playback and download construct the same canonical audio URL when they are intended to share cached bytes. Include the same source URL, format, relay mode and query options. `SimpleCache` uses the URL as a cache key; changing `stream=false` to `stream=true` creates a different cache resource.
- Prefer the native relay only for source/format combinations the backend explicitly declares compatible. Keep the backend's normal Antra download/processing path as the fallback for unsupported combinations and relay failures.
- Do not assume that requesting M4A guarantees a specific bitrate or lossless source. Verify actual response headers and audio bytes; the backend documentation explicitly notes that a requested output format does not necessarily re-encode an already-lossy source.
- Preserve the tagging contract: raw relay bytes may not contain the cover art or lyrics that Antra's finished-file path embeds. Continue on-device tagging/enrichment after download, and treat optional metadata failure separately from audio failure.
- Add a capability/health response or typed response headers so the Android client can distinguish native relay from processed-file fallback for diagnostics. Do not infer the actual path solely from the requested query parameter.
- Fix the backend fallback path so a failed/incompatible native-stream attempt does not unnecessarily repeat expensive metadata/source resolution. Reuse a resolved track/adapter result where safe, or choose the normal path before performing a second upstream resolution.
- Validate HTTP status, content type, content length, range semantics and file signature for both native relay and fallback responses.

**Acceptance criteria**
- Compatible sources can use the lower-time-to-first-byte relay path.
- Unsupported sources/formats still download correctly through the existing Antra path.
- Streaming and download cache reuse works only when the exact same resource URL/format is used; there are regression tests for query-string/cache-key mismatches.
- Audio remains playable even when cover/lyrics embedding is unavailable.
- Backend tests cover native relay success, upstream rejection, no stream target, unsupported format, and fallback without duplicate/unnecessary source resolution.

## [ ] DL-02 — Replace the temporary tunnel dependency for production audio delivery

**Implementation areas**
- TubeLens `src/app/afterlife/[[...path]]/route.ts`
- TubeLens `.github/workflows/afterlife-tunnel.yml`
- TubeLens `afterlife/app/main.py`
- TubeLens `afterlife/app/routers/metadata.py`
- Deployment/runtime configuration and monitoring

**Tasks**
- Treat the current Vercel 307 -> Cloudflare Quick Tunnel -> GitHub Actions runner -> FastAPI path as temporary infrastructure, not a production guarantee.
- Design a persistent, monitored backend deployment with explicit CPU/memory limits, health checks, graceful restarts, concurrency limits, and predictable network egress to supported sources.
- Keep API/control-plane requests separate from large audio-byte delivery where beneficial. Evaluate direct temporary upstream URLs, a dedicated streaming proxy, and object storage/CDN for processed files. Choose based on source terms, access control, latency, bandwidth cost and cacheability.
- Never expose private provider credentials, mirror session cookies or long-lived signed URLs to the Android app. Any client-facing URL must be short-lived and scoped appropriately.
- Support range requests end-to-end when the upstream source and chosen delivery architecture support them. Do not advertise resumability otherwise.
- Add backend observability for source resolution latency, time-to-first-byte, active streams, transfer duration, bytes served, worker restarts, timeout/fallback rate and per-source failure rate.
- Set explicit request/transfer limits and abuse protection. Large audio transfers must not exhaust the API worker pool or starve metadata/search requests.
- Keep the temporary tunnel available for development/testing until the persistent deployment has passed a staged rollout and rollback plan.

**Acceptance criteria**
- Production downloads do not depend on a manually or periodically replaced GitHub Actions runner/tunnel.
- A backend restart or one worker failure does not silently corrupt an in-progress file; clients receive a typed failure and can retry/resume where supported.
- Audio traffic does not starve search, playback metadata, artwork or sync APIs.
- Deployment health and transfer performance are observable and have an operational rollback path.

## [ ] DL-03 — Resolve the exact recording; never silently choose the first weak match

**Implementation areas**
- `data/api/AfterLifeApiRepository.kt`
- `data/api/AfterLifeApiService.kt`
- `data/download/SongDownloadManager.kt`
- `data/discovery/RecommendationsBackendClient.kt`
- `ui/viewmodel/AfterLifeViewModel.kt`

**Tasks**
- Replace the current unconditional `maxByOrNull { score } ?: results.first()` behaviour with a typed match result containing candidate, evidence, confidence, and rejection reason.
- Use namespaced provider identity first (provider + provider track ID); then exact canonical catalogue URL/ID; then recording identifiers such as ISRC/MBID where present; then duration, album, artist and title as supporting evidence.
- Include duration tolerance, album context, featuring credits, version markers (live, remix, acoustic, remaster, radio edit, instrumental), and explicit/clean version where available.
- Never treat an empty/equal score as a valid match. Reject ambiguous or low-confidence candidates; require user confirmation where more than one plausible recording remains.
- Preserve recommendation source identifiers such as `ytm:<videoId>` and provider IDs through source resolution. Do not throw away the original identity and perform a text-only search when an exact source/provider identifier is available.
- Keep catalogue provider IDs namespaced. Do not conflate Spotify, Apple/iTunes or other providers simply because their raw ID strings look similar.
- Separate catalogue URL, resolved audio-delivery URL/ticket, provider ID, canonical AfterLife `trackUid`, and device-local asset URI. Do not store one of these in another field.
- For cloud restore, carry the cloud `trackUid` and exact provider identity into the download task before resolution. Fix the current path that passes `itunesTrackId ?: cloudTrack.id` as one ambiguous `trackId` and then resolves again by title/artist.
- If the backend has already resolved the recording, return enough opaque/short-lived resolution context to avoid an unnecessary second catalogue lookup. Keep that context server-controlled and expiring.

**Acceptance criteria**
- A title/artist-only weak match cannot silently trigger a download.
- Live/remix/alternate recordings are not merged or substituted merely because their names are similar.
- A cloud restore keeps its requested canonical identity from enqueue through final Room registration.
- Tests cover exact provider match, missing provider ID, conflicting provider IDs, ambiguous candidates, wrong duration, live/remix variants, `ytm:` items, and restore after process restart.

## [ ] DL-04 — Make download requests idempotent and prevent duplicate library/public files

**Implementation areas**
- `data/download/SongDownloadManager.kt`
- `data/MusicRepository.kt`
- `data/local/Entities.kt`
- `data/local/MusicDaos.kt`
- `data/download/PublicMusicExporter.kt`
- Track-identity and cloud-restore roadmap

**Tasks**
- Before creating a task, check canonical `trackUid` when known, provider-namespaced ID, existing local audio asset and active/completed download task. Use title/artist only as a candidate lookup, never as final proof of identity.
- Make manual download and automatic stream-save use the same idempotent enqueue operation. Remove the current manual-download bypass that permits another task even when the same logical track is already available locally.
- Define explicit behaviour when the song already exists: show "Already downloaded", offer a quality upgrade/re-download only when useful, or repair missing metadata. Do not create a second file by default.
- Add a stable idempotency key to each logical download request. Multiple taps, retries, restore-all, auto-save and simultaneous enqueue calls must converge on the same active task.
- Use a database transaction/unique constraint or equivalent atomic claim for active logical requests. An in-memory set is only an optimisation; it is not a cross-process or crash-safe lock.
- Carry `targetTrackUid` on `DownloadTaskEntity` when a cloud or existing library identity is known. Generate/adopt provisional identity only through the track-identity resolver.
- Make `registerDownloadedTrack()` update the existing Room row safely rather than using a replace path that can cascade-delete playlist references. Preserve Room IDs, playlists, listening events, favorites and user metadata.
- Make MediaStore publication idempotent. Persist the published URI or a stable asset key before retry can insert another public row; on retry, find/update/reuse the existing row or clean up a known orphan.
- If task completion fails after a file was written or published, recovery must reconcile the existing file/URI rather than create another copy.

**Acceptance criteria**
- Repeated taps and simultaneous requests for the same logical track produce one active task and one library entry.
- Re-downloading or retrying does not create duplicate files or MediaStore rows.
- Reconciliation preserves existing playlist memberships, history, favorites and custom metadata.
- Distinct recordings with similar metadata remain distinct.

## [ ] DL-05 — Make downloads durable across process death and app restarts

**Implementation areas**
- `data/download/SongDownloadManager.kt`
- `data/local/Entities.kt`
- `data/local/MusicDaos.kt`
- New WorkManager/Android user-initiated transfer worker and notification integration
- `AfterLifeApplication.kt`

**Tasks**
- Keep Room as the source of truth for task state, but move execution/recovery out of a manager-owned process-local coroutine as the only execution mechanism.
- Evaluate Android User-Initiated Data Transfer jobs on supported Android versions and WorkManager with the correct foreground/long-running configuration as a compatibility fallback. Select one durable orchestration model and document its lifecycle/constraints.
- On app/worker startup, reconcile persisted tasks against their actual temporary/final files and MediaStore URIs. Convert abandoned in-progress states into resumable, retryable or clearly failed states; never leave a task stuck forever in DOWNLOADING.
- Persist all state needed to reconstruct work: task ID, canonical target UID, provider/source identity, catalogue URL, selected format, resolved delivery URL/ticket expiry, temp path, downloaded/expected bytes, validators, output destination, metadata state and publication URI.
- Do not persist an expiring signed URL as the only source of truth. Persist enough stable source identity to re-resolve when the URL/ticket expires.
- Make each stage idempotent so a worker can safely restart after process death without re-creating an already completed file, re-tagging destructively, duplicating MediaStore publication, or inserting a second Room track.
- Respect connectivity, unmetered-network preferences, battery/storage constraints where appropriate, and explicit user cancellation.
- Keep interactive playback and UI work higher priority than background downloads.
- Provide a user-visible notification/progress surface for long-running downloads when required by the selected Android execution API.

**Acceptance criteria**
- Force-stop/process-kill/reopen tests recover queued and interrupted downloads without losing task identity or creating duplicates.
- A completed file is not downloaded or published again merely because the app died before updating the task row.
- Unsupported background conditions pause/defer work with an explicit state rather than silently failing.
- User-initiated downloads have predictable background behaviour across supported Android versions.

## [ ] DL-06 — Implement safe cancellation and resumable transfer

**Implementation areas**
- `data/download/SongDownloadManager.kt`
- `data/local/Entities.kt`
- `data/local/MusicDaos.kt`
- `playback/StreamCacheManager.kt`
- TubeLens streaming/download response headers

**Tasks**
- Retain the actual OkHttp `Call` for each direct network transfer and connect coroutine/job cancellation to `Call.cancel()`. Do not assume cancelling the coroutine automatically interrupts a blocking `execute()` call.
- Add explicit PAUSED and CANCELLED states (or equivalent typed state) instead of recording user cancellation as FAILED. Keep retryable network failures distinct from user cancellation and permanent errors.
- For range-capable delivery URLs, persist the temporary file and byte offset. Resume with `Range: bytes=<offset>-` and `If-Range` using ETag or Last-Modified when supplied.
- Validate `206 Partial Content`, Content-Range start offset, total length and validator continuity before appending bytes. If the server returns `200 OK`, the validator changes, the URL points to a different resource, or range semantics are invalid, discard/restart safely instead of corrupting the file.
- If range requests are unsupported, expose that fact and restart cleanly; never pretend the file is resumable.
- Prefer reusing already cached Media3 byte ranges where the exact cache key is valid. Avoid downloading the same range concurrently through both SimpleCache and OkHttp.
- Give partial files deterministic task-owned names so recovery can find them. Clean only files owned by the task; never delete an unrelated user's file.
- Cancellation must close the response body/file handle, stop upstream transfer, remove in-flight locks, persist the final state and clean up only uncommitted temporary output.
- Treat URL expiry separately: re-resolve a fresh delivery URL for the same verified recording before resuming, and only append if the server confirms the same representation/validator.

**Acceptance criteria**
- Cancel stops network and disk activity promptly and shows CANCELLED, not FAILED.
- A supported range transfer resumes from the verified offset without re-downloading confirmed bytes.
- A changed/expired source or invalid Content-Range never produces a corrupted completed file.
- Repeated cancellation/retry does not leak calls, file handles, jobs or in-flight dedupe keys.

## [ ] DL-07 — Make playback and download share cache bytes without cache-key mistakes

**Implementation areas**
- `data/api/AfterLifeApiRepository.kt`
- `ui/viewmodel/AfterLifeViewModel.kt`
- `data/download/SongDownloadManager.kt`
- `playback/StreamCacheManager.kt`
- `playback/PlaybackController.kt`

**Tasks**
- Create one canonical audio-request builder describing source URL, output format, relay mode and required query parameters. Playback, prewarming, cache inspection and download must consume the same canonical request when they are intended to share bytes.
- Use the same URL as the Media3 cache key across playback, prewarm, auto-save and manual download. Do not rebuild a slightly different query string or change stream mode between the cache inspection and export.
- Add explicit cache-key versioning if the representation or server semantics change. A cached AAC representation must never be reused as FLAC, or vice versa.
- Keep the 250 MB LRU cache bounded and profile its impact on low-storage devices. Do not increase it without measuring disk pressure and eviction behaviour.
- For a fully cached track, export from disk without network requests. For a partially cached track, retrieve only missing validated ranges. For a cold track, use the best supported transfer path.
- Prevent simultaneous CacheWriter and direct OkHttp requests from fetching overlapping ranges for the same cache resource.
- Expose bytes reused from cache, bytes fetched from network, cache completeness and cache miss reason in debug diagnostics.
- Ensure an LRU-evicted item simply downloads/streams again; cache eviction must never delete a user's permanent offline asset.

**Acceptance criteria**
- 100% cache hit exports with zero audio-network bytes.
- Partial cache completion fetches only missing ranges when the server supports reliable ranges.
- Playback and download of the same representation share cache entries; format/mode changes correctly produce a different cache key.
- Cache errors fall back to a verified network path without corrupting the final file.

## [ ] DL-08 — Use bounded, adaptive download concurrency without starving playback

**Implementation areas**
- `data/download/SongDownloadManager.kt`
- `AfterLifeApplication.kt`
- connectivity/network policy
- memory/storage diagnostics

**Tasks**
- Replace the hard-coded one-active-download policy only after benchmarks establish a safe limit. Start conservatively and keep a strict upper bound.
- Adapt concurrency using low-RAM classification, available storage, network type/metering, transfer throughput, active playback/buffering, thermal/battery conditions where available, and backend capacity signals.
- Keep cellular and low-memory defaults conservative. Allow a small, bounded increase on reliable unmetered Wi-Fi only when measurements show improved total completion time without harming playback.
- Give active playback, visible UI/API requests and user-initiated single downloads priority over speculative auto-save/prefetch.
- Separate queue priority classes (user requested, cloud restore, auto-save) and prevent a large restore batch from blocking a newly requested single song indefinitely.
- Bound metadata, cover and lyrics concurrency separately from audio concurrency. Do not create unbounded coroutine fan-out for a large album/restore batch.
- Add fair scheduling and per-track in-flight deduplication across all enqueue entry points.

**Acceptance criteria**
- A bulk download completes faster than the current one-at-a-time baseline on suitable Wi-Fi.
- Search, artwork, scrolling, playback startup and audio continuity do not regress under download load.
- Low-RAM/cellular devices retain a conservative bounded workload.
- Tests cover queue fairness, cancellation freeing a slot, and priority changes while playback is active.

## [ ] DL-09 — Overlap metadata preparation with audio transfer

**Implementation areas**
- `data/download/SongDownloadManager.kt`
- `data/api/AfterLifeApiRepository.kt`
- `data/lyrics/LyricsRepository.kt`
- `data/metadata/LocalAudioMetadataParser.kt`

**Tasks**
- Once the exact recording is resolved, start independent metadata, artwork URL and lyrics preparation while audio transfer begins, rather than waiting until the full audio file is downloaded.
- Use structured concurrency with bounded timeouts and cancellation. Cancel optional work when the user cancels the task or the task becomes invalid.
- Reuse already-known catalogue metadata, current stream metadata, cached cover bytes and preloaded lyrics. Do not call metadata/lyrics APIs again when valid data is already available.
- Run independent lyrics sources concurrently where beneficial, but retain strict title/artist/duration matching and prefer valid synced LRC. Do not attach a weak lyric match.
- Start cover-byte preparation once the final trustworthy artwork URL is known. Reuse Coil's existing disk cache where key identity matches; do not add a separate redundant art download cache.
- Keep tagging dependent on a completed validated audio file and available metadata/artwork/lyrics results, but make missing optional enrichment non-fatal.
- Prevent metadata responses for one task from updating another task or overwriting user-edited metadata.
- Use one bounded task scope; do not launch detached jobs that can outlive cancellation or process lifecycle.

**Acceptance criteria**
- Metadata/lyrics/artwork preparation overlaps audio transfer and reduces measured post-transfer waiting time.
- No duplicate API request is made when complete valid data is already available.
- A slow or unavailable lyrics/artwork service never blocks the verified audio asset from becoming offline-ready.
- Wrong-song metadata/lyrics are rejected and user edits are preserved.

## [ ] DL-10 — Make download progress truthful and useful

**Implementation areas**
- `data/local/Entities.kt`
- `data/local/MusicDaos.kt`
- `data/download/SongDownloadManager.kt`
- `ui/components/DownloadsSheet.kt`

**Tasks**
- Separate stage/state updates from byte-progress updates. A stage transition must not reset `bytesDownloaded` or `totalBytes` just because optional DAO parameters default to zero.
- Persist progress often enough for recovery but throttle Room writes to avoid excessive database churn and UI recomposition.
- When Content-Length is known, display bytes transferred, total bytes, measured throughput and a smoothed ETA. When unknown, show indeterminate progress; do not fabricate a percentage or ETA.
- Track separate stages for queueing, resolving, connecting, transferring, verifying, preparing metadata, tagging, saving/publishing and registering.
- Keep stage progress distinct from transfer progress. Do not display 90% while several opaque seconds of work remain without explanation.
- Show useful failure reasons: offline, timeout, rate limit, source unavailable, unsupported format, no confident match, storage full, permission/MediaStore failure, corrupt/incomplete response, cancelled by user.
- Keep progress stable across recomposition, app restart and worker handoff. Do not animate every Room update if it causes jank.
- Add an optional queue summary (active, queued, completed, failed) and prevent a bulk restore from spamming one snackbar per song.

**Acceptance criteria**
- Known-length transfers show accurate bytes/percentage and a smoothed speed/ETA.
- Unknown-length transfers show indeterminate progress, not invented percentages.
- Stage changes never reset persisted byte counters.
- Error messages tell the user what happened and whether retry/resume is possible.

## [ ] DL-11 — Verify, stage and atomically publish completed audio

**Implementation areas**
- `data/download/SongDownloadManager.kt`
- `data/MusicRepository.kt`
- `data/metadata/LocalAudioMetadataParser.kt`
- `data/download/PublicMusicExporter.kt`
- `data/local/MusicDaos.kt`

**Tasks**
- Keep all incoming bytes in a task-owned temporary file until transfer and audio validation have passed. Do not expose a partially downloaded file as a library track.
- Validate HTTP response and final byte count when known; detect container from magic bytes, compare with declared MIME/extension, and reject obvious HTML/JSON error bodies saved as audio.
- Validate that the result is structurally readable by the supported media parser/player, not merely larger than 4 KB. Include truncated-file and wrong-content-type tests.
- Flush and close the temporary output before verification. Use an atomic same-filesystem rename for finalisation where possible; if copying is unavoidable, verify the copied file before publication.
- Preserve the original valid audio file if metadata/tag embedding fails. Mark enrichment as partial and expose a repair action; do not silently claim all tags/artwork were embedded.
- Make MediaStore publication idempotent and recoverable. Persist its URI/asset identifier before marking the task complete; do not insert a second row when retrying publication.
- Register the final asset in Room transactionally and exactly once. Keep the existing Room row ID/playlist/history relationships when replacing an asset for an existing canonical UID.
- If Room registration fails after MediaStore publication, recovery must find the published asset and finish registration instead of publishing another copy.
- Delete temporary and intermediate files only after the final asset and Room record are verified. On later failure, retain enough state to retry safely and clean known orphan files.
- Verify the exported/public URI can be reopened before the task reaches COMPLETED.

**Acceptance criteria**
- A task cannot reach COMPLETED with corrupt, truncated, HTML/JSON, or unreadable audio.
- Optional tag/artwork failure does not destroy valid audio and is reported accurately.
- Process death between file write, MediaStore publication and Room registration is recoverable without duplicate assets.
- A completed track is playable offline from its persisted device-local URI.

## [ ] DL-12 — Define a correct download state machine and retry policy

**Implementation areas**
- `data/local/Entities.kt`
- `data/local/MusicDaos.kt`
- `data/download/SongDownloadManager.kt`
- `ui/components/DownloadsSheet.kt`

**Tasks**
- Define typed states for queued, resolving, connecting, downloading, paused, verifying, preparing metadata, tagging, publishing/saving, registering, completed, cancelled and failed (or a smaller explicit state machine with equivalent detail).
- Define terminal versus retryable states. User cancellation must not be shown as a failure. Offline, timeout, rate-limit and transient source errors may be retryable; unsupported format, rejected match and invalid audio need a different action.
- Store a structured error code and safe user-facing message, not only an arbitrary exception string.
- Make every transition idempotent and validate allowed transitions. A stale callback from a prior attempt must not move a newer attempt backwards.
- Retry transient failures with bounded exponential backoff and jitter. Respect Retry-After for rate limits. Do not retry permanent errors indefinitely.
- Reset progress only when a new representation/restart actually begins; preserve resumable offsets and validators for a valid resume.
- Ensure cleanup handles temp files, output files, pending artwork/lyrics maps, stream URLs, OkHttp calls, jobs and in-flight dedupe keys.
- Provide "Retry", "Resume", "Remove task", and "Repair metadata" actions only when valid for the current state.

**Acceptance criteria**
- No task remains permanently stuck in a non-terminal state after process death or worker failure.
- User cancellation is distinct from failure.
- Retrying a transient failure does not duplicate audio bytes/files or erase valid resume state.
- Permanent failures do not enter an endless retry loop.

## [ ] DL-13 — Instrument and regression-test the complete download journey

**Implementation areas**
- Android download/data/playback tests
- TubeLens AfterLife backend tests
- `ui/components/DownloadsSheet.kt`
- debug-only diagnostics/benchmark harness

**Tasks**
- Add Android unit/integration tests for task enqueue dedupe, exact source resolution, native-stream URL construction, cache-key parity, partial/full cache reuse, content-length unknown, HTTP error, invalid audio body, cancellation, retry, resume, process death, MediaStore idempotency and Room registration.
- Add backend tests for native relay eligibility, Range forwarding/206 response, upstream 200 fallback, invalid Range response, unsupported source/format, relay failure, no duplicate resolution on fallback, and normal Antra file-download fallback.
- Add two-device tests for cloud restore carrying `targetTrackUid`, restoring when the same track is already local, independently downloaded copies reconciling through the track-identity resolver, and metadata preservation.
- Add stress tests for bulk restore, repeated taps, concurrent same-track requests, cancellation while queued/connecting/transferring/tagging, and switching playback during downloads.
- Measure and guard against download-induced playback underruns, main-thread stalls, image-loading starvation, memory spikes, excess Room writes, excess network bytes and battery drain.
- Capture task/request IDs, stage durations, cache reuse, transfer bytes and safe error codes in diagnostics. Do not log auth tokens, private cookies, full signed URLs or personal listening data.
- Establish release thresholds from the baseline: wrong-recording rate must remain zero in deterministic fixtures; completed-file validation must pass; duplicate logical requests must converge; P50/P95 start-to-first-byte and offline-ready times must not regress; playback/UI responsiveness must remain within agreed budgets.

**Acceptance criteria**
- The complete download flow is covered from user tap through playable offline asset, including failure and recovery paths.
- Android and backend test suites pass.
- Performance claims are backed by reproducible measurements on low-memory and mainstream devices.
- No release is accepted solely because a download reaches 100%; the resulting local asset must be verified and playable.

**Suggested implementation order**
1. DL-00 baseline and correlation IDs.
2. DL-03 exact recording resolution and restore identity propagation (coordinate with the canonical Track UID roadmap).
3. DL-04 idempotency and safe Room/MediaStore registration.
4. DL-01 native relay capability and cache-key parity, retaining a tested normal-download fallback.
5. DL-05 durable execution and recovery.
6. DL-06 cancellation and safe resume.
7. DL-07 shared playback/download cache reuse.
8. DL-10 honest progress/state UI.
9. DL-09 parallel optional metadata preparation.
10. DL-08 measured bounded concurrency.
11. DL-11 atomic file verification/publication and DL-12 retry/state-machine hardening.
12. DL-02 production backend migration, staged rollout and rollback.
13. DL-13 end-to-end regression, performance and reliability gates.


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

1. Establish the artwork baseline (ART-00) and add reload diagnostics before optimising.
2. Fix canonical cache identity and the confirmed mosaic prefetch/display key mismatch (ART-01).
3. Centralize requests, remove main-thread filesystem checks, and make Compose image state lifecycle-safe (ART-02 to ART-04).
4. Consolidate prefetching, remove duplicate palette work, and correct memory-tier/cache policy using measurements (ART-05 to ART-07).
5. Verify local artwork persistence, audit every manual decoder, and stabilise lazy-list item identity (ART-08 to ART-10).
6. Add reload diagnostics, regression tests, Macrobenchmarks, and artwork release gates (ART-11 to ART-13).
7. Stop failed cloud reads from being reconciled as empty; establish one local-first sync contract.
8. Fix theme versioning and custom-theme deletion semantics.
9. Add canonical track identity and a read-only duplicate audit; back up before any merge.
10. Unify cloud writes behind the worker/outbox and verify tombstones.
11. Prevent duplicate Room rows when downloads complete; add sync state-machine, migration, and two-device tests.
12. Simplify Jam placement and lobby/active-room information architecture.
13. Consolidate duplicated mini-player components and refine Now Playing.
14. Implement and benchmark the download pipeline roadmap (DL-00 through DL-13), coordinating canonical Track UID work before changing restore or Room registration.
15. Add evaluation, diagnostics, and privacy controls.
## Definition of done

### Artwork pipeline release gates
- Artwork prefetch and display use one canonical cache-key/request factory; the mosaic key mismatch has a regression test.
- No artwork composable performs filesystem, ContentResolver, network, or bitmap-decoding work on the main thread.
- Warm image revisits produce memory-cache hits with no duplicate source read/decode and no visible shimmer/fallback/crossfade flash.
- Foreground scrolling does not enqueue duplicate in-flight prefetch requests or starve visible images.
- Dynamic palette extraction shares/deduplicates work and does not unnecessarily decode the same source twice.
- Memory budgets are validated against total PSS/native memory and real low-memory devices; largeHeap is not used as a proxy for physical RAM.
- After legitimate memory eviction, local covers reload from local storage and cached remote covers use disk cache when available; the reload reason is observable.
- Every manual decoder has bounded dimensions/bytes, correct threading, and clear bitmap ownership.
- Large-library scroll and Now Playing tests show no artwork-related ANRs, crashes, audio underruns, or sustained jank regressions.
- All artwork tickets are verified against their acceptance criteria; code edits alone do not count as completion.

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
- Download tasks survive process death, recover safely, and never mark an unverified/unplayable asset as completed.
- Playback and download use the same canonical cache key when they intend to share audio bytes; unsupported native-stream sources fall back safely.
- Repeated download/restore requests converge on one canonical library track and do not create duplicate local files or MediaStore rows.
- Download progress is truthful, cancellation stops the transfer, and resumable sources reuse only byte ranges validated by HTTP range/validator semantics.
- Production audio delivery does not depend on an ephemeral GitHub Actions runner/Cloudflare Quick Tunnel.
- No feature silently uploads raw listening history or changes user-created playlists.
