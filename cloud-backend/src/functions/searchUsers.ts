import { FieldPath } from "firebase-admin/firestore";
import { onCall } from "firebase-functions/v2/https";
import { callableData, requireUid } from "../errors";
import { db } from "../firebase";
import {
  followDocumentPath,
  profilePath,
  readSocialProfile,
  type SocialProfile,
} from "../social";
import { requiredString } from "../validation";

const SEARCH_LIMIT = 20;

/**
 * 按账号名前缀搜索用户。只查 handles 集合（文档 ID 即小写账号名），
 * 不触碰邮箱；结果附带关注状态，界面可直接显示“关注/已关注”。
 */
export const searchUsers = onCall(async (request) => {
  const callerUid = requireUid(request);
  const data = callableData(request);
  const query = requiredString(data, "query", 40, 2)
    .replace(/^@+/, "")
    .toLowerCase();
  if (!query) return { users: [] };

  const handles = await db.collection("handles")
    .orderBy(FieldPath.documentId())
    .startAt(query)
    .endAt(`${query}\uf8ff`)
    .limit(SEARCH_LIMIT)
    .get();
  if (handles.empty) return { users: [] };

  const uids = handles.docs
    .map((document) => String(document.data().uid ?? ""))
    .filter((uid) => uid.length > 0);
  const profiles = uids.length > 0
    ? await db.getAll(...uids.map((uid) => db.doc(profilePath(uid))))
    : [];
  const byUid = new Map(
    profiles
      .filter((snapshot) => snapshot.exists)
      .map((snapshot) => [snapshot.id, readSocialProfile(snapshot.id, snapshot.data())]),
  );

  const follows = await Promise.all(
    uids.map((uid) => db.doc(followDocumentPath(callerUid, uid)).get()),
  );
  const followingUids = new Set(
    uids.filter((_, index) => follows[index]?.exists === true),
  );

  const users = uids
    .map((uid) => byUid.get(uid))
    .filter((profile): profile is SocialProfile =>
      profile !== undefined && profile.handle.length > 0
    )
    .map((profile) => ({
      uid: profile.uid,
      handle: profile.handle,
      displayName: profile.displayName,
      followersCount: profile.followersCount,
      postsCount: profile.postsCount,
      isSelf: profile.uid === callerUid,
      isFollowing: followingUids.has(profile.uid),
    }));

  return { users };
});
