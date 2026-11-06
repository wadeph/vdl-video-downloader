import { FieldValue } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { getLimits } from "../config";
import { callableData, requireUid } from "../errors";
import { db } from "../firebase";
import { accountDeletionPath, readUsage, usageDocumentPath, videoDocumentPath } from "../usage";
import {
  normalizeUpload,
  thumbnailStoragePath,
  videoStoragePath,
} from "../validation";

/**
 * 上传前预约：校验大小/配额，创建 pending_upload 元数据文档。
 * 客户端随后只能把与预约大小完全一致的对象写入该路径（见 storage.rules）。
 */
export const beginUpload = onCall(async (request) => {
  const uid = requireUid(request);
  const data = callableData(request);
  const limits = await getLimits();
  const input = normalizeUpload(data, limits.maxFileBytes);

  const videoRef = db.doc(videoDocumentPath(uid, input.videoId));
  const usageRef = db.doc(usageDocumentPath(uid));
  const storagePath = videoStoragePath(uid, input);
  const thumbnailPath = thumbnailStoragePath(uid, input.videoId);

  return db.runTransaction(async (transaction) => {
    const videoSnapshot = await transaction.get(videoRef);
    const usageSnapshot = await transaction.get(usageRef);
    const deletionSnapshot = await transaction.get(db.doc(accountDeletionPath(uid)));
    if (deletionSnapshot.exists) {
      throw new HttpsError("failed-precondition", "账号正在删除，无法上传新视频。请完成账号删除。");
    }
    const usage = readUsage(usageSnapshot.data());

    if (videoSnapshot.exists) {
      const existing = videoSnapshot.data() ?? {};
      if (existing.ownerUid !== uid) {
        throw new HttpsError("permission-denied", "无权访问该视频。");
      }
      if ((existing.status === "available" || existing.status === "pending_upload") &&
        (existing.sha256 !== input.sha256 || Number(existing.sizeBytes) !== input.sizeBytes)) {
        throw new HttpsError("already-exists", "同一视频 ID 已存在不同的文件内容。");
      }
      if (existing.status === "available") {
        return {
          videoId: input.videoId,
          status: "available",
          alreadyAvailable: true,
          uploadPath: existing.storagePath ?? storagePath,
          thumbnailPath: existing.thumbnailPath ?? null,
          usage,
          limits,
        };
      }
      if (existing.status !== "pending_upload") {
        throw new HttpsError("failed-precondition", "该视频当前不可上传。");
      }

      transaction.set(
        videoRef,
        {
          title: input.title,
          creator: input.creator,
          platform: input.platform,
          webpageUrl: input.webpageUrl,
          sourceId: input.sourceId,
          durationSeconds: input.durationSeconds,
          likeCount: input.likeCount,
          contentType: input.contentType,
          fileName: input.fileName,
          downloadedAt: input.downloadedAt,
          maxThumbnailBytes: limits.maxThumbnailBytes,
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true },
      );

      return {
        videoId: input.videoId,
        status: "pending_upload",
        alreadyAvailable: false,
        uploadPath: existing.storagePath ?? storagePath,
        thumbnailPath: existing.thumbnailPath ?? thumbnailPath,
        usage,
        limits,
      };
    }

    if (usage.usedBytes + usage.reservedBytes + input.sizeBytes > limits.userQuotaBytes) {
      throw new HttpsError(
        "resource-exhausted",
        "云端存储空间不足，请删除一些云端视频或提高配额。",
        {
          usedBytes: usage.usedBytes,
          reservedBytes: usage.reservedBytes,
          quotaBytes: limits.userQuotaBytes,
          requestedBytes: input.sizeBytes,
        },
      );
    }

    transaction.set(
      usageRef,
      {
        usedBytes: usage.usedBytes,
        reservedBytes: usage.reservedBytes + input.sizeBytes,
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true },
    );

    transaction.set(videoRef, {
      ownerUid: uid,
      videoId: input.videoId,
      sha256: input.sha256,
      status: "pending_upload",
      fileName: input.fileName,
      title: input.title,
      creator: input.creator,
      platform: input.platform,
      durationSeconds: input.durationSeconds,
      likeCount: input.likeCount,
      webpageUrl: input.webpageUrl,
      sourceId: input.sourceId,
      sizeBytes: input.sizeBytes,
      contentType: input.contentType,
      storagePath,
      thumbnailPath,
      maxThumbnailBytes: limits.maxThumbnailBytes,
      thumbnailToken: null,
      downloadedAt: input.downloadedAt,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });

    return {
      videoId: input.videoId,
      status: "pending_upload",
      alreadyAvailable: false,
      uploadPath: storagePath,
      thumbnailPath,
      usage: {
        usedBytes: usage.usedBytes,
        reservedBytes: usage.reservedBytes + input.sizeBytes,
      },
      limits,
    };
  });
});
