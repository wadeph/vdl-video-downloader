import { onCall } from "firebase-functions/v2/https";
import { callableData, requireUid } from "../errors";
import { removePublishedPost } from "../social";
import { normalizeVideoId } from "../validation";

/** 删除自己分享到动态的条目，并清理关注者 feed 中的副本。 */
export const deletePost = onCall(async (request) => {
  const uid = requireUid(request);
  const postId = normalizeVideoId(callableData(request), "postId");
  const deleted = await removePublishedPost(uid, postId);
  return { postId, deleted };
});
