import { getFirestore } from "firebase-admin/firestore";
import { MetaDoc, SyncStore, WeekDoc } from "./nflSync";

export function firestoreSyncStore(): SyncStore {
  const db = getFirestore();
  const meta = db.collection("nflMeta").doc("current");
  const week = (id: string) => db.collection("nflWeeks").doc(id);
  return {
    getMeta: async () => (await meta.get()).data() as MetaDoc | undefined,
    mergeMeta: async (patch) => {
      await meta.set(patch, { merge: true });
    },
    getWeek: async (id) => (await week(id).get()).data() as WeekDoc | undefined,
    setWeek: async (id, data) => {
      await week(id).set(data);
    },
  };
}
