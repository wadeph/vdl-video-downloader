import { getApps, initializeApp } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";
import { getStorage } from "firebase-admin/storage";

/**
 * Firebase Admin SDK 只运行在 Cloud Functions 中。
 * 服务账号 / 管理员凭据永远不会进入 Android 客户端。
 */
const projectId =
  process.env.GCLOUD_PROJECT ??
  process.env.FIREBASE_PROJECT_ID ??
  "demo-vdl";

const bucketName =
  process.env.VDL_STORAGE_BUCKET?.trim() || `${projectId}.appspot.com`;

const app = getApps().length > 0
  ? getApps()[0]
  : initializeApp({
      projectId,
      storageBucket: bucketName,
    });

export const db = getFirestore(app);
export const bucket = getStorage(app).bucket(bucketName);
export const storageBucketName = bucketName;

/** Functions Emulator 下使用下载 token URL，生产环境使用短期签名 URL。 */
export const isEmulator = process.env.FUNCTIONS_EMULATOR === "true";
