import test from "node:test";
import assert from "node:assert/strict";
import http from "node:http";
import {
  buildHomeRecommendations,
  getPlaylistTracks,
  sampleStratifiedTop15Artists,
  createSeededRng,
  defaultCaches
} from "../recommendations.js";
import { createHandler } from "../handler.js";

function createFakeYTMusic() {
  return {
    async searchSongs(query) {
      if (/weeknd/i.test(query)) {
        return [
          {
            videoId: "seed_wknd",
            name: "Blinding Lights",
            artist: { name: "The Weeknd" },
            album: { name: "After Hours" },
            duration: 200,
            thumbnails: [{ url: "https://img.example/wknd.jpg", width: 544, height: 544 }]
          }
        ];
      }
      return [
        {
          videoId: "seed_daft",
          name: "Instant Crush",
          artist: { name: "Daft Punk" },
          duration: 337,
          thumbnails: [{ url: "https://img.example/daft.jpg", width: 544, height: 544 }]
        }
      ];
    },
    async getUpNexts(videoId) {
      if (videoId === "seed_wknd") {
        return [
          {
            videoId: "up_1",
            title: "Starboy",
            artists: { name: "The Weeknd" },
            duration: 230,
            thumbnails: [{ url: "https://img.example/starboy.jpg", width: 544, height: 544 }]
          },
          {
            videoId: "up_owned",
            title: "Save Your Tears",
            artists: { name: "The Weeknd" },
            duration: 215,
            thumbnails: [{ url: "https://img.example/syt.jpg", width: 544, height: 544 }]
          },
          {
            videoId: "up_skipped",
            title: "Skipped Song",
            artists: { name: "Disliked Artist" },
            duration: 180,
            thumbnails: [{ url: "https://img.example/skip.jpg", width: 544, height: 544 }]
          },
          {
            videoId: "up_2",
            title: "Midnight City",
            artists: { name: "M83" },
            duration: 243,
            thumbnails: [{ url: "https://img.example/m83.jpg", width: 544, height: 544 }]
          },
          {
            videoId: "up_3",
            title: "Out of Time",
            artists: { name: "The Weeknd" },
            duration: 214,
            thumbnails: [{ url: "https://img.example/oot.jpg", width: 544, height: 544 }]
          },
          {
            videoId: "up_4_cap",
            title: "Sacrifice",
            artists: { name: "The Weeknd" },
            duration: 188,
            thumbnails: [{ url: "https://img.example/sac.jpg", width: 544, height: 544 }]
          }
        ];
      }
      return [
        {
          videoId: "up_5",
          title: "Veridis Quo",
          artists: { name: "Daft Punk" },
          duration: 345,
          thumbnails: [{ url: "https://img.example/vq.jpg", width: 544, height: 544 }]
        }
      ];
    },
    async getHomeSections() {
      return [
        {
          title: "Top Charts",
          contents: [
            {
              type: "SONG",
              videoId: "tr_1",
              name: "Trending Hit One",
              artist: { name: "Charli XCX" },
              duration: 195,
              thumbnails: [{ url: "https://img.example/tr1.jpg", width: 544, height: 544 }]
            },
            {
              type: "SONG",
              videoId: "tr_skip",
              name: "Bad Chart Song",
              artist: { name: "Disliked Artist" },
              duration: 195,
              thumbnails: [{ url: "https://img.example/tr2.jpg", width: 544, height: 544 }]
            }
          ]
        }
      ];
    },
    async searchPlaylists() {
      return [
        {
          playlistId: "pl_single",
          name: "Only Weeknd Essentials",
          artist: { name: "YouTube Music" },
          thumbnails: [{ url: "https://img.example/pl1.jpg", width: 544, height: 544 }]
        },
        {
          playlistId: "pl_multi",
          name: "Late Night Synth Drive",
          artist: { name: "YouTube Music" },
          thumbnails: [{ url: "https://img.example/pl2.jpg", width: 544, height: 544 }]
        }
      ];
    },
    async getPlaylistVideos(playlistId) {
      if (playlistId === "pl_multi") {
        return [
          {
            videoId: "pv_1",
            name: "I Feel It Coming",
            artist: { name: "The Weeknd feat. Daft Punk" },
            duration: 269,
            thumbnails: [{ url: "https://img.example/pv1.jpg", width: 544, height: 544 }]
          },
          {
            videoId: "pv_2",
            name: "Nightcall",
            artist: { name: "Kavinsky" },
            duration: 258,
            thumbnails: [{ url: "https://img.example/pv2.jpg", width: 544, height: 544 }]
          }
        ];
      }
      return [
        {
          videoId: "pv_3",
          name: "Die For You",
          artist: { name: "The Weeknd" },
          duration: 260,
          thumbnails: [{ url: "https://img.example/pv3.jpg", width: 544, height: 544 }]
        },
        {
          videoId: "pv_4",
          name: "Often",
          artist: { name: "The Weeknd" },
          duration: 249,
          thumbnails: [{ url: "https://img.example/pv4.jpg", width: 544, height: 544 }]
        }
      ];
    },
    async searchArtists(name) {
      return [{ artistId: `aid_${name.toLowerCase().replace(/\s+/g, "_")}`, name }];
    },
    async getArtist(artistId) {
      if (artistId === "aid_the_weeknd") {
        return {
          name: "The Weeknd",
          similarArtists: [
            {
              artistId: "aid_kavinsky",
              name: "Kavinsky",
              thumbnails: [{ url: "https://img.example/kav.jpg", width: 544, height: 544 }]
            },
            {
              artistId: "aid_frank",
              name: "Frank Ocean",
              thumbnails: [{ url: "https://img.example/fo.jpg", width: 544, height: 544 }]
            },
            {
              artistId: "aid_disliked",
              name: "Disliked Artist",
              thumbnails: [{ url: "https://img.example/dis.jpg", width: 544, height: 544 }]
            }
          ]
        };
      }
      return {
        name: "Daft Punk",
        similarArtists: [
          {
            artistId: "aid_kavinsky",
            name: "Kavinsky",
            thumbnails: [{ url: "https://img.example/kav.jpg", width: 544, height: 544 }]
          },
          {
            artistId: "aid_justice",
            name: "Justice",
            thumbnails: [{ url: "https://img.example/just.jpg", width: 544, height: 544 }]
          }
        ]
      };
    }
  };
}

test("sampleStratifiedTop15Artists picks 1 anchor from Top 5 and 2 distinct explorers from ranks 6-15", () => {
  const artists = Array.from({ length: 15 }, (_, idx) => ({
    name: `Artist ${idx + 1}`,
    score: 100 - idx * 5
  }));
  const top5Names = new Set(artists.slice(0, 5).map((a) => a.name));
  const midTierNames = new Set(artists.slice(5, 15).map((a) => a.name));

  const seenCombinations = new Set();
  for (let seed = 1; seed <= 12; seed++) {
    const sample = sampleStratifiedTop15Artists(artists, createSeededRng(seed * 997));
    assert.ok(sample.anchor);
    assert.ok(top5Names.has(sample.anchor.name), "Anchor must come from Top 5");
    assert.equal(sample.explorers.length, 2, "Must pick 2 exploration artists");
    for (const exp of sample.explorers) {
      assert.ok(midTierNames.has(exp.name), `Explorer ${exp.name} should come from ranks 6-15`);
      assert.notEqual(exp.name, sample.anchor.name);
    }
    assert.notEqual(sample.explorers[0].name, sample.explorers[1].name);
    seenCombinations.add(sample.combined.map((a) => a.name).join("|"));
  }
  assert.ok(seenCombinations.size > 3, "Shuffling across refreshes should rotate seed combinations");
});

test("buildHomeRecommendations returns all 4 sections with ranking, diversity, and skip filtering", async () => {
  Object.values(defaultCaches).forEach((c) => c.clear());
  const yt = createFakeYTMusic();

  const res = await buildHomeRecommendations(yt, {
    countryCode: "US",
    refreshSeed: 42,
    preferredArtists: [
      { name: "The Weeknd", score: 50 },
      { name: "Daft Punk", score: 40 }
    ],
    seedTracks: [{ title: "Blinding Lights", artist: "The Weeknd" }],
    skippedArtists: ["Disliked Artist"],
    ownedTrackKeys: ["save your tears|the weeknd"]
  });

  // 1. Suggested tracks exclude owned & skipped, and enforce max 2 per artist
  const suggestedIds = res.suggestedTracks.map((t) => t.videoId);
  assert.ok(suggestedIds.includes("up_1"));
  assert.ok(suggestedIds.includes("up_2"));
  assert.ok(!suggestedIds.includes("up_owned"), "Owned track should be excluded");
  assert.ok(!suggestedIds.includes("up_skipped"), "Skipped artist track should be excluded");
  assert.ok(!suggestedIds.includes("up_4_cap"), "Should cap to 2 tracks per artist");

  // 2. Trending tracks exclude skipped artists
  assert.equal(res.trendingTracks.length, 1);
  assert.equal(res.trendingTracks[0].videoId, "tr_1");

  // 3. Multi-artist playlist ranks above single-artist playlist
  assert.equal(res.recommendedPlaylists[0].playlistId, "pl_multi");
  assert.match(res.recommendedPlaylists[0].matchReason, /(The Weeknd|Daft Punk)/);

  // 4. Multi-seed similar artist ("Kavinsky") ranks first and excludes skipped artists
  assert.equal(res.similarArtists[0].name, "Kavinsky");
  assert.match(res.similarArtists[0].reason, /Similar to/);
  assert.ok(!res.similarArtists.some((a) => a.name === "Disliked Artist"));
  assert.ok(Array.isArray(res.meta.sampledSeedArtists));

  // 5. Exclusion lists filter out already-seen items for infinite feed pagination
  const page2 = await buildHomeRecommendations(yt, {
    countryCode: "US",
    refreshSeed: 99,
    preferredArtists: [
      { name: "The Weeknd", score: 50 },
      { name: "Daft Punk", score: 40 }
    ],
    seedTracks: [{ title: "Blinding Lights", artist: "The Weeknd" }],
    excludeVideoIds: ["up_1"],
    excludePlaylistIds: ["pl_multi"],
    excludeArtistNames: ["Kavinsky"]
  });
  assert.ok(!page2.suggestedTracks.some((t) => t.videoId === "up_1"));
  assert.ok(!page2.recommendedPlaylists.some((p) => p.playlistId === "pl_multi"));
  assert.ok(!page2.similarArtists.some((a) => a.name === "Kavinsky"));
});

test("getPlaylistTracks normalizes playlist videos into track DTOs", async () => {
  const yt = createFakeYTMusic();
  const data = await getPlaylistTracks(yt, "pl_multi");
  assert.equal(data.playlistId, "pl_multi");
  assert.equal(data.tracks.length, 2);
  assert.equal(data.tracks[0].trackUrl, "ytm:pv_1");
});

test("HTTP handler serves /health, POST /v1/recommendations/home, and GET /v1/recommendations/playlist", async () => {
  const yt = createFakeYTMusic();
  const handler = createHandler({ clientFactory: async () => yt });
  const server = http.createServer(handler);

  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    const healthRes = await fetch(`${baseUrl}/health`);
    assert.equal(healthRes.status, 200);
    const healthJson = await healthRes.json();
    assert.equal(healthJson.ok, true);

    const homeRes = await fetch(`${baseUrl}/v1/recommendations/home`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        countryCode: "US",
        refreshSeed: 101,
        preferredArtists: [
          { name: "The Weeknd", score: 25 },
          { name: "Daft Punk", score: 20 }
        ],
        seedTracks: [{ title: "Blinding Lights", artist: "The Weeknd" }]
      })
    });
    assert.equal(homeRes.status, 200);
    const homeJson = await homeRes.json();
    assert.ok(Array.isArray(homeJson.suggestedTracks));
    assert.ok(Array.isArray(homeJson.trendingTracks));
    assert.ok(Array.isArray(homeJson.recommendedPlaylists));
    assert.ok(Array.isArray(homeJson.similarArtists));

    const plRes = await fetch(`${baseUrl}/v1/recommendations/playlist?id=pl_multi`);
    assert.equal(plRes.status, 200);
    const plJson = await plRes.json();
    assert.equal(plJson.tracks.length, 2);

    const badPlRes = await fetch(`${baseUrl}/v1/recommendations/playlist`);
    assert.equal(badPlRes.status, 400);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
});
