import assert from "node:assert/strict";
import test from "node:test";
import { createHash } from "node:crypto";
import { Readable } from "node:stream";
import {
  MEDIA_CONTENT_TYPES,
  normalizeLibraryCursor,
  normalizeUpload,
  requiredInteger,
  extensionOf,
  sanitizeFileName,
} from "../lib/validation.js";
import {
  hasRecentAuthentication,
  RECENT_AUTH_WINDOW_SECONDS,
  requireRecentAuthentication,
} from "../lib/errors.js";
import { verifySha256 } from "../lib/integrity.js";
import {
  followDocumentId,
  mapFeedPost,
  normalizeBio,
  normalizeDisplayName,
  normalizeHandle,
  normalizeUid,
  postPayload,
  readSocialProfile,
} from "../lib/social.js";

function uploadInput(overrides = {}) {
  return {
    videoId: "a".repeat(32),
    sha256: "a".repeat(64),
    fileName: "clip.mp4",
    contentType: "video/mp4",
    sizeBytes: 8,
    ...overrides,
  };
}

test("byte counts and timestamps reject coerced and fractional integers", () => {
  assert.equal(requiredInteger({ size: 8 }, "size", 1, 16), 8);
  for (const size of [null, true, false, "8", [8], {}, 8.5, NaN, Infinity, Number.MAX_SAFE_INTEGER + 1]) {
    assert.throws(() => requiredInteger({ size }, "size", 1, Number.MAX_SAFE_INTEGER), { code: "invalid-argument" });
    assert.throws(() => normalizeUpload(uploadInput({ sizeBytes: size }), 16), { code: "invalid-argument" });
  }
});

test("upload file extensions and MIME types are supported and consistent", () => {
  const normalized = normalizeUpload(uploadInput({ fileName: "CLIP.MP4", contentType: undefined }), 16);
  assert.equal(normalized.extension, "mp4");
  assert.equal(normalized.contentType, "video/mp4");
  for (const fileName of ["clip.exe", "clip.constructor", "clip.__proto__", "no-extension"]) {
    assert.throws(() => normalizeUpload(uploadInput({ fileName }), 16), { code: "invalid-argument" });
  }
  for (const contentType of ["video/", "video/webm", "application/octet-stream", "video/unknown"]) {
    assert.throws(() => normalizeUpload(uploadInput({ contentType }), 16), { code: "invalid-argument" });
  }
});

test("shortening a long video filename preserves its supported extension", () => {
  const input = uploadInput({ fileName: `${"long-title-".repeat(20)}.mp4` });
  const normalized = normalizeUpload(input, 16);
  assert.equal(normalized.fileName.length, 160);
  assert.ok(normalized.fileName.endsWith(".mp4"));
});

test("integrity verification hashes actual streamed bytes across chunks", async () => {
  const bytes = Buffer.from("original video bytes");
  const sha256 = createHash("sha256").update(bytes).digest("hex");
  await verifySha256(Readable.from([bytes.subarray(0, 4), bytes.subarray(4)]), bytes.length, sha256);
  const altered = Buffer.from(bytes);
  altered[altered.length - 1] ^= 1;
  await assert.rejects(verifySha256(Readable.from([altered]), bytes.length, sha256), { code: "failed-precondition" });
});

test("integrity verification rejects truncated and oversized payloads", async () => {
  const bytes = Buffer.from("valid content");
  const sha256 = createHash("sha256").update(bytes).digest("hex");
  await assert.rejects(verifySha256(Readable.from([bytes.subarray(0, -1)]), bytes.length, sha256), { code: "failed-precondition" });
  const oversized = Readable.from([bytes, Buffer.from("extra")]);
  await assert.rejects(verifySha256(oversized, bytes.length, sha256), { code: "failed-precondition" });
  assert.equal(oversized.destroyed, true);
});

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

test("handles are normalized, validated and reserved names are rejected", () => {
  assert.equal(normalizeHandle("  @Alice_01 "), "alice_01");
  for (const handle of ["ab", "a".repeat(21), "bad name", "bad-name", "名字", "admin", "VDL"]) {
    assert.throws(() => normalizeHandle(handle), { code: "invalid-argument" });
  }
  assert.throws(() => normalizeHandle(undefined), { code: "invalid-argument" });
});

test("display name and bio are trimmed, bounded and control characters removed", () => {
  assert.equal(normalizeDisplayName("  Ada \u0000 Lovelace  "), "Ada Lovelace");
  assert.throws(() => normalizeDisplayName("   "), { code: "invalid-argument" });
  assert.throws(() => normalizeDisplayName("x".repeat(41)), { code: "invalid-argument" });
  assert.equal(normalizeBio(undefined), "");
  assert.equal(normalizeBio("x".repeat(400)).length, 160);
  assert.equal(normalizeBio("  hi\u0007  "), "hi");
});

test("uids and follow document ids are deterministic and validated", () => {
  assert.equal(normalizeUid("abc123XYZ"), "abc123XYZ");
  assert.throws(() => normalizeUid("short"), { code: "invalid-argument" });
  assert.throws(() => normalizeUid("has space"), { code: "invalid-argument" });
  assert.equal(followDocumentId("aaa111", "bbb222"), "aaa111_bbb222");
  assert.notEqual(followDocumentId("aaa111", "bbb222"), followDocumentId("bbb222", "aaa111"));
});

test("social profiles default to sharing enabled and clamp counters", () => {
  const fresh = readSocialProfile("uid-1", undefined);
  assert.equal(fresh.shareToFollowers, true);
  assert.equal(fresh.followersCount, 0);
  assert.equal(fresh.handle, "");

  const stored = readSocialProfile("uid-1", {
    handle: "Ada",
    handleLower: "ada",
    displayName: "Ada",
    shareToFollowers: false,
    followersCount: -5,
    followingCount: 12.9,
    postsCount: "7",
  });
  assert.equal(stored.shareToFollowers, false);
  assert.equal(stored.followersCount, 0);
  assert.equal(stored.followingCount, 12);
  assert.equal(stored.postsCount, 7);
});

test("feed payloads expose source metadata but never storage paths", () => {
  const video = {
    title: "Clip",
    creator: "Ada",
    platform: "X",
    durationSeconds: 12,
    likeCount: 34,
    webpageUrl: "https://x.com/a/status/1",
    thumbnailUrl: "https://img.example/1.jpg",
    storagePath: "users/uid/videos/aaa/original.mp4",
    thumbnailPath: "users/uid/thumbnails/aaa",
  };
  const payload = postPayload(video, "uid-1", "a".repeat(32), 1700000000000);
  assert.equal(payload.ownerUid, "uid-1");
  assert.equal(payload.sharedAt, 1700000000000);
  assert.equal(payload.storagePath, undefined);
  assert.equal(payload.thumbnailPath, undefined);

  const mapped = mapFeedPost("a".repeat(32), payload, { handle: "ada", displayName: "Ada" });
  assert.equal(mapped.ownerHandle, "ada");
  assert.equal(mapped.title, "Clip");
  assert.equal(mapped.webpageUrl, "https://x.com/a/status/1");
});
