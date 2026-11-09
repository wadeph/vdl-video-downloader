import { onCall } from "firebase-functions/v2/https";
import { callableData, requireUid } from "../errors";
import { shareVideoToFollowers } from "../social";
import { normalizeVideoId } from "../validation";

/**
 * 手动把已上传的视频分享给关注者（上传完成自动分享失败后的重试入口）。
 * 关闭了“分享下载到关注者”的账号执行该调用不会发布任何内容。
 */
export const shareToFeed = onCall(async (request) => {
  const uid = requireUid(request);
  const videoId = normalizeVideoId(callableData(request));
  const shared = await shareVideoToFollowers(uid, videoId);
  return { videoId, shared };
});
