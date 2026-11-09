import { FieldValue } from "firebase-admin/firestore";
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

/** 关注某人：写入关注关系并同时维护双方的计数。 */
export const follow = onCall(async (request) => {
  const uid = requireUid(request);
  const targetUid = normalizeUid(callableData(request).uid);
  if (targetUid === uid) {
    throw new HttpsError("invalid-argument", "不能关注自己。");
  }
  const limits = await getLimits();
  const followRef = db.doc(followDocumentPath(uid, targetUid));
  const callerRef = db.doc(profilePath(uid));
  const targetRef = db.doc(profilePath(targetUid));

  return db.runTransaction(async (transaction) => {
    const followSnapshot = await transaction.get(followRef);
    const callerSnapshot = await transaction.get(callerRef);
    const targetSnapshot = await transaction.get(targetRef);
    if (!targetSnapshot.exists) {
      throw new HttpsError("not-found", "该用户不存在。");
    }
    const caller = readSocialProfile(uid, callerSnapshot.data());
    const target = readSocialProfile(targetUid, targetSnapshot.data());
    if (followSnapshot.exists) {
      return {
        following: true,
        alreadyFollowing: true,
        followersCount: target.followersCount,
        followingCount: caller.followingCount,
      };
    }
    if (caller.followingCount >= limits.maxFollowing) {
      throw new HttpsError(
        "resource-exhausted",
        `最多只能关注 ${limits.maxFollowing} 个账号。`,
      );
    }
    transaction.set(followRef, {
      followerUid: uid,
      followeeUid: targetUid,
      createdAt: Date.now(),
    });
    transaction.set(
      callerRef,
      {
        followingCount: caller.followingCount + 1,
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true },
    );
    transaction.set(
      targetRef,
      {
        followersCount: target.followersCount + 1,
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true },
    );
    return {
      following: true,
      alreadyFollowing: false,
      followersCount: target.followersCount + 1,
      followingCount: caller.followingCount + 1,
    };
  });
});

/** 取消关注：删除关系并把双方计数收敛到不小于 0。 */
export const unfollow = onCall(async (request) => {
  const uid = requireUid(request);
  const targetUid = normalizeUid(callableData(request).uid);
  if (targetUid === uid) {
    throw new HttpsError("invalid-argument", "不能取消关注自己。");
  }
  const followRef = db.doc(followDocumentPath(uid, targetUid));
  const callerRef = db.doc(profilePath(uid));
  const targetRef = db.doc(profilePath(targetUid));

  return db.runTransaction(async (transaction) => {
    const followSnapshot = await transaction.get(followRef);
    const callerSnapshot = await transaction.get(callerRef);
    const targetSnapshot = await transaction.get(targetRef);
    const caller = readSocialProfile(uid, callerSnapshot.data());
    const target = readSocialProfile(targetUid, targetSnapshot.data());
    if (!followSnapshot.exists) {
      return {
        following: false,
        alreadyNotFollowing: true,
        followersCount: target.followersCount,
        followingCount: caller.followingCount,
      };
    }
    transaction.delete(followRef);
    transaction.set(
      callerRef,
      {
        followingCount: Math.max(0, caller.followingCount - 1),
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true },
    );
    if (targetSnapshot.exists) {
      transaction.set(
        targetRef,
        {
          followersCount: Math.max(0, target.followersCount - 1),
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true },
      );
    }
    return {
      following: false,
      alreadyNotFollowing: false,
      followersCount: Math.max(0, target.followersCount - 1),
      followingCount: Math.max(0, caller.followingCount - 1),
    };
  });
});
