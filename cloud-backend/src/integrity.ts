import { createHash } from "node:crypto";
import { HttpsError } from "firebase-functions/v2/https";

/** Hash bounded chunks, never buffering a complete video in function memory. */
export async function verifySha256(
  stream: AsyncIterable<Uint8Array>,
  expectedSize: number,
  expectedSha256: string,
): Promise<void> {
  const digest = createHash("sha256");
  let bytes = 0;
  for await (const chunk of stream) {
    bytes += chunk.byteLength;
    if (bytes > expectedSize) {
      throw new HttpsError("failed-precondition", "云端文件大小与记录不一致。");
    }
    digest.update(chunk);
  }
  if (bytes !== expectedSize || digest.digest("hex") !== expectedSha256) {
    throw new HttpsError("failed-precondition", "云端文件内容校验失败，请重新上传。");
  }
}
