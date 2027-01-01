import { initializeApp } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";
import { onSchedule } from "firebase-functions/v2/scheduler";
import { onCall, HttpsError } from "firebase-functions/v2/https";
import { logger } from "firebase-functions";
import { fetchCurrentWeekGames, computeWinners } from "./espn";
import { scoreGroupForWeek } from "./scoring";
import { deleteUserAccount } from "./accountDeletion";
import { deleteGroupCompletely } from "./groupDeletion";
import { removeGroupMember as removeGroupMemberImpl, unblockGroupMember as unblockGroupMemberImpl } from "./groupMembers";
import { seedGlobalStanding } from "./globalGroup";
import { deactivateInactiveUsers, reactivateUser } from "./inactivity";
import { fetchScoreboard, runSync } from "./nflSync";
import { firestoreSyncStore } from "./firestoreSyncStore";

initializeApp();

/**
 * Puntuación automática. Corre cada 30 min, solo domingo/lunes/jueves
 * (días de partido NFL), horario America/New_York.
 *
 * Trae el scoreboard de ESPN UNA sola vez (la semana actual es la misma
 * para todos los grupos) y aplica el scoring a cada grupo existente.
 */
export const scheduledScoring = onSchedule(
  {
    schedule: "*/30 * * * 0,1,4",
    timeZone: "America/New_York",
  },
  async () => {
    const games = await fetchCurrentWeekGames();
    const finalGames = games.filter((g) => g.status === "FINAL");
    if (finalGames.length === 0) {
      logger.info("scheduledScoring: no hay juegos FINAL todavía, nada que hacer");
      return;
    }
    const weekId = games[0].weekId;
    const winners = computeWinners(games);

    const db = getFirestore();
    const groupsSnap = await db.collection("groups").get();

    let totalScored = 0;
    for (const groupDoc of groupsSnap.docs) {
      const memberIds: string[] = groupDoc.data().memberIds ?? [];
      if (memberIds.length === 0) continue;
      try {
        totalScored += await scoreGroupForWeek(groupDoc.id, weekId, memberIds, winners);
      } catch (err) {
        logger.error(`scheduledScoring: fallo puntuando grupo ${groupDoc.id}`, err);
      }
    }
    logger.info(`scheduledScoring: ${totalScored} picks puntuados en total (semana=${weekId})`);
  }
);

/**
 * Disparo manual desde la app ("Puntuar ahora" en la tarjeta de grupo).
 * Requiere estar autenticado y ser miembro del grupo.
 */
export const scoreGroupWeek = onCall<{ groupId?: string }>(async (request) => {
  const uid = request.auth?.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Debes iniciar sesión.");
  }
  const groupId = request.data.groupId;
  if (!groupId) {
    throw new HttpsError("invalid-argument", "Falta groupId.");
  }

  const db = getFirestore();
  const groupSnap = await db.collection("groups").doc(groupId).get();
  if (!groupSnap.exists) {
    throw new HttpsError("not-found", "El grupo no existe.");
  }
  const memberIds: string[] = groupSnap.data()?.memberIds ?? [];
  if (!memberIds.includes(uid)) {
    throw new HttpsError("permission-denied", "No eres miembro de este grupo.");
  }

  const games = await fetchCurrentWeekGames();
  const finalGames = games.filter((g) => g.status === "FINAL");
  if (finalGames.length === 0 || games.length === 0) {
    return { scoredCount: 0 };
  }
  const weekId = games[0].weekId;
  const winners = computeWinners(games);

  const scoredCount = await scoreGroupForWeek(groupId, weekId, memberIds, winners);
  return { scoredCount };
});

/**
 * Elimina por completo un grupo (doc + subcolecciones + standings + foto de Storage).
 * Solo el creador del grupo puede hacerlo; el grupo global nunca se puede eliminar.
 * Toda la limpieza corre con Admin SDK porque el cliente no tiene permiso para borrar
 * subcolecciones ni standings (ver firestore.rules). `deleteGroupCompletely` lanza el
 * HttpsError apropiado (unauthenticated/not-found/permission-denied) según el caso.
 */
export const deleteGroup = onCall<{ groupId?: string }>(async (request) => {
  const uid = request.auth?.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Debes iniciar sesión.");
  }
  const groupId = request.data.groupId;
  if (!groupId) {
    throw new HttpsError("invalid-argument", "Falta groupId.");
  }

  await deleteGroupCompletely(groupId, uid);
  return { success: true };
});

/**
 * Quita a un miembro de un grupo y, opcionalmente, lo bloquea.
 * Solo el creador del grupo puede hacerlo; nunca se permite en el grupo global
 * ni que el creador se quite a sí mismo.
 */
export const removeGroupMember = onCall<{ groupId?: string; targetUid?: string; block?: boolean }>(async (request) => {
  const uid = request.auth?.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Debes iniciar sesión.");
  }
  const { groupId, targetUid } = request.data;
  if (!groupId || !targetUid) {
    throw new HttpsError("invalid-argument", "Faltan datos.");
  }

  await removeGroupMemberImpl(groupId, uid, targetUid, request.data.block === true);
  return { success: true };
});

/**
 * Desbloquea a un usuario previamente bloqueado de un grupo.
 * Solo quita a targetUid de blockedIds.
 */
export const unblockGroupMember = onCall<{ groupId?: string; targetUid?: string }>(async (request) => {
  const uid = request.auth?.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Debes iniciar sesión.");
  }
  const { groupId, targetUid } = request.data;
  if (!groupId || !targetUid) {
    throw new HttpsError("invalid-argument", "Faltan datos.");
  }

  await unblockGroupMemberImpl(groupId, uid, targetUid);
  return { success: true };
});

/**
 * Eliminación de cuenta (requisito de Google Play). Solo opera sobre el
 * propio usuario autenticado — nunca recibe un uid por parámetro, para que
 * nadie pueda pedir la eliminación de otra cuenta.
 */
export const deleteAccount = onCall(async (request) => {
  const uid = request.auth?.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Debes iniciar sesión.");
  }

  await deleteUserAccount(uid);
  return { success: true };
});

/**
 * Siembra el standing en 0 puntos del usuario autenticado en el grupo global
 * (PR-17). El cliente la llama justo después de auto-unirse a memberIds del
 * grupo global en su primer sign-in — necesaria porque standings tiene
 * `allow write: if false` para clientes.
 */
export const ensureGlobalStanding = onCall(async (request) => {
  const uid = request.auth?.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Debes iniciar sesión.");
  }

  await seedGlobalStanding(uid);
  return { success: true };
});

/**
 * Deshabilita cuentas inactivas por más de un año y oculta (no borra) sus
 * standings (PR-20). Corre una vez al día — a diferencia de scheduledScoring,
 * la inactividad no tiene "días de partido", así que no se restringe por día
 * de la semana.
 */
export const scheduledInactivityCheck = onSchedule(
  { schedule: "0 6 * * *", timeZone: "America/New_York" },
  async () => {
    const count = await deactivateInactiveUsers();
    logger.info(`scheduledInactivityCheck: ${count} cuentas deshabilitadas`);
  }
);

/**
 * Reactiva la cuenta del usuario autenticado si fue deshabilitada por
 * inactividad: pone isActive=true y restaura (des-oculta) sus standings
 * archivados en todos sus grupos, con su historial intacto (fix hallazgo #5,
 * sept 2026 — ver docs/plans/global-default-group.md). isActive/disabledAt
 * están bloqueados para escritura de cliente en firestore.rules, así que solo
 * esta función (Admin SDK) puede revertirlos. El cliente la llama en cada
 * login mientras isActive siga false (ver UserRepositoryImpl.kt) — no-op si
 * la cuenta ya está activa.
 */
export const reactivateAccount = onCall(async (request) => {
  const uid = request.auth?.uid;
  if (!uid) {
    throw new HttpsError("unauthenticated", "Debes iniciar sesión.");
  }

  await reactivateUser(uid);
  return { success: true };
});

/**
 * Copia el calendario y los marcadores de ESPN a Firestore. Corre cada 2 minutos,
 * pero solo consulta ESPN cuando hay algo pendiente (ver nflSync.ts).
 */
export const syncScoreboard = onSchedule(
  { schedule: "every 2 minutes", timeoutSeconds: 120, maxInstances: 1 },
  async () => {
    const result = await runSync(firestoreSyncStore(), fetchScoreboard, Date.now());
    if (result !== "idle") logger.info(`syncScoreboard: ${result}`);
  }
);
