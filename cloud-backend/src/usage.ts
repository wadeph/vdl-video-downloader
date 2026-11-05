export interface Usage {
  usedBytes: number;
  reservedBytes: number;
}

export function readUsage(raw: unknown): Usage {
  const data = raw && typeof raw === "object"
    ? raw as Record<string, unknown>
    : {};
  const used = Number(data.usedBytes);
  const reserved = Number(data.reservedBytes);
  return {
    usedBytes: Number.isFinite(used) && used > 0 ? Math.floor(used) : 0,
    reservedBytes: Number.isFinite(reserved) && reserved > 0 ? Math.floor(reserved) : 0,
  };
}

export function usageDocumentPath(uid: string): string {
  return `users/${uid}/meta/usage`;
}

/** Presence is a terminal cloud-write gate until account deletion completes. */
export function accountDeletionPath(uid: string): string {
  return `users/${uid}/meta/accountDeletion`;
}

export function videoDocumentPath(uid: string, videoId: string): string {
  return `users/${uid}/videos/${videoId}`;
}
