import { Timestamp } from "firebase-admin/firestore";
import { logger } from "firebase-functions";
import { onSchedule } from "firebase-functions/v2/scheduler";
import { getLimits } from "../config";
import { db } from "../firebase";
import { purgeVideo } from "./deleteVideo";

/**
 * 定期清理超过时限仍未确认完成的预约，释放被占用的配额并删除残留对象。
 * 计划函数需要 Firebase Blaze 计划；也可在控制台手动运行。
 */
export const cleanupStaleUploads = onSchedule(
  { schedule: "every 60 minutes", timeZone: "UTC", timeoutSeconds: 540 },
  async () => {
    const limits = await getLimits();
    const cutoff = Timestamp.fromMillis(
      Date.now() - limits.staleUploadMinutes * 60_000,
    );

    const [stale, deleting] = await Promise.all([
      db.collectionGroup("videos")
        .where("status", "==", "pending_upload")
        .where("updatedAt", "<", cutoff)
        .limit(300)
        .get(),
      // Resume tombstones after a failed request or a process crash.
      db.collectionGroup("videos")
        .where("status", "==", "deleting")
        .where("updatedAt", "<", Timestamp.now())
        .limit(300)
        .get(),
    ]);

    let cleaned = 0;
    for (const document of [...stale.docs, ...deleting.docs]) {
      const ownerUid = document.ref.parent.parent?.id;
      if (!ownerUid) continue;
      try {
        const staleBefore = document.data().status === "pending_upload" ? cutoff : undefined;
        const expectedDeletionId = staleBefore ? undefined : document.data().deletionId;
        if (!staleBefore && (typeof expectedDeletionId !== "string" || !expectedDeletionId)) continue;
        if (await purgeVideo(ownerUid, document.id, staleBefore, expectedDeletionId)) cleaned += 1;
      } catch (error) {
        logger.warn("failed to clean stale upload", {
          uid: ownerUid,
          videoId: document.id,
          error,
        });
      }
    }
    logger.info("stale upload cleanup finished", { cleaned });
  },
);
