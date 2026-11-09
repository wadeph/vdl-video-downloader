import { setGlobalOptions } from "firebase-functions/v2";

// 与 Android 客户端 FirebaseFunctions.getInstance() 的默认区域保持一致。
setGlobalOptions({
  region: "us-central1",
  maxInstances: 20,
});

export { beginUpload } from "./functions/beginUpload";
export { finalizeUpload } from "./functions/finalizeUpload";
export { getLibrary } from "./functions/getLibrary";
export { getMediaUrl } from "./functions/getMediaUrl";
export { deleteVideo } from "./functions/deleteVideo";
export { deleteAccountCloudData } from "./functions/deleteAccountCloudData";
export { cleanupStaleUploads } from "./functions/cleanupStaleUploads";

// 社交：公开资料、关注关系与关注动态。
export { setProfile } from "./functions/setProfile";
export { getUserProfile } from "./functions/getUserProfile";
export { searchUsers } from "./functions/searchUsers";
export { follow, unfollow } from "./functions/follow";
export { getFeed } from "./functions/getFeed";
export { getMyPosts } from "./functions/getMyPosts";
export { getFollowList } from "./functions/getFollowList";
export { deletePost } from "./functions/deletePost";
export { shareToFeed } from "./functions/shareToFeed";
