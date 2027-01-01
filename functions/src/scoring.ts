import { getFirestore } from "firebase-admin/firestore";
import { logger } from "firebase-functions";

interface PickEntry {
  pickedTeam?: string;
}

interface ResultEntry {
  isCorrect?: boolean;
  scoredAt?: number;
  winnerTeamAbbr?: string;
}

/**
 * Puntúa los picks de un grupo para [weekId] dados los ganadores ya calculados.
 *
 * El resultado (isCorrect/scoredAt/winnerTeamAbbr) se escribe en
 * weeks/{weekId}/results/{userId} — NUNCA en el doc de picks del usuario.
 * picks/{userId} solo contiene pickedTeam y es escribible por el dueño; si el
 * resultado viviera ahí, un cliente podría auto-marcarse isCorrect:true con
 * una llamada directa al SDK. results/{userId} tiene allow write: if false
 * en las reglas — solo Admin SDK (esta función) puede tocarlo.
 *
 * Idempotente: los picks ya presentes en el doc de resultados se ignoran.
 * Retorna el número de picks recién puntuados.
 */
export async function scoreGroupForWeek(
  groupId: string,
  weekId: string,
  memberIds: string[],
  winners: Map<string, string | null>
): Promise<number> {
  const db = getFirestore();
  const batch = db.batch();
  const nowMs = Date.now();
  let scored = 0;

  // Apps anteriores guardan los picks de postemporada sin el prefijo "post-".
  const legacyWeekId = weekId.replace("-post-week-", "-week-");
  const weekIds = legacyWeekId === weekId ? [weekId] : [weekId, legacyWeekId];

  for (const userId of memberIds) {
    // gameId -> acierto. Si un juego está en ambos documentos gana el de weekId.
    const correctByGame = new Map<string, boolean>();
    let newlyScored = 0;

    for (const id of weekIds) {
      const weekRef = db
        .collection("groups").doc(groupId)
        .collection("weeks").doc(id);
      const picksRef = weekRef.collection("picks").doc(userId);
      const resultsRef = weekRef.collection("results").doc(userId);

      const [picksSnap, resultsSnap] = await Promise.all([picksRef.get(), resultsRef.get()]);
      if (!picksSnap.exists) continue;

      const picks = (picksSnap.data() ?? {}) as Record<string, PickEntry>;
      const existingResults = (resultsSnap.data() ?? {}) as Record<string, ResultEntry>;
      const resultUpdate: Record<string, ResultEntry> = {};

      for (const [gameId, pick] of Object.entries(picks)) {
        // Ignora juegos de otra semana (el id viejo se reutiliza en septiembre).
        if (!winners.has(gameId)) continue;

        const existing = existingResults[gameId];
        let correct = existing?.isCorrect === true;
        if (existing === undefined) {
          const winner = winners.get(gameId) ?? null;
          correct = winner !== null && pick.pickedTeam === winner;
          resultUpdate[gameId] = {
            isCorrect: correct,
            scoredAt: nowMs,
            winnerTeamAbbr: winner ?? "",
          };
          newlyScored++;
        }
        if (!correctByGame.has(gameId)) correctByGame.set(gameId, correct);
      }

      if (Object.keys(resultUpdate).length > 0) {
        batch.set(resultsRef, resultUpdate, { merge: true });
      }
    }

    if (newlyScored === 0) continue;
    scored += newlyScored;
    const totalWeekCorrect = [...correctByGame.values()].filter(Boolean).length;

    const standingsRef = db
      .collection("standings").doc(groupId)
      .collection("members").doc(userId);

    const standingsSnap = await standingsRef.get();
    const existingBreakdown = (standingsSnap.data()?.weeklyBreakdown ?? {}) as Record<string, number>;
    const newBreakdown = { ...existingBreakdown, [weekId]: totalWeekCorrect };
    const totalPoints = Object.values(newBreakdown).reduce((sum, v) => sum + (v ?? 0), 0);

    batch.set(standingsRef, {
      totalPoints,
      weeklyBreakdown: newBreakdown,
    });
  }

  if (scored > 0) {
    await batch.commit();
    logger.info(`Puntuados ${scored} picks — grupo=${groupId} semana=${weekId}`);
  }
  return scored;
}
