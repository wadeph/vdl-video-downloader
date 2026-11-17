import { FieldPath, FieldValue } from "firebase-admin/firestore";
import { HttpsError } from "firebase-functions/v2/https";
import { logger } from "firebase-functions";
import { getLimits } from "./config";
import { db } from "./firebase";
import { videoDocumentPath } from "./usage";

/** 公开账号名：小写字母、数字与下划线，3–20 位。 */
export const HANDLE_PATTERN = /^[a-z0-9_]{3,20}$/;

/** 与产品、系统或路由冲突的保留名，避免被抢注。 */
export const RESERVED_HANDLES = new Set([
  "admin", "administrator", "api", "help", "official", "root", "security",
  "support", "system", "vdl", "vdlapp", "me", "profile", "settings", "null",
  "undefined", "about", "login", "logout", "signup", "download", "library",
]);

const UID_PATTERN = /^[A-Za-z0-9]{6,128}$/;
const CONTROL_CHARS = /[\u0000-\u001f\u007f]/g;
const FOLLOW_PAGE_SIZE = 500;
const WRITE_BATCH_SIZE = 400;

export interface SocialProfile {
  uid: string;
  handle: string;
  handleLower: string;
  displayName: string;
  bio: string;
  shareToFollowers: boolean;
  followersCount: number;
  followingCount: number;
  postsCount: number;
}

export function profilePath(uid: string): string {
  return `profiles/${uid}`;
}

export function handleDocumentPath(handleLower: string): string {
  return `handles/${handleLower}`;
}

export function postDocumentPath(uid: string, postId: string): string {
  return `users/${uid}/posts/${postId}`;
}

export function feedDocumentPath(uid: string, postId: string): string {
  return `users/${uid}/feed/${postId}`;
}

/** 关注关系使用确定的文档 ID，天然去重，无需查询判断是否存在。 */
export function followDocumentId(followerUid: string, followeeUid: string): string {
  return `${followerUid}_${followeeUid}`;
}

export function followDocumentPath(followerUid: string, followeeUid: string): string {
  return `follows/${followDocumentId(followerUid, followeeUid)}`;
}

export function normalizeUid(raw: unknown): string {
  if (typeof raw !== "string") {
    throw new HttpsError("invalid-argument", "缺少用户 ID。");
  }
  const uid = raw.trim();
  if (!UID_PATTERN.test(uid)) {
    throw new HttpsError("invalid-argument", "用户 ID 格式不正确。");
  }
  return uid;
}

export function normalizeHandle(raw: unknown): string {
  if (typeof raw !== "string") {
    throw new HttpsError("invalid-argument", "请填写账号名。");
  }
  const handle = raw.trim().replace(/^@+/, "").toLowerCase();
  if (!HANDLE_PATTERN.test(handle)) {
    throw new HttpsError(
      "invalid-argument",
      "账号名需为 3–20 位小写字母、数字或下划线。",
    );
  }
  if (RESERVED_HANDLES.has(handle)) {
    throw new HttpsError("invalid-argument", "该账号名已被保留，请换一个。");
  }
  return handle;
}

export function normalizeDisplayName(raw: unknown): string {
  if (typeof raw !== "string") {
    throw new HttpsError("invalid-argument", "请填写显示名称。");
  }
  const name = raw.replace(CONTROL_CHARS, "").replace(/\s+/g, " ").trim();
  if (name.length < 1 || name.length > 40) {
    throw new HttpsError("invalid-argument", "显示名称需为 1–40 个字符。");
  }
  return name;
}

export function normalizeBio(raw: unknown): string {
  if (raw === undefined || raw === null) return "";
  if (typeof raw !== "string") {
    throw new HttpsError("invalid-argument", "简介格式不正确。");
  }
  return raw.replace(CONTROL_CHARS, "").replace(/\s+/g, " ").trim().slice(0, 160);
}

function toCount(value: unknown): number {
  const number = Number(value);
  return Number.isFinite(number) && number > 0 ? Math.floor(number) : 0;
}

/** 读取资料文档；缺失的社交字段使用安全默认值（默认分享，符合产品约定）。 */
export function readSocialProfile(uid: string, raw: unknown): SocialProfile {
  const data = raw && typeof raw === "object" ? raw as Record<string, unknown> : {};
  const handle = typeof data.handle === "string" ? data.handle : "";
  const handleLower = typeof data.handleLower === "string" && data.handleLower
    ? data.handleLower
    : handle.toLowerCase();
  return {
    uid,
    handle,
    handleLower,
    displayName: typeof data.displayName === "string" && data.displayName
      ? data.displayName
      : handle,
    bio: typeof data.bio === "string" ? data.bio : "",
    // 未设置过的旧账号按“默认分享”处理。
    shareToFollowers: data.shareToFollowers !== false,
    followersCount: toCount(data.followersCount),
    followingCount: toCount(data.followingCount),
    postsCount: toCount(data.postsCount),
  };
}

export function profileResponse(
  profile: SocialProfile,
  isSelf: boolean,
  isFollowing: boolean,
): Record<string, unknown> {
  return {
    uid: profile.uid,
    handle: profile.handle,
    displayName: profile.displayName,
    bio: profile.bio,
    shareToFollowers: profile.shareToFollowers,
    followersCount: profile.followersCount,
    followingCount: profile.followingCount,
    postsCount: profile.postsCount,
    isSelf,
    isFollowing,
  };
}

/** 分享到动态的内容：只带原始作品信息，不暴露上传文件地址。 */
export function postPayload(
  video: Record<string, unknown>,
  ownerUid: string,
  videoId: string,
  sharedAt: number,
): Record<string, unknown> {
  return {
    videoId,
    ownerUid,
    title: String(video.title ?? ""),
    creator: String(video.creator ?? ""),
    platform: String(video.platform ?? ""),
    durationSeconds: Number(video.durationSeconds ?? 0),
    likeCount: Number(video.likeCount ?? 0),
    webpageUrl: String(video.webpageUrl ?? ""),
    thumbnailUrl: String(video.thumbnailUrl ?? ""),
    sharedAt,
  };
}

export function mapFeedPost(
  postId: string,
  data: Record<string, unknown>,
  owner: { handle: string; displayName: string },
): Record<string, unknown> {
  return {
    id: postId,
    videoId: String(data.videoId ?? ""),
    ownerUid: String(data.ownerUid ?? ""),
    ownerHandle: owner.handle,
    ownerDisplayName: owner.displayName,
    title: String(data.title ?? ""),
    creator: String(data.creator ?? ""),
    platform: String(data.platform ?? ""),
    durationSeconds: Number(data.durationSeconds ?? 0),
    likeCount: Number(data.likeCount ?? 0),
    webpageUrl: String(data.webpageUrl ?? ""),
    thumbnailUrl: String(data.thumbnailUrl ?? ""),
    sharedAt: Number(data.sharedAt ?? 0),
  };
}

/**
 * 把一条已上传的视频发布给关注者：写自己的 posts，并复制到每个关注者的 feed。
 * 幂等：post 已存在时直接返回。任何失败都由调用方决定是否忽略，不影响上传。
 */
export async function shareVideoToFollowers(uid: string, videoId: string): Promise<boolean> {
  const [videoSnapshot, profileSnapshot, postSnapshot] = await Promise.all([
    db.doc(videoDocumentPath(uid, videoId)).get(),
    db.doc(profilePath(uid)).get(),
    db.doc(postDocumentPath(uid, videoId)).get(),
  ]);
  if (!videoSnapshot.exists) return false;
  const video = videoSnapshot.data() ?? {};
  if (video.ownerUid !== uid || video.status !== "available") return false;
  const profile = readSocialProfile(uid, profileSnapshot.data());
  if (!profile.shareToFollowers) return false;
  if (postSnapshot.exists) return true;

  const sharedAt = Date.now();
  const payload = postPayload(video, uid, videoId, sharedAt);
  await db.doc(postDocumentPath(uid, videoId)).set(payload);
  await fanOutToFollowers(uid, videoId, payload);
  await db.doc(profilePath(uid)).set(
    {
      postsCount: FieldValue.increment(1),
      updatedAt: FieldValue.serverTimestamp(),
    },
    { merge: true },
  );
  return true;
}

async function fanOutToFollowers(
  ownerUid: string,
  postId: string,
  payload: Record<string, unknown>,
): Promise<void> {
  const limits = await getLimits();
  const followers = await collectCounterparts(
    "followeeUid",
    ownerUid,
    limits.maxFeedFanout,
  );
  for (const chunk of chunkWrites(followers)) {
    const batch = db.batch();
    chunk.forEach((followerUid) => {
      batch.set(db.doc(feedDocumentPath(followerUid, postId)), payload, { merge: true });
    });
    await batch.commit();
  }
  logger.info(`shared ${postId} to ${followers.length} followers`);
}

/** 删除自己的动态，并清理所有关注者 feed 中的副本。 */
export async function removePublishedPost(uid: string, postId: string): Promise<boolean> {
  const postRef = db.doc(postDocumentPath(uid, postId));
  const snapshot = await postRef.get();
  if (!snapshot.exists) return false;
  await postRef.delete();
  const limits = await getLimits();
  const followers = await collectCounterparts("followeeUid", uid, limits.maxFeedFanout);
  for (const chunk of chunkWrites(followers)) {
    const batch = db.batch();
    chunk.forEach((followerUid) => {
      batch.delete(db.doc(feedDocumentPath(followerUid, postId)));
    });
    await batch.commit();
  }
  await db.doc(profilePath(uid)).set(
    { postsCount: FieldValue.increment(-1), updatedAt: FieldValue.serverTimestamp() },
    { merge: true },
  );
  return true;
}

/** 删除账号时清理全部社交数据；失败由调用方按可重试处理。 */
export async function purgeSocialForAccount(uid: string): Promise<{
  deletedPosts: number;
  deletedFollows: number;
}> {
  let deletedPosts = 0;
  while (true) {
    const page = await db.collection(`users/${uid}/posts`).limit(100).get();
    if (page.empty) break;
    for (const document of page.docs) {
      if (await removePublishedPost(uid, document.id)) deletedPosts += 1;
    }
  }

  let deletedFollows = 0;
  deletedFollows += await deleteFollowsWhere("followerUid", uid, "followeeUid", "followersCount");
  deletedFollows += await deleteFollowsWhere("followeeUid", uid, "followerUid", "followingCount");

  // 自己的 feed 与账号名保留记录一并清除。
  await deleteCollection(`users/${uid}/feed`);
  const profileSnapshot = await db.doc(profilePath(uid)).get();
  const profile = readSocialProfile(uid, profileSnapshot.data());
  if (profile.handleLower) {
    await db.doc(handleDocumentPath(profile.handleLower)).delete().catch(() => undefined);
  }
  await db.doc(profilePath(uid)).delete().catch(() => undefined);

  return { deletedPosts, deletedFollows };
}

async function deleteFollowsWhere(
  field: "followerUid" | "followeeUid",
  uid: string,
  counterpartField: "followerUid" | "followeeUid",
  counter: "followersCount" | "followingCount",
): Promise<number> {
  let deleted = 0;
  while (true) {
    const page = await db.collection("follows").where(field, "==", uid).limit(200).get();
    if (page.empty) break;
    const batch = db.batch();
    for (const document of page.docs) {
      const data = document.data();
      const counterpartUid = String(data[counterpartField] ?? "");
      batch.delete(document.ref);
      if (counterpartUid) {
        batch.set(
          db.doc(profilePath(counterpartUid)),
          { [counter]: FieldValue.increment(-1), updatedAt: FieldValue.serverTimestamp() },
          { merge: true },
        );
      }
      deleted += 1;
    }
    await batch.commit();
  }
  return deleted;
}

async function deleteCollection(path: string): Promise<void> {
  while (true) {
    const page = await db.collection(path).limit(400).get();
    if (page.empty) break;
    const batch = db.batch();
    page.docs.forEach((document) => batch.delete(document.ref));
    await batch.commit();
  }
}

/**
 * 分页收集关注关系中的对端 uid，最多 [limit] 个。
 * 读写分离后可按批提交，避免逐个 await 让 fan-out 超时。
 */
async function collectCounterparts(
  field: "followerUid" | "followeeUid",
  uid: string,
  limit: number,
): Promise<string[]> {
  const counterparts: string[] = [];
  let cursor: string | null = null;
  while (counterparts.length < limit) {
    const size = Math.min(FOLLOW_PAGE_SIZE, limit - counterparts.length);
    let query = db.collection("follows")
      .where(field, "==", uid)
      .orderBy(FieldPath.documentId())
      .limit(size);
    if (cursor) query = query.startAfter(cursor);
    const page = await query.get();
    if (page.empty) break;
    for (const document of page.docs) {
      const value = field === "followeeUid"
        ? document.data().followerUid
        : document.data().followeeUid;
      if (typeof value === "string" && value) counterparts.push(value);
    }
    if (page.docs.length < size) break;
    cursor = page.docs[page.docs.length - 1]?.id ?? null;
    if (!cursor) break;
  }
  return counterparts;
}

/** 供测试与批量场景使用：按批次写 feed 副本。 */
export function chunkWrites<T>(items: T[], size = WRITE_BATCH_SIZE): T[][] {
  const chunks: T[][] = [];
  for (let index = 0; index < items.length; index += size) {
    chunks.push(items.slice(index, index + size));
  }
  return chunks;
}
