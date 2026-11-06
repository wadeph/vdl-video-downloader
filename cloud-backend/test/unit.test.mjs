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
