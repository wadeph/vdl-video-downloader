import { HttpsError } from "firebase-functions/v2/https";
import type { CallableData } from "./errors";

const VIDEO_ID_PATTERN = /^[a-f0-9]{32}$/;
const SHA256_PATTERN = /^[a-f0-9]{64}$/;
const CONTROL_CHARS = /[\u0000-\u001f\u007f]/g;
const INVALID_FILE_CHARS = /[\\/:*?"<>|]/g;

export const MEDIA_CONTENT_TYPES: Record<string, string> = {
  mp4: "video/mp4",
  mkv: "video/x-matroska",
  webm: "video/webm",
  mov: "video/quicktime",
  m4v: "video/x-m4v",
  avi: "video/x-msvideo",
  flv: "video/x-flv",
  ts: "video/mp2t",
};

export interface UploadInput {
  videoId: string;
  sha256: string;
  fileName: string;
  extension: string;
  contentType: string;
  title: string;
  creator: string;
  platform: string;
  durationSeconds: number;
  likeCount: number;
  webpageUrl: string;
  sourceId: string;
  sizeBytes: number;
  downloadedAt: number;
}

export interface FeedCursor {
  sharedAt: number;
  postId: string;
}

export interface LibraryCursor {
  downloadedAt: number;
  videoId: string;
}

export function normalizeFeedCursor(data: CallableData): FeedCursor | null {
  const raw = data.cursor;
  if (raw === undefined || raw === null) return null;
  if (typeof raw !== "object" || Array.isArray(raw)) {
    throw new HttpsError("invalid-argument", "动态分页参数格式不正确。");
  }
  const cursor = raw as CallableData;
  return {
    sharedAt: requiredInteger(cursor, "sharedAt", 946684800000, Number.MAX_SAFE_INTEGER),
    postId: normalizeVideoId(cursor, "postId"),
  };
}

export function normalizeLibraryCursor(data: CallableData): LibraryCursor | null {
  const raw = data.cursor;
  if (raw === undefined || raw === null) return null;
  if (typeof raw !== "object" || Array.isArray(raw)) {
    throw new HttpsError("invalid-argument", "视频库分页参数格式不正确。");
  }
  const cursor = raw as CallableData;
  return {
    downloadedAt: requiredInteger(cursor, "downloadedAt", 946684800000, Number.MAX_SAFE_INTEGER),
    videoId: normalizeVideoId(cursor),
  };
}

export function requiredString(
  data: CallableData,
  field: string,
  maxLength: number,
  minLength = 1,
): string {
  const value = data[field];
  if (typeof value !== "string") {
    throw new HttpsError("invalid-argument", `缺少参数 ${field}。`);
  }
  const trimmed = value.trim();
  if (trimmed.length < minLength || trimmed.length > maxLength) {
    throw new HttpsError("invalid-argument", `参数 ${field} 长度不正确。`);
  }
  return trimmed;
}

export function optionalString(
  data: CallableData,
  field: string,
  maxLength: number,
): string {
  const value = data[field];
  if (value === undefined || value === null) return "";
  if (typeof value !== "string") {
    throw new HttpsError("invalid-argument", `参数 ${field} 格式不正确。`);
  }
  return value.trim().slice(0, maxLength);
}

export function requiredInteger(
  data: CallableData,
  field: string,
  min: number,
  max: number,
): number {
  const value = data[field];
  if (typeof value !== "number" || !Number.isSafeInteger(value)) {
    throw new HttpsError("invalid-argument", `参数 ${field} 必须是安全整数。`);
  }
  if (value < min || value > max) {
    throw new HttpsError("invalid-argument", `参数 ${field} 超出允许范围。`);
  }
  return value;
}

export function optionalInteger(
  data: CallableData,
  field: string,
  min: number,
  max: number,
  fallback: number,
): number {
  if (data[field] === undefined || data[field] === null) return fallback;
  return requiredInteger(data, field, min, max);
}

export function normalizeVideoId(data: CallableData, field = "videoId"): string {
  const value = requiredString(data, field, 64);
  if (!VIDEO_ID_PATTERN.test(value)) {
    throw new HttpsError("invalid-argument", "videoId 必须是 32 位小写十六进制。");
  }
  return value;
}

export function normalizeSha256(data: CallableData, field = "sha256"): string {
  const value = requiredString(data, field, 64);
  if (!SHA256_PATTERN.test(value)) {
    throw new HttpsError("invalid-argument", "sha256 必须是 64 位小写十六进制。");
  }
  return value;
}

export function sanitizeFileName(raw: string): string {
  const base = raw
    .replace(/^.*[\\/]/, "")
    .replace(CONTROL_CHARS, "")
    .replace(INVALID_FILE_CHARS, "_")
    .replace(/\s+/g, " ")
    .trim();
  if (!base) return "video.mp4";
  if (base.length <= 160) return base;
  // Keep the extension when shortening a normal long downloader filename.
  const extension = extensionOf(base);
  const suffix = Object.hasOwn(MEDIA_CONTENT_TYPES, extension) ? `.${extension}` : "";
  return base.slice(0, 160 - suffix.length) + suffix;
}

export function extensionOf(fileName: string): string {
  const extension = fileName.includes(".")
    ? fileName.substring(fileName.lastIndexOf(".") + 1).toLowerCase()
    : "";
  return extension;
}

export function normalizeUpload(data: CallableData, maxFileBytes: number): UploadInput {
  const videoId = normalizeVideoId(data);
  const sha256 = normalizeSha256(data);
  if (sha256.slice(0, 32) !== videoId) {
    throw new HttpsError("invalid-argument", "videoId 与文件哈希不匹配。");
  }

  const sizeBytes = requiredInteger(data, "sizeBytes", 1, maxFileBytes);
  const fileName = sanitizeFileName(requiredString(data, "fileName", 240));
  const extension = extensionOf(fileName);
  if (!Object.hasOwn(MEDIA_CONTENT_TYPES, extension)) {
    throw new HttpsError("invalid-argument", "文件扩展名不是受支持的视频格式。");
  }

  const requestedType = optionalString(data, "contentType", 80).toLowerCase();
  const contentType = MEDIA_CONTENT_TYPES[extension];
  if (requestedType && requestedType !== contentType) {
    throw new HttpsError("invalid-argument", "视频内容类型与文件扩展名不一致。");
  }

  const title = optionalString(data, "title", 200) || fileName.replace(/\.[^.]+$/, "");
  const creator = optionalString(data, "creator", 120);
  const platform = optionalString(data, "platform", 40);
  const durationSeconds = optionalInteger(data, "durationSeconds", 0, 86400, 0);
  const likeCount = optionalInteger(data, "likeCount", 0, Number.MAX_SAFE_INTEGER, 0);
  const webpageUrl = optionalString(data, "webpageUrl", 2048);
  if (webpageUrl && !/^https?:\/\//i.test(webpageUrl)) {
    throw new HttpsError("invalid-argument", "webpageUrl 必须是 http(s) 链接。");
  }
  const sourceId = optionalString(data, "sourceId", 128);
  const now = Date.now();
  const downloadedAt = optionalInteger(
    data,
    "downloadedAt",
    946684800000, // 2000-01-01
    now + 86_400_000,
    now,
  );

  return {
    videoId,
    sha256,
    fileName,
    extension,
    contentType,
    title,
    creator,
    platform,
    durationSeconds,
    likeCount,
    webpageUrl,
    sourceId,
    sizeBytes,
    downloadedAt,
  };
}

export function videoStoragePath(uid: string, input: UploadInput): string {
  return `users/${uid}/videos/${input.videoId}/original.${input.extension}`;
}

export function thumbnailStoragePath(uid: string, videoId: string): string {
  // 路径最后一段必须等于 Firestore 中的 videoId，Storage 规则才能校验预约。
  return `users/${uid}/thumbnails/${videoId}`;
}
