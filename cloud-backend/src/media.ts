import { randomUUID } from "node:crypto";
import type { File } from "@google-cloud/storage";
import { bucket, isEmulator, storageBucketName } from "./firebase";

function emulatorHost(): string {
  const raw = process.env.STORAGE_EMULATOR_HOST?.trim() || "127.0.0.1:9199";
  // Firebase CLI 可能注入 http://127.0.0.1:9199；生成 URL 时只保留 host:port。
  return raw.replace(/^https?:\/\//i, "").replace(/\/$/, "");
}

/**
 * Firebase Storage 下载 token 不是短期凭证，只用于本地模拟器。
 * 正式环境的视频与缩略图均使用短期 V4 签名 URL。
 */
export async function ensureDownloadToken(file: File): Promise<string> {
  const [metadata] = await file.getMetadata();
  const tokens = metadata.metadata?.firebaseStorageDownloadTokens;
  if (typeof tokens === "string" && tokens.length > 0) {
    return tokens.split(",")[0];
  }
  const token = randomUUID();
  await file.setMetadata({
    metadata: {
      ...(metadata.metadata ?? {}),
      firebaseStorageDownloadTokens: token,
    },
  });
  return token;
}

export function downloadTokenUrl(path: string, token: string): string {
  const encodedPath = encodeURIComponent(path);
  if (isEmulator) {
    return `http://${emulatorHost()}/v0/b/${storageBucketName}/o/${encodedPath}?alt=media&token=${token}`;
  }
  return `https://firebasestorage.googleapis.com/v0/b/${storageBucketName}/o/${encodedPath}?alt=media&token=${token}`;
}

export async function signedReadUrl(
  path: string,
  ttlMinutes: number,
  generation?: string,
): Promise<string> {
  const file = bucket.file(path, generation ? { generation } : undefined);
  if (isEmulator) {
    const token = await ensureDownloadToken(file);
    return downloadTokenUrl(path, token);
  }
  const [url] = await file.getSignedUrl({
    version: "v4",
    action: "read",
    expires: Date.now() + ttlMinutes * 60_000,
  });
  return url;
}

export async function thumbnailUrlFor(
  path: string,
  ttlMinutes: number,
): Promise<string | null> {
  if (!path) return null;
  const file = bucket.file(path);
  const [metadata] = await file.getMetadata().catch(() => [undefined]);
  if (!metadata) return null;
  // Revoke legacy permanent thumbnail URLs when the object is next accessed.
  if (!isEmulator && metadata.metadata?.firebaseStorageDownloadTokens) {
    await file.setMetadata({
      metadata: { ...metadata.metadata, firebaseStorageDownloadTokens: null },
    });
  }
  return signedReadUrl(path, ttlMinutes);
}

export async function objectExists(path: string): Promise<boolean> {
  const [exists] = await bucket.file(path).exists();
  return exists;
}

export async function deleteObject(path: string | undefined | null): Promise<void> {
  if (!path) return;
  await bucket.file(path).delete({ ignoreNotFound: true });
}

export interface ObjectVersion {
  path: string;
  generation: string;
}

/** Resolve the exact version before deleting; missing objects need no work. */
export async function objectVersion(path: string): Promise<ObjectVersion | null> {
  const [metadata] = await bucket.file(path).getMetadata().catch((error: unknown) => {
    if (Number((error as { code?: unknown }).code) === 404) return [undefined];
    throw error;
  });
  if (!metadata) return null;
  const generation = String(metadata.generation ?? "");
  if (!/^\d+$/.test(generation)) {
    throw new Error("Cloud object generation is missing; refusing an unscoped delete.");
  }
  return { path, generation };
}

/** Never delete a newer upload that happens to reuse the same object path. */
export async function deleteObjectVersion(version: ObjectVersion): Promise<void> {
  // The Firebase Storage emulator ignores DELETE generation preconditions. This
  // check skips already-replaced versions; production's atomic precondition
  // below also protects replacement after this metadata read.
  const current = await objectVersion(version.path);
  if (!current || current.generation !== version.generation) return;
  await bucket.file(version.path, {
    generation: version.generation,
    preconditionOpts: { ifGenerationMatch: version.generation },
  }).delete({ ignoreNotFound: true }).catch((error: unknown) => {
    // A replacement generation is unrelated to this deletion and must survive.
    if (Number((error as { code?: unknown }).code) !== 412) throw error;
  });
}
