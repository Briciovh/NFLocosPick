import { db } from "./setup";
import { hasNewFinals, scoreCurrentWeek, scoreWeekForAllGroups } from "../../src/weekScoring";
import { WeekDoc } from "../../src/nflSync";

const DOC = "2026-regular-17";
const WEEK = "2027-week-17";

function week(...statuses: ("SCHEDULED" | "IN_PROGRESS" | "FINAL")[]) {
  const games = statuses.map((status, i) => ({
    id: `g${i + 1}`,
    status,
    homeTeamAbbr: "KC",
    awayTeamAbbr: "LV",
    homeScore: 21,
    awayScore: 7,
  }));
  return { weekId: WEEK, games } as unknown as WeekDoc;
}

async function seedGroup(groupId: string, uid: string) {
  const group = db.collection("groups").doc(groupId);
  await group.set({ memberIds: [uid] });
  await group.collection("weeks").doc(WEEK).collection("picks").doc(uid)
    .set({ g1: { pickedTeam: "KC" }, g2: { pickedTeam: "KC" } });
}

const points = async (groupId: string, uid: string) =>
  (await db.collection("standings").doc(groupId).collection("members").doc(uid).get()).data()?.totalPoints;

describe("hasNewFinals", () => {
  it("is true only when a game becomes FINAL", () => {
    expect(hasNewFinals(week("IN_PROGRESS"), week("FINAL"))).toBe(true);
    expect(hasNewFinals(undefined, week("FINAL"))).toBe(true);
    expect(hasNewFinals(week("FINAL", "SCHEDULED"), week("FINAL", "IN_PROGRESS"))).toBe(false);
    expect(hasNewFinals(week("FINAL"), undefined)).toBe(false);
  });
});

describe("week scoring from Firestore", () => {
  it("scores only FINAL games for every group", async () => {
    await db.collection("nflWeeks").doc(DOC).set(week("FINAL", "IN_PROGRESS"));
    await seedGroup("a", "u1");
    await seedGroup("b", "u2");

    expect(await scoreWeekForAllGroups(DOC)).toBe(2);
    expect(await points("a", "u1")).toBe(1);
    expect(await points("b", "u2")).toBe(1);
  });

  it("scores one group using the week in nflMeta/current", async () => {
    await db.collection("nflWeeks").doc(DOC).set(week("FINAL", "FINAL"));
    await db.collection("nflMeta").doc("current").set({ weekDocId: DOC });
    await seedGroup("a", "u1");
    await seedGroup("b", "u2");

    expect(await scoreCurrentWeek("a", ["u1"])).toBe(2);
    expect(await points("b", "u2")).toBeUndefined();
  });

  it("does nothing without a current week", async () => {
    await db.collection("nflMeta").doc("current").set({ weekDocId: null });
    await seedGroup("a", "u1");

    expect(await scoreCurrentWeek("a", ["u1"])).toBe(0);
  });
});
