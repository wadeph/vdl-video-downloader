import { FieldPath } from "firebase-admin/firestore";
import { onCall } from "firebase-functions/v2/https";
import { getLimits } from "../config";
import { callableData, requireUid } from "../errors";
import { db } from "../firebase";
import { mapFeedPost, profilePath, readSocialProfile } from "../social";
import { normalizeFeedCursor } from "../validation";

/**
 * 关注动态：读取 users/{uid}/feed，按分享时间倒序分页。
 * 只返回原始作品信息与分享者资料，不返回任何云端文件地址。
 */
export const getFeed = onCall(async (request) => {
  const uid = requireUid(request);
  const limits = await getLimits();
  const cursor = normalizeFeedCursor(callableData(request));

  let query = db.collection(`users/${uid}/feed`)
    .orderBy("sharedAt", "desc")
    .orderBy(FieldPath.documentId(), "desc")
    .limit(limits.feedPageSize + 1);
  if (cursor) query = query.startAfter(cursor.sharedAt, cursor.postId);

  const snapshot = await query.get();
  const documents = snapshot.docs.slice(0, limits.feedPageSize);
  const lastDocument = documents[documents.length - 1];
  const nextCursor = snapshot.docs.length > limits.feedPageSize && lastDocument
    ? {
      sharedAt: Number(lastDocument.data().sharedAt ?? 0),
      postId: lastDocument.id,
    }
    : null;

  const ownerUids = [...new Set(
    documents.map((document) => String(document.data().ownerUid ?? "")),
  )].filter((ownerUid) => ownerUid.length > 0);
  const profiles = ownerUids.length > 0
    ? await db.getAll(...ownerUids.map((ownerUid) => db.doc(profilePath(ownerUid))))
    : [];
  const owners = new Map(
    profiles
      .filter((profile) => profile.exists)
      .map((profile) => [profile.id, readSocialProfile(profile.id, profile.data())]),
  );

  const posts = documents.map((document) => {
    const data = document.data();
    const ownerUid = String(data.ownerUid ?? "");
    const owner = owners.get(ownerUid);
    return mapFeedPost(document.id, data, {
      handle: owner?.handle ?? "",
      displayName: owner?.displayName ?? "",
    });
  });

  return { posts, nextCursor };
});
