import { FieldPath } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { getLimits } from "../config";
import { callableData, requireUid } from "../errors";
import { db } from "../firebase";
import {
  followDocumentPath,
  normalizeUid,
  profilePath,
  readSocialProfile,
} from "../social";
import { requiredInteger, requiredString } from "../validation";

interface FollowCursor {
  createdAt: number;
  followId: string;
}

function normalizeCursor(data: Record<string, unknown>): FollowCursor | null {
  const raw = data.cursor;
  if (raw === undefined || raw === null) return null;
  if (typeof raw !== "object" || Array.isArray(raw)) {
    throw new HttpsError("invalid-argument", "分页参数格式不正确。");
  }
  const cursor = raw as Record<string, unknown>;
  return {
    createdAt: requiredInteger(cursor, "createdAt", 946684800000, Number.MAX_SAFE_INTEGER),
    followId: requiredString(cursor, "followId", 300),
  };
}

/**
 * 关注者 / 关注中列表。mode=followers 读取关注了 targetUid 的人，
 * mode=following 读取 targetUid 关注的人；每行附带调用者的关注状态。
 */
export const getFollowList = onCall(async (request) => {
  const callerUid = requireUid(request);
  const data = callableData(request);
  const mode = requiredString(data, "mode", 16);
  if (mode !== "followers" && mode !== "following") {
    throw new HttpsError("invalid-argument", "列表类型不正确。");
  }
  const targetUid = data.uid === undefined || data.uid === null
    ? callerUid
    : normalizeUid(data.uid);
  const cursor = normalizeCursor(data);
  const limits = await getLimits();

  const field = mode === "followers" ? "followeeUid" : "followerUid";
  let query = db.collection("follows")
    .where(field, "==", targetUid)
    .orderBy("createdAt", "desc")
    .orderBy(FieldPath.documentId(), "desc")
    .limit(limits.feedPageSize + 1);
  if (cursor) query = query.startAfter(cursor.createdAt, cursor.followId);

  const snapshot = await query.get();
  const documents = snapshot.docs.slice(0, limits.feedPageSize);
  const lastDocument = documents[documents.length - 1];
  const nextCursor = snapshot.docs.length > limits.feedPageSize && lastDocument
    ? {
      createdAt: Number(lastDocument.data().createdAt ?? 0),
      followId: lastDocument.id,
    }
    : null;

  const uids = documents
    .map((document) => {
      const row = document.data();
      const value = mode === "followers" ? row.followerUid : row.followeeUid;
      return typeof value === "string" ? value : "";
    })
    .filter((uid) => uid.length > 0);

  const profiles = uids.length > 0
    ? await db.getAll(...uids.map((uid) => db.doc(profilePath(uid))))
    : [];
  const byUid = new Map(
    profiles
      .filter((profile) => profile.exists)
      .map((profile) => [profile.id, readSocialProfile(profile.id, profile.data())]),
  );
  const follows = await Promise.all(
    uids.map((uid) => db.doc(followDocumentPath(callerUid, uid)).get()),
  );
  const followingUids = new Set(uids.filter((_, index) => follows[index]?.exists === true));

  const users = uids
    .map((uid) => byUid.get(uid))
    .filter((profile) => profile !== undefined)
    .map((profile) => ({
      uid: profile.uid,
      handle: profile.handle,
      displayName: profile.displayName,
      followersCount: profile.followersCount,
      postsCount: profile.postsCount,
      isSelf: profile.uid === callerUid,
      isFollowing: followingUids.has(profile.uid),
    }));

  return { users, nextCursor };
});
