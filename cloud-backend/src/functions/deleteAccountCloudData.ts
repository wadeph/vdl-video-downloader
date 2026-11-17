import { FieldValue } from "firebase-admin/firestore";
import { onCall } from "firebase-functions/v2/https";
import { requireRecentAuthentication, requireUid } from "../errors";
import { db } from "../firebase";
import { purgeSocialForAccount } from "../social";
import { accountDeletionPath } from "../usage";
import { purgeVideo } from "./deleteVideo";

/**
 * Terminal, recoverable account cleanup. Establish the cloud-write gate before
 * enumeration so another device cannot add reservations or finish uploads while
 * cleanup runs. Retain the gate across retries and subsequent Auth deletion.
 */
export const deleteAccountCloudData = onCall(
  { timeoutSeconds: 540, memory: "512MiB" },
  async (request) => {
    const uid = requireUid(request);
    // Check before writing the gate: an unreauthenticated caller must not be
    // able to block uploads by establishing a permanent deletion gate.
    requireRecentAuthentication(request);
    const gate = db.doc(accountDeletionPath(uid));
    await db.runTransaction(async (transaction) => {
      const snapshot = await transaction.get(gate);
      if (!snapshot.exists) {
        transaction.set(gate, {
          status: "deleting",
          startedAt: FieldValue.serverTimestamp(),
        });
      }
    });
    const collection = db.collection(`users/${uid}/videos`);
    let deletedVideos = 0;
    while (true) {
      const page = await collection.orderBy("__name__").limit(100).get();
      if (page.empty) break;
      for (const document of page.docs) {
        if (await purgeVideo(uid, document.id)) deletedVideos += 1;
      }
    }
    // Release only each record's quota; never blindly zero shared counters.
    const social = await purgeSocialForAccount(uid);
    return { deletedVideos, ...social };
  },
);
