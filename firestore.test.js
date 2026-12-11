const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_123";
const BOB_UID = "bob_uid_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write any AfterLife collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 2000);

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("playlists").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("saved_tracks").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Unauthorized",
      totalPlays: 0,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("UserProfile: owner create, partial update, and cross-user/shadow-field denial", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      totalPlays: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Valid partial update (increment plays)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      totalPlays: 5,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject immutable createdAt modification
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject shadow field injection
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      totalPlays: 6,
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Cross-user isolation
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      displayName: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(aliceDb.collection("users").get());
});

test("CloudPlaylist: Kotlin-mirrored create, list, partial update, delete, and security bounds", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // Empty subcollection list must succeed for owner
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("playlists").get()
  );

  // Valid Kotlin create payload (no @DocumentId "id" key)
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_1")
      .set({
        userId: ALICE_UID,
        name: "Late Night Vibes",
        description: "Ambient favorites",
        trackKeys: ["unsayable|brambles", "salt photographs|brambles"],
        trackCount: 2,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Valid partial update (tracks updated)
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_1")
      .update({
        trackKeys: ["unsayable|brambles"],
        trackCount: 1,
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  // Reject @DocumentId "id" inside payload
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_2")
      .set({
        id: "pl_2",
        userId: ALICE_UID,
        name: "Bad Payload",
        trackKeys: [],
        trackCount: 0,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Reject oversized trackKeys (>100)
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_3")
      .set({
        userId: ALICE_UID,
        name: "Too Many Tracks",
        trackKeys: Array.from({ length: 101 }, (_, i) => `track_${i}|artist`),
        trackCount: 101,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Cross-user read/list/delete denied
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("playlists").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_1")
      .delete()
  );

  // Owner delete succeeds
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_1")
      .delete()
  );
});

test("CloudSavedTrack: Kotlin-mirrored create, favorite toggle, metadata update, and isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // Empty subcollection list must succeed
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("saved_tracks").get()
  );

  // Create saved track (no "id" field, optional fields omitted when null)
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("saved_tracks")
      .doc("trk_101")
      .set({
        userId: ALICE_UID,
        title: "Unsayable",
        artist: "Brambles",
        album: "Charcoal",
        releaseYear: "2012",
        durationMs: 172000,
        coverUrl: "https://is1-ssl.mzstatic.com/image/thumb/600x600bb.jpg",
        itunesTrackId: "567890123",
        favorite: true,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Partial update: toggle favorite
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("saved_tracks")
      .doc("trk_101")
      .update({
        favorite: false,
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  // Reject cross-user list or write
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("saved_tracks").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("saved_tracks")
      .doc("trk_101")
      .update({
        favorite: true,
        updatedAt: new Date(Date.now() - 500),
      })
  );

  // Reject invalid userId spoofing
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("saved_tracks")
      .doc("trk_spoof")
      .set({
        userId: BOB_UID,
        title: "Spoofed",
        artist: "Unknown",
        durationMs: 100000,
        favorite: true,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Saved lyrics field accepted within bounds and rejected when oversized
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("saved_tracks")
      .doc("trk_101")
      .update({
        lyrics: "[00:12.00] First line\n[00:18.00] Second line",
        updatedAt: new Date(Date.now() - 500),
      })
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("saved_tracks")
      .doc("trk_101")
      .update({
        lyrics: "a".repeat(16500),
        updatedAt: new Date(Date.now() - 400),
      })
  );
});

test("UserProfile extended backup fields: custom themes, onboarding artists, Bluetooth, session, and listening events", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      totalPlays: 42,
      totalListenTimeMs: 9000000,
      topArtists: ["Arijit Singh", "Shreya Ghoshal"],
      topGenres: ["Bollywood", "Indie"],
      skippedArtists: [],
      peakListeningSlot: "Night",
      recentSearches: ["tum hi ho"],
      selectedTasteArtists: ["Arijit Singh", "The Weeknd"],
      hasCompletedOnboarding: true,
      themeMode: 1,
      activeCustomThemeId: "custom_sunset",
      customThemesJson: JSON.stringify([{ id: "custom_sunset", name: "Sunset", base: "dark", accent: 4294927933, tint: 0.25 }]),
      playbackSpeed: 1.0,
      gaplessPlayback: true,
      crossfadeSeconds: 2,
      shuffleEnabled: false,
      repeatMode: 0,
      rememberBluetoothVolume: true,
      pauseOnHeadsetDisconnect: true,
      deviceVolumesJson: JSON.stringify({ "AirPods Pro": 70 }),
      lastPlaybackSessionJson: JSON.stringify({ positionMs: 42000 }),
      listeningEventsJson: JSON.stringify([{ t: "Kesariya", a: "Arijit Singh", s: 1700000000000 }]),
      createdAt: created,
      updatedAt: created,
    })
  );

  // Oversized customThemesJson (>32768) must be rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      customThemesJson: "x".repeat(33000),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Oversized selectedTasteArtists (>30) must be rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      selectedTasteArtists: Array.from({ length: 31 }, (_, i) => `Artist ${i}`),
      updatedAt: new Date(Date.now() - 400),
    })
  );
});

test("Delta sync timestamps: clientUpdatedAt accepted when non-negative and rejected when negative", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_delta_1")
      .set({
        userId: ALICE_UID,
        name: "Delta Mix",
        trackKeys: ["song|artist"],
        trackCount: 1,
        clientUpdatedAt: Date.now(),
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("playlists")
      .doc("pl_delta_1")
      .update({
        name: "Delta Mix Renamed",
        clientUpdatedAt: Date.now(),
        updatedAt: new Date(Date.now() - 500),
      })
  );

  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("saved_tracks")
      .doc("trk_neg_ts")
      .set({
        userId: ALICE_UID,
        title: "Bad Timestamp",
        artist: "Artist",
        durationMs: 120000,
        favorite: true,
        clientUpdatedAt: -5,
        createdAt: created,
        updatedAt: created,
      })
  );
});

test("JamSession: host create, guest join/add/playback governance, aux-cord lock, terminal ended lock, and red-team defenses", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const jamId = "AB49K2";

  // 1. Unauthenticated cannot create or read Jams
  await assertFails(unauthDb.collection("jams").doc(jamId).get());

  // 2. Invalid Jam code format rejected
  await assertFails(
    aliceDb.collection("jams").doc("bad-id!").set({
      hostUid: ALICE_UID,
      hostName: "Alice",
      status: "active",
      guestsCanControl: true,
      memberUids: [ALICE_UID],
      memberNames: { [ALICE_UID]: "Alice" },
      playing: true,
      positionMs: 0,
      stateUpdatedAt: created,
      queueItems: {},
      createdAt: created,
      updatedAt: created,
    })
  );

  // 3. Valid Host Jam creation succeeds
  await assertSucceeds(
    aliceDb.collection("jams").doc(jamId).set({
      hostUid: ALICE_UID,
      hostName: "Alice",
      status: "active",
      guestsCanControl: true,
      memberUids: [ALICE_UID],
      memberNames: { [ALICE_UID]: "Alice" },
      playing: true,
      positionMs: 12000,
      stateUpdatedAt: created,
      currentQueueItemId: "seed_1",
      currentTrackTitle: "Blinding Lights",
      currentTrackArtist: "The Weeknd",
      currentTrackAlbum: "After Hours",
      currentTrackDurationMs: 200000,
      currentTrackAddedByUid: ALICE_UID,
      currentTrackAddedByName: "Alice",
      queueItems: {},
      createdAt: created,
      updatedAt: created,
    })
  );

  // 4. Unfiltered list query denied; member-filtered list succeeds
  await assertFails(bobDb.collection("jams").get());
  await assertSucceeds(
    aliceDb.collection("jams").where("memberUids", "array-contains", ALICE_UID).get()
  );

  // 5. Bob looks up active Jam by 6-char code and joins cleanly
  await assertSucceeds(bobDb.collection("jams").doc(jamId).get());
  await assertSucceeds(
    bobDb.collection("jams").doc(jamId).update({
      memberUids: [ALICE_UID, BOB_UID],
      [`memberNames.${BOB_UID}`]: "Bob",
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // 6. Bob appends a song to the shared queue
  await assertSucceeds(
    bobDb.collection("jams").doc(jamId).update({
      "queueItems.q_1": {
        title: "Starboy",
        artist: "The Weeknd",
        album: "Starboy",
        durationMs: 230000,
        addedByUid: BOB_UID,
        addedByName: "Bob",
        addedAtMs: Date.now(),
      },
      updatedAt: new Date(Date.now() - 1800),
    })
  );

  // 7. While guestsCanControl == true, Bob can pause playback
  await assertSucceeds(
    bobDb.collection("jams").doc(jamId).update({
      playing: false,
      positionMs: 25000,
      stateUpdatedAt: new Date(Date.now() - 1500),
      updatedAt: new Date(Date.now() - 1500),
    })
  );

  // 8. Bob cannot hijack host governance (cannot toggle guestsCanControl or end Jam)
  await assertFails(
    bobDb.collection("jams").doc(jamId).update({
      guestsCanControl: false,
      updatedAt: new Date(Date.now() - 1400),
    })
  );
  await assertFails(
    bobDb.collection("jams").doc(jamId).update({
      status: "ended",
      updatedAt: new Date(Date.now() - 1400),
    })
  );

  // 9. Alice locks guest playback controls (Host-Only Aux Lock)
  await assertSucceeds(
    aliceDb.collection("jams").doc(jamId).update({
      guestsCanControl: false,
      updatedAt: new Date(Date.now() - 1200),
    })
  );

  // 10. With guestsCanControl == false, Bob can NO LONGER toggle play/pause...
  await assertFails(
    bobDb.collection("jams").doc(jamId).update({
      playing: true,
      positionMs: 26000,
      stateUpdatedAt: new Date(Date.now() - 1100),
      updatedAt: new Date(Date.now() - 1100),
    })
  );

  // ...BUT Bob CAN still append another song to the queue!
  await assertSucceeds(
    bobDb.collection("jams").doc(jamId).update({
      "queueItems.q_2": {
        title: "Midnight City",
        artist: "M83",
        album: "Hurry Up, We're Dreaming",
        durationMs: 243000,
        addedByUid: BOB_UID,
        addedByName: "Bob",
        addedAtMs: Date.now(),
      },
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // 11. Shadow field injection rejected
  await assertFails(
    aliceDb.collection("jams").doc(jamId).update({
      isSuperHost: true,
      updatedAt: new Date(Date.now() - 900),
    })
  );

  // 12. Alice ends the Jam -> terminal lock blocks any further updates even from Host
  await assertSucceeds(
    aliceDb.collection("jams").doc(jamId).update({
      status: "ended",
      playing: false,
      updatedAt: new Date(Date.now() - 800),
    })
  );
  await assertFails(
    aliceDb.collection("jams").doc(jamId).update({
      playing: true,
      stateUpdatedAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
});



