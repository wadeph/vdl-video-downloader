import { FieldPath } from "firebase-admin/firestore";
import { onCall } from "firebase-functions/v2/https";
import { getLimits } from "../config";
import { callableData, requireUid } from "../errors";
import { db } from "../firebase";
import { thumbnailUrlFor } from "../media";
import { readUsage, usageDocumentPath } from "../usage";
import { normalizeLibraryCursor } from "../validation";

/**
 * 返回当前登录用户的云端视频库与用量。
 * 路径固定为 users/{uid}/videos，客户端无法通过参数指定其他 uid。
 */
export const getLibrary = onCall(async (request) => {
  const uid = requireUid(request);
  const limits = await getLimits();
  const cursor = normalizeLibraryCursor(callableData(request));
  let query = db.collection(`users/${uid}/videos`)
    .orderBy("downloadedAt", "desc")
    .orderBy(FieldPath.documentId(), "desc")
    .limit(limits.libraryPageSize + 1);
  if (cursor) query = query.startAfter(cursor.downloadedAt, cursor.videoId);

  const [videoSnapshot, usageSnapshot] = await Promise.all([
    query.get(),
    db.doc(usageDocumentPath(uid)).get(),
  ]);

  const documents = videoSnapshot.docs.slice(0, limits.libraryPageSize);
  const lastDocument = documents[documents.length - 1];
  const nextCursor = videoSnapshot.docs.length > limits.libraryPageSize && lastDocument
    ? { downloadedAt: Number(lastDocument.data().downloadedAt), videoId: lastDocument.id }
    : null;

  const videos = await Promise.all(
    documents.map(async (document) => {
      const data = document.data();
      const plannedThumbnail = typeof data.thumbnailPath === "string"
        ? data.thumbnailPath
        : "";
      const privateThumbnail = await thumbnailUrlFor(plannedThumbnail, limits.playbackUrlTtlMinutes).catch(
        () => null,
      );
      const sourceThumbnail = typeof data.thumbnailUrl === "string"
        ? data.thumbnailUrl
        : "";
      return {
        id: document.id,
        status: String(data.status ?? "pending_upload"),
        fileName: String(data.fileName ?? ""),
        title: String(data.title ?? ""),
        creator: String(data.creator ?? ""),
        platform: String(data.platform ?? ""),
        durationSeconds: Number(data.durationSeconds ?? 0),
        likeCount: Number(data.likeCount ?? 0),
        webpageUrl: String(data.webpageUrl ?? ""),
        sourceId: String(data.sourceId ?? ""),
        sizeBytes: Number(data.sizeBytes ?? 0),
        contentType: String(data.contentType ?? "video/mp4"),
        downloadedAt: Number(data.downloadedAt ?? 0),
        sha256: String(data.sha256 ?? ""),
        thumbnailUrl: privateThumbnail || sourceThumbnail,
        hasPrivateThumbnail: Boolean(privateThumbnail),
      };
    }),
  );

  return {
    videos,
    nextCursor,
    usage: readUsage(usageSnapshot.data()),
    limits: {
      maxFileBytes: limits.maxFileBytes,
      maxThumbnailBytes: limits.maxThumbnailBytes,
      userQuotaBytes: limits.userQuotaBytes,
      playbackUrlTtlMinutes: limits.playbackUrlTtlMinutes,
    },
    syncedAt: Date.now(),
  };
});
