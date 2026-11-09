import { randomUUID } from "node:crypto";
import { FieldValue, type Timestamp } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { logger } from "firebase-functions";
import { callableData, requireUid } from "../errors";
import { db } from "../firebase";
import { deleteObjectVersion, objectVersion, type ObjectVersion } from "../media";
import { removePublishedPost } from "../social";
import { readUsage, usageDocumentPath, videoDocumentPath } from "../usage";
import { normalizeVideoId } from "../validation";

/**
 * Claim a deletion transactionally before touching storage. Stale-upload cleanup
 * checks its cutoff in this same transaction, so renewed/completed uploads survive.
 * Persist exact generations so concurrent/retried deletion cannot remove a newer
 * upload reusing the path. Failed deletions retain a recoverable tombstone.
 */
export async function purgeVideo(
  uid: string,
  videoId: string,
  staleBefore?: Timestamp,
  expectedDeletionId?: string,
): Promise<boolean> {
  const videoRef = db.doc(videoDocumentPath(uid, videoId));
  const claim = await db.runTransaction(async (transaction) => {
    const snapshot = await transaction.get(videoRef);
    if (!snapshot.exists) return null;
    const video = snapshot.data() ?? {};
    if (video.ownerUid !== uid) {
      throw new HttpsError("permission-denied", "无权访问该视频。");
    }
    // Recovery operates on its exact tombstone, never a later incarnation.
    if (expectedDeletionId !== undefined &&
      (video.status !== "deleting" || video.deletionId !== expectedDeletionId)) return null;
    if (video.status !== "deleting") {
      if (staleBefore) {
        const updatedAt = video.updatedAt as Timestamp | undefined;
        if (video.status !== "pending_upload" ||
          !updatedAt || typeof updatedAt.toMillis !== "function" ||
          updatedAt.toMillis() >= staleBefore.toMillis()) return null;
      }
      if (video.status !== "pending_upload" && video.status !== "available") {
        throw new HttpsError("failed-precondition", "该视频当前无法删除。");
      }
      const deletionId = randomUUID();
      transaction.set(videoRef, {
        status: "deleting",
        deletionId,
        deletionPreviousStatus: video.status,
        updatedAt: FieldValue.serverTimestamp(),
      }, { merge: true });
      return { ...video, deletionId };
    }
    if (typeof video.deletionId !== "string" || !video.deletionId) {
      throw new HttpsError("failed-precondition", "删除记录无效。");
    }
    return video;
  });
  if (!claim) return false;

  let objects: ObjectVersion[];
  try {
    const paths = [...new Set([claim.storagePath, claim.thumbnailPath]
      .filter((path): path is string => typeof path === "string" && path.length > 0))];
    const captured = Array.isArray(claim.deletionObjects)
      ? claim.deletionObjects as ObjectVersion[]
      : (await Promise.all(paths.map(objectVersion)))
        .filter((version): version is ObjectVersion => version !== null);
    const planned = await db.runTransaction(async (transaction) => {
      const snapshot = await transaction.get(videoRef);
      const current = snapshot.data();
      if (!current || current.status !== "deleting" || current.deletionId !== claim.deletionId) {
        return null;
      }
      if (Array.isArray(current.deletionObjects)) return current.deletionObjects as ObjectVersion[];
      transaction.set(videoRef, { deletionObjects: captured }, { merge: true });
      return captured;
    });
    if (!planned) return false;
    objects = planned;
    await Promise.all(objects.map(deleteObjectVersion));
  } catch {
    throw new HttpsError("internal", "云端文件删除失败，请稍后重试。");
  }

  const purged = await db.runTransaction(async (transaction) => {
    const latest = await transaction.get(videoRef);
    if (!latest.exists) return true;
    const current = latest.data() ?? {};
    if (current.ownerUid !== uid) {
      throw new HttpsError("permission-denied", "无权访问该视频。");
    }
    if (current.status !== "deleting" || current.deletionId !== claim.deletionId) return false;

    const usageRef = db.doc(usageDocumentPath(uid));
    const usageSnapshot = await transaction.get(usageRef);
    const usage = readUsage(usageSnapshot.data());
    const sizeBytes = Number(current.sizeBytes ?? 0);
    const wasAvailable = current.deletionPreviousStatus === "available";

    const nextUsed = wasAvailable
      ? Math.max(0, usage.usedBytes - sizeBytes)
      : usage.usedBytes;
    const nextReserved = wasAvailable
      ? usage.reservedBytes
      : Math.max(0, usage.reservedBytes - sizeBytes);

    transaction.set(
      usageRef,
      {
        usedBytes: nextUsed,
        reservedBytes: nextReserved,
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true },
    );
    transaction.delete(videoRef);
    return true;
  });

  if (purged) {
    // 视频被删除后，它对应的动态也应该从自己和关注者的列表里消失。
    try {
      await removePublishedPost(uid, videoId);
    } catch (error) {
      logger.warn("could not remove shared post", error);
    }
  }
  return purged;
}

export const deleteVideo = onCall(async (request) => {
  const uid = requireUid(request);
  const data = callableData(request);
  const videoId = normalizeVideoId(data);
  const deleted = await purgeVideo(uid, videoId);
  return { videoId, deleted };
});
