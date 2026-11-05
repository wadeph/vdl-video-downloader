import { FieldValue } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { getLimits } from "../config";
import { callableData, requireUid } from "../errors";
import { bucket, db } from "../firebase";
import { accountDeletionPath, readUsage, usageDocumentPath, videoDocumentPath } from "../usage";
import { normalizeVideoId } from "../validation";

/**
 * 上传完成确认：后端直接检查对象大小、SHA-256 与元数据，
 * 确认完整后才把状态改为 available 并在同一事务中结算配额。
 * 重复调用是幂等的，不会重复计入用量。
 */
export const finalizeUpload = onCall(async (request) => {
  const uid = requireUid(request);
  const data = callableData(request);
  const videoId = normalizeVideoId(data);
  const videoRef = db.doc(videoDocumentPath(uid, videoId));
  const snapshot = await videoRef.get();

  if (!snapshot.exists) {
    throw new HttpsError("not-found", "上传记录不存在或已过期。");
  }
  const video = snapshot.data() ?? {};
  if (video.ownerUid !== uid) {
    throw new HttpsError("permission-denied", "无权访问该视频。");
  }
  if (video.status !== "pending_upload" && video.status !== "available") {
    throw new HttpsError("failed-precondition", "该视频当前无法确认上传。");
  }

  const limits = await getLimits();
  const file = bucket.file(String(video.storagePath ?? ""));
  const [metadata] = await file.getMetadata().catch(() => [undefined]);
  if (!metadata) {
    throw new HttpsError("failed-precondition", "云端文件不存在。");
  }

  const storedSize = Number(metadata.size);
  const custom = metadata.metadata ?? {};
  const storedSha = typeof custom.sha256 === "string" ? custom.sha256 : "";
  if (!Number.isFinite(storedSize) || storedSize !== Number(video.sizeBytes)) {
    throw new HttpsError("failed-precondition", "云端文件大小与记录不一致。");
  }
  if (!storedSha || storedSha !== video.sha256) {
    throw new HttpsError("failed-precondition", "云端文件校验失败。");
  }

  let thumbnailPath: string | null = null;
  let thumbnailToken: string | null = null;
  const plannedThumbnail = typeof video.thumbnailPath === "string"
    ? video.thumbnailPath
    : null;
  if (plannedThumbnail) {
    const thumbnailFile = bucket.file(plannedThumbnail);
    const [thumbnailMeta] = await thumbnailFile.getMetadata().catch(() => [undefined]);
    const thumbnailSize = Number(thumbnailMeta?.size);
    const thumbnailType = String(thumbnailMeta?.contentType ?? "");
    if (
      thumbnailMeta &&
      Number.isFinite(thumbnailSize) &&
      thumbnailSize > 0 &&
      thumbnailSize <= limits.maxThumbnailBytes &&
      thumbnailType.startsWith("image/")
    ) {
      thumbnailPath = plannedThumbnail;
    }
  }

  return db.runTransaction(async (transaction) => {
    const currentSnapshot = await transaction.get(videoRef);
    const deletionSnapshot = await transaction.get(db.doc(accountDeletionPath(uid)));
    if (deletionSnapshot.exists) {
      throw new HttpsError("failed-precondition", "账号正在删除，无法确认上传。请完成账号删除。");
    }
    if (!currentSnapshot.exists) {
      throw new HttpsError("not-found", "上传记录不存在或已过期。");
    }
    const current = currentSnapshot.data() ?? {};
    if (current.ownerUid !== uid) {
      throw new HttpsError("permission-denied", "无权访问该视频。");
    }

    if (current.status === "available") {
      if (thumbnailPath && !current.thumbnailPath) {
        transaction.set(
          videoRef,
          {
            thumbnailPath,
            thumbnailToken,
            updatedAt: FieldValue.serverTimestamp(),
          },
          { merge: true },
        );
      }
      return {
        videoId,
        status: "available",
        alreadyAvailable: true,
        thumbnailPath: current.thumbnailPath ?? thumbnailPath,
      };
    }

    // Deletion may have claimed this record while object metadata was inspected.
    if (current.status !== "pending_upload") {
      throw new HttpsError("failed-precondition", "该视频当前无法确认上传。");
    }
    if (current.storagePath !== video.storagePath || current.sha256 !== video.sha256 ||
      Number(current.sizeBytes) !== storedSize) {
      throw new HttpsError("failed-precondition", "上传记录已变更，请重试。");
    }

    const usageRef = db.doc(usageDocumentPath(uid));
    const usageSnapshot = await transaction.get(usageRef);
    const usage = readUsage(usageSnapshot.data());
    const sizeBytes = Number(current.sizeBytes);
    if (!Number.isFinite(sizeBytes) || sizeBytes <= 0) {
      throw new HttpsError("failed-precondition", "上传记录大小无效。");
    }

    transaction.set(
      usageRef,
      {
        usedBytes: usage.usedBytes + sizeBytes,
        reservedBytes: Math.max(0, usage.reservedBytes - sizeBytes),
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true },
    );

    transaction.set(
      videoRef,
      {
        status: "available",
        sizeBytes,
        thumbnailPath,
        thumbnailToken,
        completedAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true },
    );

    return {
      videoId,
      status: "available",
      alreadyAvailable: false,
      thumbnailPath,
      usage: {
        usedBytes: usage.usedBytes + sizeBytes,
        reservedBytes: Math.max(0, usage.reservedBytes - sizeBytes),
      },
    };
  });
});
