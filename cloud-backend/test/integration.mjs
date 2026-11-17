import assert from "node:assert/strict";
import { createHash, randomUUID } from "node:crypto";
import {
  createUserWithEmailAndPassword,
  connectAuthEmulator,
  getAuth,
  signInWithEmailAndPassword,
  signOut,
} from "firebase/auth";
import {
  doc,
  getDoc,
  getFirestore,
  connectFirestoreEmulator,
} from "firebase/firestore";
import {
  ref,
  uploadBytes,
  getDownloadURL,
  getStorage,
  connectStorageEmulator,
} from "firebase/storage";
import {
  connectFunctionsEmulator,
  getFunctions,
  httpsCallable,
} from "firebase/functions";
import { initializeApp, deleteApp } from "firebase/app";
import { initializeApp as initAdminApp, deleteApp as deleteAdminApp } from "firebase-admin/app";
import { getFirestore as getAdminFirestore, Timestamp } from "firebase-admin/firestore";
import { getStorage as getAdminStorage } from "firebase-admin/storage";

const PROJECT_ID = "demo-vdl";
const BUCKET = "demo-vdl.appspot.com";
const FUNCTIONS_HOST = "127.0.0.1";
const FUNCTIONS_PORT = 5001;

const adminApp = initAdminApp({
  projectId: PROJECT_ID,
  storageBucket: BUCKET,
});
const adminDb = getAdminFirestore(adminApp);
const adminBucket = getAdminStorage(adminApp).bucket(BUCKET);
const clientApps = [];

function configureUser(name) {
  const app = initializeApp(
    {
      apiKey: "fake-api-key",
      appId: `1:1234567890:web:${name}`,
      projectId: PROJECT_ID,
      storageBucket: BUCKET,
    },
    name,
  );
  clientApps.push(app);
  const auth = getAuth(app);
  connectAuthEmulator(auth, "http://127.0.0.1:9099", { disableWarnings: true });
  const db = getFirestore(app);
  connectFirestoreEmulator(db, "127.0.0.1", 8080);
  const storage = getStorage(app);
  connectStorageEmulator(storage, "127.0.0.1", 9199);
  const functions = getFunctions(app, "us-central1");
  connectFunctionsEmulator(functions, FUNCTIONS_HOST, FUNCTIONS_PORT);
  return { app, auth, db, storage, functions };
}

async function signUp(user, email) {
  const credential = await createUserWithEmailAndPassword(
    user.auth,
    email,
    "Test1234!",
  );
  return credential.user;
}

async function signIn(user, email) {
  await signInWithEmailAndPassword(user.auth, email, "Test1234!");
}

async function call(user, name, data = {}) {
  const callable = httpsCallable(user.functions, name);
  const result = await callable(data);
  return result.data;
}

async function deleteAccountCloud(user) {
  // The backend gates deletion on the ID token's auth_time. Reauthentication
  // alone does not rewrite a cached token, so refresh it like the Android app.
  await user.auth.currentUser.getIdToken(true);
  return call(user, "deleteAccountCloudData");
}

async function expectError(promise, codePart) {
  try {
    await promise;
    assert.fail(`expected error containing ${codePart}`);
  } catch (error) {
    const code = String(error.code ?? "");
    if (!code.includes(codePart)) {
      throw error;
    }
    return error;
  }
}

async function adminUsage(uid) {
  const snapshot = await adminDb.doc(`users/${uid}/meta/usage`).get();
  return snapshot.data() ?? {};
}

async function waitFor(fn, predicate, timeoutMs = 5000) {
  const started = Date.now();
  let value = await fn();
  while (!predicate(value)) {
    if (Date.now() - started > timeoutMs) {
      throw new Error("waitFor timed out");
    }
    await new Promise((resolve) => setTimeout(resolve, 100));
    value = await fn();
  }
  return value;
}

function resetLimits() {
  return adminDb.doc("config/limits").set({
    maxFileBytes: 500 * 1024 * 1024,
    maxThumbnailBytes: 5 * 1024 * 1024,
    userQuotaBytes: 5 * 1024 * 1024 * 1024,
    playbackUrlTtlMinutes: 60,
    staleUploadMinutes: 1440,
    libraryPageSize: 300,
  });
}

async function uploadVideo(user, uid, begin, bytes, sha256, { wrongSize = false } = {}) {
  const payload = wrongSize ? Buffer.from(bytes.subarray(0, Math.max(1, bytes.length - 100))) : bytes;
  await uploadBytes(ref(user.storage, begin.uploadPath), payload, {
    contentType: "video/mp4",
    customMetadata: {
      sha256,
      videoId: begin.videoId,
      uid,
    },
  });
}

async function uploadThumbnail(user, begin) {
  const bytes = Buffer.from([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46, 0x49, 0x46, 0x00]);
  await uploadBytes(ref(user.storage, begin.thumbnailPath), bytes, {
    contentType: "image/jpeg",
    customMetadata: { videoId: begin.videoId },
  });
}

function makeVideo(seed) {
  const bytes = Buffer.alloc(64 * 1024 + seed * 7, seed);
  const sha256 = createHash("sha256").update(bytes).digest("hex");
  return {
    bytes,
    sha256,
    videoId: sha256.slice(0, 32),
    input: (uid, fileName = `clip-${seed}.mp4`) => ({
      videoId: sha256.slice(0, 32),
      sha256,
      fileName,
      title: `测试视频 ${seed}`,
      creator: "VDL Test",
      platform: seed === 1 ? "YouTube" : "Instagram",
      durationSeconds: 12,
      webpageUrl: "https://example.com/video",
      sourceId: `source-${seed}`,
      sizeBytes: bytes.length,
      contentType: "video/mp4",
      downloadedAt: Date.now(),
    }),
  };
}

async function main() {
  await resetLimits();
  // Reuse this test process's Admin app/emulator connections for deterministic races.
  const { purgeVideo } = await import("../lib/functions/deleteVideo.js");
  const { objectVersion, deleteObjectVersion } = await import("../lib/media.js");

  const emailA = `alice-${randomUUID()}@example.com`;
  const emailB = `bob-${randomUUID()}@example.com`;
  const userA = configureUser(`a-${randomUUID()}`);
  const userB = configureUser(`b-${randomUUID()}`);
  await signUp(userA, emailA);
  await signUp(userB, emailB);
  const uidA = userA.auth.currentUser.uid;
  const uidB = userB.auth.currentUser.uid;

  // 1. 预约 + 上传 + 完整性确认
  const first = makeVideo(1);
  const begin1 = await call(userA, "beginUpload", first.input(uidA));
  assert.equal(begin1.status, "pending_upload");
  assert.match(begin1.uploadPath, new RegExp(`users/${uidA}/videos/`));

  // 大小与预约不一致时 Storage 规则拒绝
  await expectError(
    uploadVideo(userA, uidA, begin1, first.bytes, first.sha256, { wrongSize: true }),
    "storage/unauthorized",
  );

  await uploadVideo(userA, uidA, begin1, first.bytes, first.sha256);
  // One reservation must authorize exactly one object, not every allowed extension.
  await expectError(
    uploadBytes(ref(userA.storage, begin1.uploadPath.replace(/\.mp4$/, ".webm")), first.bytes, {
      contentType: "video/webm",
      customMetadata: { sha256: first.sha256, videoId: first.videoId, uid: uidA },
    }),
    "storage/unauthorized",
  );

  // The reservation carries the configured thumbnail limit into Storage rules.
  const firstReservation = await adminDb.doc(`users/${uidA}/videos/${first.videoId}`).get();
  assert.equal(firstReservation.data().maxThumbnailBytes, 5 * 1024 * 1024);
  await expectError(
    uploadBytes(ref(userA.storage, begin1.thumbnailPath), Buffer.alloc(5 * 1024 * 1024 + 1), {
      contentType: "image/jpeg",
    }),
    "storage/unauthorized",
  );
  await uploadThumbnail(userA, begin1);

  const finalized = await call(userA, "finalizeUpload", { videoId: first.videoId });
  assert.equal(finalized.status, "available");
  const verifiedFirst = (await adminDb.doc(`users/${uidA}/videos/${first.videoId}`).get()).data();
  assert.equal(verifiedFirst.verifiedSha256, first.sha256);
  assert.ok(verifiedFirst.storageGeneration);

  // Reusing an available ID must still match the full hash and byte count.
  const mismatchedSha = first.sha256.slice(0, 32) +
    (first.sha256.slice(32) === "0".repeat(32) ? "1" : "0").repeat(32);
  await expectError(call(userA, "beginUpload", { ...first.input(uidA), sha256: mismatchedSha }), "already-exists");
  await expectError(call(userA, "beginUpload", { ...first.input(uidA), sizeBytes: first.bytes.length + 1 }), "already-exists");
  assert.equal((await call(userA, "beginUpload", first.input(uidA))).alreadyAvailable, true);

  // Available media is immutable: a thumbnail cannot be replaced after confirmation.
  await expectError(uploadThumbnail(userA, begin1), "storage/unauthorized");

  const usageAfter = await waitFor(
    () => adminUsage(uidA),
    (usage) => Number(usage.usedBytes) === first.bytes.length && Number(usage.reservedBytes) === 0,
  );
  assert.equal(usageAfter.usedBytes, first.bytes.length);

  // 重复确认不会重复计入配额
  await call(userA, "finalizeUpload", { videoId: first.videoId });
  const usageIdempotent = await adminUsage(uidA);
  assert.equal(usageIdempotent.usedBytes, first.bytes.length);

  // 2. 元数据与缩略图只通过后端 API 返回
  const libraryA = await call(userA, "getLibrary");
  assert.equal(libraryA.videos.length, 1);
  assert.equal(libraryA.usage.usedBytes, first.bytes.length);
  assert.ok(libraryA.videos[0].thumbnailUrl, "thumbnail URL expected");
  assert.ok(libraryA.videos[0].title.startsWith("测试视频"));

  // 客户端直读 Firestore 元数据必须被规则拒绝
  await expectError(
    getDoc(doc(userA.db, "users", uidA, "videos", first.videoId)),
    "permission-denied",
  );
  await expectError(
    getDoc(doc(userB.db, "users", uidA, "videos", first.videoId)),
    "permission-denied",
  );

  // 客户端不能直接读取 Storage 对象
  await expectError(
    getDownloadURL(ref(userA.storage, begin1.uploadPath)),
    "storage/unauthorized",
  );

  // 3. 播放 URL：短期/模拟器 token URL 可读取真实内容
  const media = await call(userA, "getMediaUrl", { videoId: first.videoId });
  assert.ok(media.url.startsWith("http"));
  const response = await fetch(media.url);
  assert.equal(response.status, 200);
  const downloaded = Buffer.from(await response.arrayBuffer());
  assert.equal(downloaded.length, first.bytes.length);
  assert.equal(createHash("sha256").update(downloaded).digest("hex"), first.sha256);

  const thumbnailResponse = await fetch(libraryA.videos[0].thumbnailUrl);
  assert.equal(thumbnailResponse.status, 200);

  // 4. 第二个用户完全隔离
  const libraryB = await call(userB, "getLibrary");
  assert.equal(libraryB.videos.length, 0);
  await expectError(
    call(userB, "getMediaUrl", { videoId: first.videoId }),
    "not-found",
  );
  const unauthorizedDelete = await call(userB, "deleteVideo", {
    videoId: first.videoId,
  });
  assert.equal(unauthorizedDelete.deleted, false);
  const stillThere = await adminDb.doc(`users/${uidA}/videos/${first.videoId}`).get();
  assert.equal(stillThere.exists, true);
  await expectError(
    uploadBytes(ref(userB.storage, `users/${uidA}/videos/${first.videoId}/original.mp4`), first.bytes, {
      contentType: "video/mp4",
    }),
    "storage/unauthorized",
  );

  // 5. 中断后重试：重复 begin 保持同一预约，上传后只计一次
  const second = makeVideo(2);
  const begin2a = await call(userA, "beginUpload", second.input(uidA));
  const reservedBefore = (await adminUsage(uidA)).reservedBytes;
  const begin2b = await call(userA, "beginUpload", second.input(uidA));
  const reservedAfter = (await adminUsage(uidA)).reservedBytes;
  assert.equal(begin2b.uploadPath, begin2a.uploadPath);
  assert.equal(reservedAfter, reservedBefore);
  await uploadVideo(userA, uidA, begin2b, second.bytes, second.sha256);
  await call(userA, "finalizeUpload", { videoId: second.videoId });
  const usageTwo = await adminUsage(uidA);
  assert.equal(usageTwo.usedBytes, first.bytes.length + second.bytes.length);
  assert.equal(usageTwo.reservedBytes, 0);

  // Forged custom SHA metadata cannot bless different bytes of the same size.
  const forged = makeVideo(13);
  const beginForged = await call(userA, "beginUpload", forged.input(uidA));
  const alteredBytes = Buffer.from(forged.bytes);
  alteredBytes[alteredBytes.length - 1] ^= 1;
  await uploadVideo(userA, uidA, beginForged, alteredBytes, forged.sha256);
  await expectError(call(userA, "finalizeUpload", { videoId: forged.videoId }), "failed-precondition");
  const forgedRef = adminDb.doc(`users/${uidA}/videos/${forged.videoId}`);
  assert.equal((await forgedRef.get()).data().status, "pending_upload");
  assert.equal((await adminUsage(uidA)).usedBytes, usageTwo.usedBytes);
  assert.equal((await adminUsage(uidA)).reservedBytes, forged.bytes.length);
  // Correcting the object then retrying succeeds and is still idempotent.
  await uploadVideo(userA, uidA, beginForged, forged.bytes, forged.sha256);
  await call(userA, "finalizeUpload", { videoId: forged.videoId });
  await call(userA, "finalizeUpload", { videoId: forged.videoId });
  assert.equal((await adminUsage(uidA)).usedBytes, usageTwo.usedBytes + forged.bytes.length);
  assert.equal((await adminUsage(uidA)).reservedBytes, 0);
  assert.equal((await forgedRef.get()).data().verifiedSha256, forged.sha256);
  await call(userA, "deleteVideo", { videoId: forged.videoId });

  // 6. 配额与单文件大小限制
  await adminDb.doc("config/limits").set({
    maxFileBytes: 5000,
    maxThumbnailBytes: 5 * 1024 * 1024,
    userQuotaBytes: 5000,
    playbackUrlTtlMinutes: 60,
    staleUploadMinutes: 1440,
    libraryPageSize: 300,
  });
  const tooLarge = makeVideo(3);
  await expectError(
    call(userA, "beginUpload", tooLarge.input(uidA)),
    "invalid-argument",
  );
  await expectError(
    call(userB, "beginUpload", tooLarge.input(uidB)),
    "invalid-argument",
  );

  // 配额不足（用户 B 配额 5000，预约一个 8000 字节的文件需要先放宽单文件限制）
  await adminDb.doc("config/limits").set({
    maxFileBytes: 20000,
    maxThumbnailBytes: 5 * 1024 * 1024,
    userQuotaBytes: 5000,
    playbackUrlTtlMinutes: 60,
    staleUploadMinutes: 1440,
    libraryPageSize: 300,
  });
  const quotaVideo = makeVideo(4);
  await expectError(
    call(userB, "beginUpload", {
      ...quotaVideo.input(uidB),
      sizeBytes: 8000,
    }),
    "resource-exhausted",
  );
  await resetLimits();

  // Cleanup candidates may have been renewed or finalized since its initial query.
  const staleBefore = Timestamp.fromMillis(Date.now() - 60_000);
  const oldTimestamp = Timestamp.fromMillis(staleBefore.toMillis() - 60_000);
  const renewed = makeVideo(6);
  await call(userA, "beginUpload", renewed.input(uidA));
  const renewedRef = adminDb.doc(`users/${uidA}/videos/${renewed.videoId}`);
  await renewedRef.update({ updatedAt: oldTimestamp });
  const staleCandidate = await renewedRef.get();
  assert.ok(staleCandidate.data().updatedAt.toMillis() < staleBefore.toMillis());
  await call(userA, "beginUpload", renewed.input(uidA));
  const usageBeforeRenewedCleanup = await adminUsage(uidA);
  assert.equal(await purgeVideo(uidA, renewed.videoId, staleBefore), false);
  assert.equal((await renewedRef.get()).data().status, "pending_upload");
  assert.equal((await adminUsage(uidA)).reservedBytes, usageBeforeRenewedCleanup.reservedBytes);
  await call(userA, "deleteVideo", { videoId: renewed.videoId });

  const completed = makeVideo(7);
  const beginCompleted = await call(userA, "beginUpload", completed.input(uidA));
  const completedRef = adminDb.doc(`users/${uidA}/videos/${completed.videoId}`);
  await completedRef.update({ updatedAt: oldTimestamp });
  await uploadVideo(userA, uidA, beginCompleted, completed.bytes, completed.sha256);
  await call(userA, "finalizeUpload", { videoId: completed.videoId });
  assert.equal(await purgeVideo(uidA, completed.videoId, staleBefore), false);
  assert.equal((await completedRef.get()).data().status, "available");
  assert.equal((await adminBucket.file(beginCompleted.uploadPath).exists())[0], true);
  const usedBeforeConcurrentDelete = (await adminUsage(uidA)).usedBytes;
  await Promise.all([purgeVideo(uidA, completed.videoId), purgeVideo(uidA, completed.videoId)]);
  assert.equal((await adminUsage(uidA)).usedBytes, usedBeforeConcurrentDelete - completed.bytes.length);
  assert.equal(await purgeVideo(uidA, completed.videoId), false);
  assert.equal((await adminUsage(uidA)).usedBytes, usedBeforeConcurrentDelete - completed.bytes.length);

  // A deletion interrupted before capturing object generations remains recoverable.
  const interrupted = makeVideo(8);
  const beginInterrupted = await call(userA, "beginUpload", interrupted.input(uidA));
  await uploadVideo(userA, uidA, beginInterrupted, interrupted.bytes, interrupted.sha256);
  const interruptedRef = adminDb.doc(`users/${uidA}/videos/${interrupted.videoId}`);
  await interruptedRef.update({
    status: "deleting",
    deletionId: randomUUID(),
    deletionPreviousStatus: "pending_upload",
    updatedAt: oldTimestamp,
  });
  await expectError(call(userA, "finalizeUpload", { videoId: interrupted.videoId }), "failed-precondition");
  await expectError(call(userA, "beginUpload", interrupted.input(uidA)), "failed-precondition");
  const reservedBeforeRecovery = (await adminUsage(uidA)).reservedBytes;
  assert.equal(await purgeVideo(uidA, interrupted.videoId), true);
  assert.equal((await interruptedRef.get()).exists, false);
  assert.equal((await adminBucket.file(beginInterrupted.uploadPath).exists())[0], false);
  assert.equal((await adminUsage(uidA)).reservedBytes, reservedBeforeRecovery - interrupted.bytes.length);

  // A delayed deletion of an old generation must preserve a replacement upload.
  const replaced = makeVideo(9);
  const beginReplaced = await call(userA, "beginUpload", replaced.input(uidA));
  await uploadVideo(userA, uidA, beginReplaced, replaced.bytes, replaced.sha256);
  const oldVersion = await objectVersion(beginReplaced.uploadPath);
  assert.ok(oldVersion);
  await uploadVideo(userA, uidA, beginReplaced, replaced.bytes, replaced.sha256);
  const newVersion = await objectVersion(beginReplaced.uploadPath);
  assert.notEqual(newVersion.generation, oldVersion.generation);
  await deleteObjectVersion(oldVersion);
  assert.equal((await adminBucket.file(beginReplaced.uploadPath).exists())[0], true);
  await call(userA, "deleteVideo", { videoId: replaced.videoId });

  // Recovery of an old tombstone must not claim a newly recreated record.
  const recreated = makeVideo(10);
  await call(userA, "beginUpload", recreated.input(uidA));
  const recreatedRef = adminDb.doc(`users/${uidA}/videos/${recreated.videoId}`);
  const oldDeletionId = randomUUID();
  await recreatedRef.update({
    status: "deleting",
    deletionId: oldDeletionId,
    deletionPreviousStatus: "pending_upload",
  });
  assert.equal(await purgeVideo(uidA, recreated.videoId, undefined, oldDeletionId), true);
  const beginRecreated = await call(userA, "beginUpload", recreated.input(uidA));
  await uploadVideo(userA, uidA, beginRecreated, recreated.bytes, recreated.sha256);
  await call(userA, "finalizeUpload", { videoId: recreated.videoId });
  const usageBeforeOldRecovery = await adminUsage(uidA);
  assert.equal(await purgeVideo(uidA, recreated.videoId, undefined, oldDeletionId), false);
  assert.equal((await recreatedRef.get()).data().status, "available");
  assert.equal((await adminBucket.file(beginRecreated.uploadPath).exists())[0], true);
  assert.equal((await adminUsage(uidA)).usedBytes, usageBeforeOldRecovery.usedBytes);
  await call(userA, "deleteVideo", { videoId: recreated.videoId });

  // 7. 删除云端视频：对象、记录与配额一起移除
  const deleted = await call(userA, "deleteVideo", { videoId: first.videoId });
  assert.equal(deleted.deleted, true);
  const [exists] = await adminBucket.file(begin1.uploadPath).exists();
  assert.equal(exists, false);
  const [thumbExists] = await adminBucket.file(begin1.thumbnailPath).exists();
  assert.equal(thumbExists, false);
  const deletedDoc = await adminDb.doc(`users/${uidA}/videos/${first.videoId}`).get();
  assert.equal(deletedDoc.exists, false);
  const usageAfterDelete = await adminUsage(uidA);
  assert.equal(usageAfterDelete.usedBytes, second.bytes.length);
  const libraryAfterDelete = await call(userA, "getLibrary");
  assert.equal(libraryAfterDelete.videos.length, 1);

  // 8. 退出登录/无效令牌
  await signOut(userA.auth);
  await expectError(call(userA, "getLibrary"), "unauthenticated");
  const invalidToken = await fetch(
    `http://${FUNCTIONS_HOST}:${FUNCTIONS_PORT}/${PROJECT_ID}/us-central1/getLibrary`,
    {
      method: "POST",
      headers: {
        "content-type": "application/json",
        authorization: "Bearer invalid-token",
      },
      body: JSON.stringify({ data: {} }),
    },
  );
  assert.ok([401, 403].includes(invalidToken.status), `unexpected ${invalidToken.status}`);

  // 9. 账号删除前的云端数据清理
  await signIn(userA, emailA);
  const purge = await deleteAccountCloud(userA);
  assert.ok(purge.deletedVideos >= 1);
  assert.equal((await adminDb.doc(`users/${uidA}/meta/accountDeletion`).get()).exists, true);
  const [secondExists] = await adminBucket.file(
    `users/${uidA}/videos/${second.videoId}/original.mp4`,
  ).exists();
  assert.equal(secondExists, false);
  const usageFinal = await adminUsage(uidA);
  assert.equal(usageFinal.usedBytes, 0);
  assert.equal(usageFinal.reservedBytes, 0);
  const libraryFinal = await call(userA, "getLibrary");
  assert.equal(libraryFinal.videos.length, 0);

  // 10. Pagination returns every video once, including tied download timestamps.
  await adminDb.doc("config/limits").set({ libraryPageSize: 2 }, { merge: true });
  const pageIds = ["1", "2", "3", "4", "5"].map((digit) => digit.repeat(32));
  const downloadedAt = Date.now();
  await Promise.all(pageIds.map((id) => adminDb.doc(`users/${uidA}/videos/${id}`).set({
    ownerUid: uidA,
    videoId: id,
    status: "available",
    downloadedAt,
  })));
  let cursor = null;
  const seen = [];
  do {
    const page = await call(userA, "getLibrary", { cursor });
    assert.ok(page.videos.length <= 2);
    seen.push(...page.videos.map((video) => video.id));
    cursor = page.nextCursor;
    assert.ok(seen.length <= pageIds.length, "pagination must make progress");
  } while (cursor);
  assert.deepEqual(seen, [...pageIds].reverse());
  await expectError(call(userA, "getLibrary", { cursor: { videoId: "../other" } }), "invalid-argument");
  await deleteAccountCloud(userA);
  await resetLimits();

  // An interrupted account cleanup gates writes from another signed-in device.
  const secondDeviceB = configureUser(`b-device-${randomUUID()}`);
  await signIn(secondDeviceB, emailB);
  const gatedVideo = makeVideo(11);
  const beginGated = await call(userB, "beginUpload", gatedVideo.input(uidB));
  await uploadVideo(userB, uidB, beginGated, gatedVideo.bytes, gatedVideo.sha256);
  await adminDb.doc(`users/${uidB}/meta/accountDeletion`).set({
    status: "deleting",
    startedAt: Timestamp.now(),
  });
  const gatedUsage = await adminUsage(uidB);
  const anotherVideo = makeVideo(12);
  await expectError(call(secondDeviceB, "beginUpload", anotherVideo.input(uidB)), "failed-precondition");
  await expectError(
    uploadVideo(secondDeviceB, uidB, beginGated, gatedVideo.bytes, gatedVideo.sha256),
    "storage/unauthorized",
  );
  await expectError(uploadThumbnail(secondDeviceB, beginGated), "storage/unauthorized");
  await expectError(call(secondDeviceB, "finalizeUpload", { videoId: gatedVideo.videoId }), "failed-precondition");
  assert.equal((await adminUsage(uidB)).reservedBytes, gatedUsage.reservedBytes);
  const recoveredAccount = await deleteAccountCloud(userB);
  assert.equal(recoveredAccount.deletedVideos, 1);
  assert.equal((await adminUsage(uidB)).reservedBytes, 0);
  assert.equal((await adminBucket.file(beginGated.uploadPath).exists())[0], false);
  assert.equal((await deleteAccountCloud(secondDeviceB)).deletedVideos, 0);
  await expectError(call(secondDeviceB, "beginUpload", anotherVideo.input(uidB)), "failed-precondition");

  // Cleanup must not blanket-reset counters belonging to another snapshot.
  await adminDb.doc(`users/${uidB}/meta/usage`).set({ usedBytes: 0, reservedBytes: 123 });
  await deleteAccountCloud(userB);
  assert.equal((await adminUsage(uidB)).reservedBytes, 123);

  // 14. 社交：账号名唯一、关注、分享动态 fan-out、删除与账号清理
  const emailC = `carol-${randomUUID()}@example.com`;
  const emailD = `dave-${randomUUID()}@example.com`;
  const userC = configureUser(`c-${randomUUID()}`);
  const userD = configureUser(`d-${randomUUID()}`);
  await signUp(userC, emailC);
  await signUp(userD, emailD);
  const uidC = userC.auth.currentUser.uid;
  const uidD = userD.auth.currentUser.uid;
  const handleC = `carol_${randomUUID().replace(/-/g, "").slice(0, 10)}`;

  await call(userC, "setProfile", {
    handle: handleC,
    displayName: "Carol",
    bio: "sharing clips",
    shareToFollowers: true,
  });
  // 账号名唯一，且保留名不可用
  await expectError(
    call(userD, "setProfile", { handle: handleC, displayName: "Dave" }),
    "already-exists",
  );
  await expectError(
    call(userD, "setProfile", { handle: "admin", displayName: "Dave" }),
    "invalid-argument",
  );
  await call(userD, "setProfile", {
    handle: `dave_${randomUUID().replace(/-/g, "").slice(0, 10)}`,
    displayName: "Dave",
  });

  const search = await call(userD, "searchUsers", { query: handleC.slice(0, 8) });
  assert.ok(search.users.some((entry) => entry.uid === uidC));
  assert.equal(search.users.find((entry) => entry.uid === uidC).isFollowing, false);

  const followResult = await call(userD, "follow", { uid: uidC });
  assert.equal(followResult.following, true);
  assert.equal(followResult.followersCount, 1);
  const profileC = await call(userD, "getUserProfile", { uid: uidC });
  assert.equal(profileC.isFollowing, true);
  assert.equal(profileC.followersCount, 1);
  assert.equal(profileC.email, undefined);

  const followers = await call(userC, "getFollowList", { mode: "followers" });
  assert.ok(followers.users.some((entry) => entry.uid === uidD));
  const following = await call(userD, "getFollowList", { mode: "following" });
  assert.ok(following.users.some((entry) => entry.uid === uidC));

  // C 上传并完成一条视频 → 自动出现在 D 的关注动态
  const socialVideo = makeVideo(21);
  const beginSocial = await call(userC, "beginUpload", socialVideo.input(uidC));
  await uploadVideo(userC, uidC, beginSocial, socialVideo.bytes, socialVideo.sha256);
  await call(userC, "finalizeUpload", { videoId: socialVideo.videoId });

  const postDoc = await adminDb.doc(`users/${uidC}/posts/${socialVideo.videoId}`).get();
  assert.equal(postDoc.exists, true);
  assert.equal(postDoc.data().storagePath, undefined);
  const feedDoc = await adminDb.doc(`users/${uidD}/feed/${socialVideo.videoId}`).get();
  assert.equal(feedDoc.exists, true);

  const feed = await call(userD, "getFeed");
  const sharedPost = feed.posts.find((post) => post.id === socialVideo.videoId);
  assert.ok(sharedPost);
  assert.equal(sharedPost.ownerHandle, handleC);
  assert.equal(sharedPost.webpageUrl, "https://example.com/video");

  // 自己的 feed 不含自己的动态
  const ownFeed = await call(userC, "getFeed");
  assert.equal(ownFeed.posts.some((post) => post.id === socialVideo.videoId), false);

  // 别人不能删除我的动态
  const foreignDelete = await call(userD, "deletePost", { postId: socialVideo.videoId });
  assert.equal(foreignDelete.deleted, false);

  // 取消关注后不再收到新动态，但已经收到的保留
  await call(userD, "unfollow", { uid: uidC });
  const secondSocialVideo = makeVideo(22);
  const beginSecond = await call(userC, "beginUpload", secondSocialVideo.input(uidC));
  await uploadVideo(userC, uidC, beginSecond, secondSocialVideo.bytes, secondSocialVideo.sha256);
  await call(userC, "finalizeUpload", { videoId: secondSocialVideo.videoId });
  assert.equal(
    (await adminDb.doc(`users/${uidD}/feed/${secondSocialVideo.videoId}`).get()).exists,
    false,
  );
  assert.equal(
    (await adminDb.doc(`users/${uidD}/feed/${socialVideo.videoId}`).get()).exists,
    true,
  );

  // 关闭分享开关后既不上传动态，手动 shareToFeed 也不发布
  await call(userC, "setProfile", {
    handle: handleC,
    displayName: "Carol",
    shareToFollowers: false,
  });
  const thirdSocialVideo = makeVideo(23);
  const beginThird = await call(userC, "beginUpload", thirdSocialVideo.input(uidC));
  await uploadVideo(userC, uidC, beginThird, thirdSocialVideo.bytes, thirdSocialVideo.sha256);
  await call(userC, "finalizeUpload", { videoId: thirdSocialVideo.videoId });
  assert.equal(
    (await adminDb.doc(`users/${uidC}/posts/${thirdSocialVideo.videoId}`).get()).exists,
    false,
  );
  const manualShare = await call(userC, "shareToFeed", { videoId: thirdSocialVideo.videoId });
  assert.equal(manualShare.shared, false);

  // 删除动态会同时清理关注者 feed 里的副本
  const deletedPost = await call(userC, "deletePost", { postId: socialVideo.videoId });
  assert.equal(deletedPost.deleted, true);
  assert.equal((await adminDb.doc(`users/${uidD}/feed/${socialVideo.videoId}`).get()).exists, false);

  // 删除账号会清理动态、关注关系与账号名预约
  await call(userC, "setProfile", {
    handle: handleC,
    displayName: "Carol",
    shareToFollowers: true,
  });
  await call(userD, "follow", { uid: uidC });
  const fourthSocialVideo = makeVideo(24);
  const beginFourth = await call(userC, "beginUpload", fourthSocialVideo.input(uidC));
  await uploadVideo(userC, uidC, beginFourth, fourthSocialVideo.bytes, fourthSocialVideo.sha256);
  await call(userC, "finalizeUpload", { videoId: fourthSocialVideo.videoId });
  assert.equal(
    (await adminDb.doc(`users/${uidD}/feed/${fourthSocialVideo.videoId}`).get()).exists,
    true,
  );

  await deleteAccountCloud(userC);
  assert.equal((await adminDb.doc(`handles/${handleC}`).get()).exists, false);
  assert.equal((await adminDb.doc(`profiles/${uidC}`).get()).exists, false);
  assert.equal((await adminDb.doc(`users/${uidC}/posts/${fourthSocialVideo.videoId}`).get()).exists, false);
  assert.equal(
    (await adminDb.doc(`users/${uidD}/feed/${fourthSocialVideo.videoId}`).get()).exists,
    false,
  );
  const followsLeft = await adminDb.collection("follows")
    .where("followerUid", "==", uidD)
    .where("followeeUid", "==", uidC)
    .get();
  assert.equal(followsLeft.empty, true);

  console.log("integration tests passed");
}

try {
  await main();
} catch (error) {
  console.error(error);
  process.exitCode = 1;
} finally {
  // Always close SDK channels, including assertion failures, so emulators:exec exits.
  await Promise.allSettled(clientApps.map((app) => deleteApp(app)));
  await adminDb.terminate();
  await deleteAdminApp(adminApp);
}
