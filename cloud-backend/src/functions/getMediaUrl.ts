import { HttpsError, onCall } from "firebase-functions/v2/https";
import { getLimits } from "../config";
import { callableData, requireUid } from "../errors";
import { db } from "../firebase";
import { signedReadUrl, thumbnailUrlFor } from "../media";
import { videoDocumentPath } from "../usage";
import { normalizeVideoId } from "../validation";

/**
 * 播放/下载前校验归属，然后签发短期只读 URL。
 * 用户即使猜到别人的 videoId，也只会命中自己路径下的文档（不存在 -> not-found）。
 */
export const getMediaUrl = onCall(async (request) => {
  const uid = requireUid(request);
  const data = callableData(request);
  const videoId = normalizeVideoId(data);
  const limits = await getLimits();

  const snapshot = await db.doc(videoDocumentPath(uid, videoId)).get();
  if (!snapshot.exists) {
    throw new HttpsError("not-found", "云端视频不存在。");
  }
  const video = snapshot.data() ?? {};
  if (video.ownerUid !== uid) {
    throw new HttpsError("permission-denied", "无权访问该视频。");
  }
  if (video.status !== "available") {
    throw new HttpsError("failed-precondition", "视频尚未完成上传。");
  }

  const storagePath = String(video.storagePath ?? "");
  if (!storagePath) {
    throw new HttpsError("failed-precondition", "云端文件路径缺失。");
  }

  const generation = typeof video.storageGeneration === "string" ? video.storageGeneration : undefined;
  const url = await signedReadUrl(storagePath, limits.playbackUrlTtlMinutes, generation);
  const thumbnailPath = typeof video.thumbnailPath === "string"
    ? video.thumbnailPath
    : "";
  const thumbnailUrl = await thumbnailUrlFor(thumbnailPath, limits.playbackUrlTtlMinutes).catch(
    () => null,
  );

  return {
    videoId,
    url,
    thumbnailUrl,
    fileName: String(video.fileName ?? ""),
    contentType: String(video.contentType ?? "video/mp4"),
    sizeBytes: Number(video.sizeBytes ?? 0),
    expiresAt: Date.now() + limits.playbackUrlTtlMinutes * 60_000,
  };
});
