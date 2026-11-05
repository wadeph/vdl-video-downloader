import {
  HttpsError,
  type CallableRequest,
  type FunctionsErrorCode,
} from "firebase-functions/v2/https";

export type CallableData = Record<string, unknown>;

/** Firebase ID tokens carry auth_time in seconds (sign-in / reauthentication). */
export const RECENT_AUTH_WINDOW_SECONDS = 5 * 60;

export function hasRecentAuthentication(
  authTime: unknown,
  nowSeconds: number = Math.floor(Date.now() / 1000),
): boolean {
  const seconds = typeof authTime === "number" ? authTime : Number(authTime);
  if (!Number.isFinite(seconds) || seconds <= 0) return false;
  const age = nowSeconds - seconds;
  return age >= 0 && age <= RECENT_AUTH_WINDOW_SECONDS;
}

/**
 * Destructive account cleanup must not rely on a long-lived session alone.
 * The Android client reauthenticates and force-refreshes its ID token.
 */
export function requireRecentAuthentication(request: CallableRequest<unknown>): void {
  if (!hasRecentAuthentication(request.auth?.token?.auth_time)) {
    throw new HttpsError("failed-precondition", "请重新验证身份后再删除云端数据。");
  }
}

export function requireUid(request: CallableRequest<unknown>): string {
  const uid = request.auth?.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "请先登录 VDL 账号。");
  }
  return uid;
}

export function callableData(request: CallableRequest<unknown>): CallableData {
  const data = request.data;
  if (!data || typeof data !== "object" || Array.isArray(data)) {
    throw new HttpsError("invalid-argument", "请求参数格式不正确。");
  }
  return data as CallableData;
}

export function fail(
  code: FunctionsErrorCode,
  message: string,
  details?: unknown,
): never {
  throw new HttpsError(code, message, details);
}
