import { FieldValue } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { callableData, requireUid } from "../errors";
import { db } from "../firebase";
import {
  handleDocumentPath,
  normalizeBio,
  normalizeDisplayName,
  normalizeHandle,
  profilePath,
  readSocialProfile,
} from "../social";

/**
 * 设置公开资料：账号名（唯一）、显示名称、简介与“分享下载到关注者”开关。
 * 账号名通过 handles/{handleLower} 事务预约，保证并发下仍然唯一。
 */
export const setProfile = onCall(async (request) => {
  const uid = requireUid(request);
  const data = callableData(request);
  const handle = normalizeHandle(data.handle);
  const displayName = normalizeDisplayName(data.displayName);
  const bio = normalizeBio(data.bio);
  if (data.shareToFollowers !== undefined && typeof data.shareToFollowers !== "boolean") {
    throw new HttpsError("invalid-argument", "分享开关格式不正确。");
  }
  const shareToFollowers = data.shareToFollowers !== false;

  const profileRef = db.doc(profilePath(uid));
  const handleRef = db.doc(handleDocumentPath(handle));

  return db.runTransaction(async (transaction) => {
    const profileSnapshot = await transaction.get(profileRef);
    const handleSnapshot = await transaction.get(handleRef);
    if (handleSnapshot.exists && handleSnapshot.data()?.uid !== uid) {
      throw new HttpsError("already-exists", "该账号名已被占用，请换一个。");
    }
    const current = readSocialProfile(uid, profileSnapshot.data());
    if (current.handleLower && current.handleLower !== handle) {
      transaction.delete(db.doc(handleDocumentPath(current.handleLower)));
    }
    transaction.set(
      handleRef,
      {
        uid,
        handle,
        displayName,
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true },
    );
    transaction.set(
      profileRef,
      {
        handle,
        handleLower: handle,
        displayName,
        bio,
        shareToFollowers,
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true },
    );
    return {
      handle,
      displayName,
      bio,
      shareToFollowers,
    };
  });
});
