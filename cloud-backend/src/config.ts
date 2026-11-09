import { FieldValue } from "firebase-admin/firestore";
import { db, isEmulator } from "./firebase";

export const LIMITS_PATH = "config/limits";

export interface Limits {
  maxFileBytes: number;
  maxThumbnailBytes: number;
  userQuotaBytes: number;
  playbackUrlTtlMinutes: number;
  staleUploadMinutes: number;
  libraryPageSize: number;
  feedPageSize: number;
  maxFollowing: number;
  maxFeedFanout: number;
}

const DEFAULTS: Limits = {
  maxFileBytes: 500 * 1024 * 1024, // 500 MB
  maxThumbnailBytes: 5 * 1024 * 1024, // 5 MB
  userQuotaBytes: 5 * 1024 * 1024 * 1024, // 5 GB
  playbackUrlTtlMinutes: 60,
  staleUploadMinutes: 24 * 60,
  libraryPageSize: 300,
  feedPageSize: 30,
  maxFollowing: 2000,
  maxFeedFanout: 5000,
};

let cached: Limits | null = null;
let cachedAt = 0;
const CACHE_MS = 60_000;

function toPositiveInt(value: unknown, fallback: number): number {
  const number = typeof value === "number" ? value : Number(value);
  if (!Number.isFinite(number) || number <= 0) return fallback;
  return Math.floor(number);
}

function normalize(raw: Partial<Limits> | undefined): Limits {
  return {
    maxFileBytes: toPositiveInt(raw?.maxFileBytes, DEFAULTS.maxFileBytes),
    maxThumbnailBytes: toPositiveInt(raw?.maxThumbnailBytes, DEFAULTS.maxThumbnailBytes),
    userQuotaBytes: toPositiveInt(raw?.userQuotaBytes, DEFAULTS.userQuotaBytes),
    playbackUrlTtlMinutes: Math.min(
      24 * 60,
      toPositiveInt(raw?.playbackUrlTtlMinutes, DEFAULTS.playbackUrlTtlMinutes),
    ),
    staleUploadMinutes: toPositiveInt(
      raw?.staleUploadMinutes,
      DEFAULTS.staleUploadMinutes,
    ),
    libraryPageSize: Math.min(
      1000,
      toPositiveInt(raw?.libraryPageSize, DEFAULTS.libraryPageSize),
    ),
    feedPageSize: Math.min(
      100,
      toPositiveInt(raw?.feedPageSize, DEFAULTS.feedPageSize),
    ),
    maxFollowing: Math.min(
      20000,
      toPositiveInt(raw?.maxFollowing, DEFAULTS.maxFollowing),
    ),
    maxFeedFanout: Math.min(
      20000,
      toPositiveInt(raw?.maxFeedFanout, DEFAULTS.maxFeedFanout),
    ),
  };
}

/**
 * 上传大小与每用户配额由 Firestore 的 config/limits 管理。
 * 文档不存在时自动写入默认值，Storage 规则也会读取这份文档。
 * 配置变更后最多 60 秒生效（模拟器不缓存，便于测试）。
 */
export async function getLimits(): Promise<Limits> {
  if (!isEmulator && cached && Date.now() - cachedAt < CACHE_MS) {
    return cached;
  }

  const snapshot = await db.doc(LIMITS_PATH).get();
  if (!snapshot.exists) {
    await db.doc(LIMITS_PATH).set(
      {
        ...DEFAULTS,
        updatedAt: FieldValue.serverTimestamp(),
      },
      { merge: true },
    );
    cached = DEFAULTS;
  } else {
    cached = normalize(snapshot.data() as Partial<Limits>);
  }
  cachedAt = Date.now();
  return cached;
}
