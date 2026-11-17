import { FieldPath } from "firebase-admin/firestore";
import { onCall } from "firebase-functions/v2/https";
import { getLimits } from "../config";
import { callableData, requireUid } from "../errors";
import { db } from "../firebase";
import { mapFeedPost, profilePath, readSocialProfile } from "../social";
import { normalizeFeedCursor } from "../validation";

/** 自己分享过的动态，按分享时间倒序分页；用于个人主页的管理列表。 */
export const getMyPosts = onCall(async (request) => {
  const uid = requireUid(request);
  const limits = await getLimits();
  const cursor = normalizeFeedCursor(callableData(request));

  let query = db.collection(`users/${uid}/posts`)
    .orderBy("sharedAt", "desc")
    .orderBy(FieldPath.documentId(), "desc")
    .limit(limits.feedPageSize + 1);
  if (cursor) query = query.startAfter(cursor.sharedAt, cursor.postId);

  const [snapshot, profileSnapshot] = await Promise.all([
    query.get(),
    db.doc(profilePath(uid)).get(),
  ]);
  const documents = snapshot.docs.slice(0, limits.feedPageSize);
  const lastDocument = documents[documents.length - 1];
  const nextCursor = snapshot.docs.length > limits.feedPageSize && lastDocument
    ? {
      sharedAt: Number(lastDocument.data().sharedAt ?? 0),
      postId: lastDocument.id,
    }
    : null;

  const profile = readSocialProfile(uid, profileSnapshot.data());
  const owner = { handle: profile.handle, displayName: profile.displayName };
  const posts = documents.map((document) => {
    const data = document.data();
    return mapFeedPost(document.id, { ...data, ownerUid: uid }, owner);
  });

  return { posts, nextCursor };
});
