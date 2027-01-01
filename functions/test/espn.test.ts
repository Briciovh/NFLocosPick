import {
  buildWeekId,
  computeWinners,
  toSeasonType,
  type FinishedGame,
} from "../src/espn";

/**
 * Pure-logic tests for functions/src/espn.ts — no emulator, no Admin SDK.
 *
 * `buildWeekId` and `toSeasonType` MUST stay byte-for-byte identical to the
 * Android side (app/.../data/remote/espn/EspnMapper.kt, covered by EspnMapperTest):
 * picks are written client-side and scored server-side against the same weekId.
 */

function game(overrides: Partial<FinishedGame> = {}): FinishedGame {
  return {
    id: "g1",
    homeTeamAbbr: "KC",
    awayTeamAbbr: "LV",
    homeScore: 0,
    awayScore: 0,
    status: "FINAL",
    ...overrides,
  };
}

describe("toSeasonType", () => {
  it("maps ESPN season.type codes", () => {
    expect(toSeasonType(1)).toBe("PRESEASON");
    expect(toSeasonType(2)).toBe("REGULAR");
    expect(toSeasonType(3)).toBe("POSTSEASON");
  });

  it("falls back to REGULAR for any other code", () => {
    expect(toSeasonType(0)).toBe("REGULAR");
    expect(toSeasonType(4)).toBe("REGULAR");
    expect(toSeasonType(99)).toBe("REGULAR");
  });
});

describe("buildWeekId (parity with Android EspnMapper.buildWeekId)", () => {
  it("regular season: {year}-week-{NN}", () => {
    expect(buildWeekId(2025, 12, "REGULAR")).toBe("2025-week-12");
  });

  it("pads the week number to two digits", () => {
    expect(buildWeekId(2025, 1, "REGULAR")).toBe("2025-week-01");
    expect(buildWeekId(2025, 9, "REGULAR")).toBe("2025-week-09");
  });

  it("preseason gets the pre- segment", () => {
    expect(buildWeekId(2025, 1, "PRESEASON")).toBe("2025-pre-week-01");
    expect(buildWeekId(2025, 4, "PRESEASON")).toBe("2025-pre-week-04");
  });

  it("postseason: {year}-post-week-{NN}, no collision with regular season", () => {
    expect(buildWeekId(2025, 1, "POSTSEASON")).toBe("2025-post-week-01");
  });
});

describe("computeWinners (parity with ScoreWeekPicksUseCase)", () => {
  it("returns the home team when the home score is higher", () => {
    const winners = computeWinners([game({ id: "h", homeScore: 28, awayScore: 14 })]);
    expect(winners.get("h")).toBe("KC");
  });

  it("returns the away team when the away score is higher", () => {
    const winners = computeWinners([game({ id: "a", homeScore: 10, awayScore: 24 })]);
    expect(winners.get("a")).toBe("LV");
  });

  it("returns null for a tie so nobody is credited", () => {
    const winners = computeWinners([game({ id: "t", homeScore: 17, awayScore: 17 })]);
    expect(winners.has("t")).toBe(true);
    expect(winners.get("t")).toBeNull();
  });

  it("ignores games that are not FINAL", () => {
    const winners = computeWinners([
      game({ id: "final", homeScore: 21, awayScore: 7, status: "FINAL" }),
      game({ id: "live", homeScore: 21, awayScore: 7, status: "IN_PROGRESS" }),
      game({ id: "sched", homeScore: null, awayScore: null, status: "SCHEDULED" }),
    ]);
    expect([...winners.keys()]).toEqual(["final"]);
  });

  it("skips a FINAL game without score instead of guessing a result", () => {
    const winners = computeWinners([game({ id: "n", homeScore: 3, awayScore: null })]);
    expect(winners.has("n")).toBe(false);
  });
});
