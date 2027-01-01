import { getFirestore } from "firebase-admin/firestore";
import { logger } from "firebase-functions";
import { computeWinners } from "./espn";
import { MetaDoc, WeekDoc } from "./nflSync";
import { scoreGroupForWeek } from "./scoring";

/** true si algún partido pasó a FINAL en esta escritura. */
export function hasNewFinals(before: WeekDoc | undefined, after: WeekDoc | undefined): boolean {
  const alreadyFinal = new Set(before?.games.filter((g) => g.status === "FINAL").map((g) => g.id));
  return after?.games.some((g) => g.status === "FINAL" && !alreadyFinal.has(g.id)) ?? false;
}

// Se lee el documento actual (no el del evento): los eventos pueden llegar en desorden.
async function readFinishedWeek(weekDocId: string) {
  const snap = await getFirestore().collection("nflWeeks").doc(weekDocId).get();
  const week = snap.data() as WeekDoc | undefined;
  if (!week?.weekId) return undefined;
  const winners = computeWinners(week.games);
  return winners.size > 0 ? { weekId: week.weekId, winners } : undefined;
}

/** Lanza si algún grupo falló, para que el trigger reintente. */
export async function scoreWeekForAllGroups(weekDocId: string): Promise<number> {
  const week = await readFinishedWeek(weekDocId);
  if (!week) return 0;

  const groupsSnap = await getFirestore().collection("groups").get();
  let scored = 0;
  let failed = 0;
  for (const groupDoc of groupsSnap.docs) {
    const memberIds: string[] = groupDoc.data().memberIds ?? [];
    if (memberIds.length === 0) continue;
    try {
      scored += await scoreGroupForWeek(groupDoc.id, week.weekId, memberIds, week.winners);
    } catch (err) {
      failed++;
      logger.error(`scoreWeekForAllGroups: fallo puntuando grupo ${groupDoc.id}`, err);
    }
  }
  if (failed > 0) throw new Error(`Fallaron ${failed} grupos en ${weekDocId}`);
  return scored;
}

/** Puntúa un grupo con la semana vigente según nflMeta/current. */
export async function scoreCurrentWeek(groupId: string, memberIds: string[]): Promise<number> {
  const meta = (await getFirestore().collection("nflMeta").doc("current").get()).data() as
    | MetaDoc
    | undefined;
  if (!meta?.weekDocId) return 0;
  const week = await readFinishedWeek(meta.weekDocId);
  if (!week) return 0;
  return scoreGroupForWeek(groupId, week.weekId, memberIds, week.winners);
}
