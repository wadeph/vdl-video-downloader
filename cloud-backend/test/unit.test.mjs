import assert from "node:assert/strict";
import test from "node:test";
import {
  MEDIA_CONTENT_TYPES,
  normalizeLibraryCursor,
  extensionOf,
  sanitizeFileName,
} from "../lib/validation.js";
import {
  hasRecentAuthentication,
  RECENT_AUTH_WINDOW_SECONDS,
  requireRecentAuthentication,
} from "../lib/errors.js";

test("library cursor validates timestamp and stable document ID", () => {
  const cursor = { downloadedAt: 1700000000000, videoId: "a".repeat(32) };
  assert.equal(normalizeLibraryCursor({}), null);
  assert.equal(normalizeLibraryCursor({ cursor: null }), null);
  assert.deepEqual(normalizeLibraryCursor({ cursor }), cursor);
  for (const invalid of ["next", [], {}, { ...cursor, videoId: "../other-user" }, { ...cursor, downloadedAt: -1 }]) {
    assert.throws(() => normalizeLibraryCursor({ cursor: invalid }), { code: "invalid-argument" });
  }
});

test("sanitizeFileName removes paths and unsafe characters", () => {
  assert.equal(sanitizeFileName("../../evil name?.mp4"), "evil name_.mp4");
  assert.equal(sanitizeFileName("  clip\\final.mkv  "), "final.mkv");
  assert.equal(sanitizeFileName(""), "video.mp4");
});

test("extensionOf is case insensitive and handles missing extension", () => {
  assert.equal(extensionOf("VIDEO.MP4"), "mp4");
  assert.equal(extensionOf("no-extension"), "");
  assert.equal(extensionOf("a.b.webm"), "webm");
});

test("supported content types cover the app media extensions", () => {
  for (const extension of ["mp4", "mkv", "webm", "mov", "m4v", "avi", "flv", "ts"]) {
    assert.match(MEDIA_CONTENT_TYPES[extension], /^video\//);
  }
});

test("account deletion requires a recent authentication time", () => {
  const now = 1_700_000_000;
  assert.equal(hasRecentAuthentication(now - 30, now), true);
  assert.equal(
    hasRecentAuthentication(now - RECENT_AUTH_WINDOW_SECONDS, now),
    true,
  );
  assert.equal(
    hasRecentAuthentication(now - RECENT_AUTH_WINDOW_SECONDS - 1, now),
    false,
  );
  assert.equal(hasRecentAuthentication(now + 30, now), false);
  assert.equal(hasRecentAuthentication(undefined, now), false);
  assert.equal(hasRecentAuthentication("not-a-time", now), false);
});

test("stale sessions are rejected before account cleanup begins", () => {
  const now = Math.floor(Date.now() / 1000);
  assert.doesNotThrow(() =>
    requireRecentAuthentication({ auth: { token: { auth_time: now } } })
  );
  assert.throws(
    () =>
      requireRecentAuthentication({
        auth: { token: { auth_time: now - RECENT_AUTH_WINDOW_SECONDS - 1 } },
      }),
    { code: "failed-precondition" },
  );
});
