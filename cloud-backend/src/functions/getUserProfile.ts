import { HttpsError, onCall } from "firebase-functions/v2/https";
import { callableData, requireUid } from "../errors";
import { db } from "../firebase";
import {
  followDocumentPath,
  handleDocumentPath,
  normalizeHandle,
  normalizeUid,
  profilePath,
  profileResponse,
  readSocialProfile,
} from "../social";

/**
 * 读取公开资料（不含邮箱）：可传 uid 或账号名。
 * 同时返回调用者是否已关注该用户，便于界面直接渲染按钮状态。
 */
export const getUserProfile = onCall(async (request) => {
  const callerUid = requireUid(request);
  const data = callableData(request);

  let targetUid: string;
  if (data.uid !== undefined && data.uid !== null) {
    targetUid = normalizeUid(data.uid);
  } else if (data.handle !== undefined && data.handle !== null) {
    const handle = normalizeHandle(data.handle);
    const snapshot = await db.doc(handleDocumentPath(handle)).get();
    const resolved = String(snapshot.data()?.uid ?? "");
    if (!snapshot.exists || !resolved) {
      throw new HttpsError("not-found", "没有找到该账号。");
    }
    targetUid = resolved;
  } else {
    throw new HttpsError("invalid-argument", "请提供用户 ID 或账号名。");
  }

  const [profileSnapshot, followSnapshot] = await Promise.all([
    db.doc(profilePath(targetUid)).get(),
    db.doc(followDocumentPath(callerUid, targetUid)).get().catch(() => null),
  ]);
  if (!profileSnapshot.exists) {
    throw new HttpsError("not-found", "没有找到该账号。");
  }
  const profile = readSocialProfile(targetUid, profileSnapshot.data());
  return profileResponse(
    profile,
    targetUid === callerUid,
    followSnapshot?.exists === true,
  );
});
