import { computeWinners } from "../src/espn";
import { gamesNeedSync, runSync, MetaDoc, SyncStore, WeekDoc } from "../src/nflSync";
import scoreboardFixture from "./fixtures/espn_scoreboard.json";

const NOW = Date.parse("2026-12-31T20:00:00Z");
const MIN = 60_000;

function memoryStore() {
  const weeks = new Map<string, WeekDoc>();
  let meta: MetaDoc | undefined;
  const store: SyncStore = {
    getMeta: async () => meta,
    mergeMeta: async (p) => {
      meta = { ...meta, ...p };
    },
    getWeek: async (id) => weeks.get(id),
    setWeek: async (id, w) => {
      weeks.set(id, w);
    },
  };
  return { store, weeks, meta: () => meta };
}

function event(state: string, name: string, kickoff = "2026-12-31T18:00Z") {
  return {
    id: "g1",
    date: kickoff,
    competitions: [
      {
        status: { type: { name, state, completed: state === "post" && name === "STATUS_FINAL" } },
        competitors: ["home", "away"].map((homeAway) => ({
          homeAway,
          score: "0",
          team: { displayName: homeAway, abbreviation: homeAway.toUpperCase() },
        })),
      },
    ],
  };
}

const calendar = {
  leagues: [
    {
      season: { year: 2026 },
      calendar: [
        {
          value: "2",
          entries: [
            { value: "17", startDate: "2026-12-30T08:00Z", endDate: "2027-01-06T07:59Z" },
            { value: "18", startDate: "2027-01-06T08:00Z", endDate: "2027-01-13T07:59Z" },
          ],
        },
      ],
    },
  ],
};

const fetcherWith = (events: unknown[]) =>
  jest.fn(async (q: string) => (q.startsWith("dates=") ? calendar : { events }));

describe("runSync", () => {
  it("first run stores the calendar weeks and the current week", async () => {
    const { store, weeks, meta } = memoryStore();

    expect(await runSync(store, fetcherWith([event("pre", "STATUS_SCHEDULED")]), NOW)).toBe("calendar");

    expect([...weeks.keys()]).toEqual(["2026-regular-17", "2026-regular-18"]);
    expect(meta()?.weekDocId).toBe("2026-regular-17");
    expect(weeks.get("2026-regular-17")?.games[0].homeScore).toBeNull();
  });

  it("keeps the last good data and backs off when ESPN fails", async () => {
    const { store, weeks, meta } = memoryStore();
    await runSync(store, fetcherWith([event("in", "STATUS_IN_PROGRESS")]), NOW);
    const saved = weeks.get("2026-regular-17");
    const failing = jest.fn(async () => {
      throw new Error("ESPN scoreboard request failed: 403");
    });

    await expect(runSync(store, failing, NOW + 10 * MIN)).rejects.toThrow("403");

    expect(weeks.get("2026-regular-17")).toBe(saved);
    expect(meta()?.lastError).toContain("403");
    expect(await runSync(store, failing, NOW + 8 * MIN)).toBe("backoff");
  });

  it("never replaces a week that has games with an empty one", async () => {
    const { store, weeks } = memoryStore();
    await runSync(store, fetcherWith([event("in", "STATUS_IN_PROGRESS")]), NOW);

    await expect(runSync(store, fetcherWith([]), NOW + 10 * MIN)).rejects.toThrow("no games");

    expect(weeks.get("2026-regular-17")?.games).toHaveLength(1);
  });

  it("queries ESPN at most every 10 minutes while games are pending", async () => {
    for (const ev of [event("in", "STATUS_IN_PROGRESS"), event("pre", "STATUS_SCHEDULED")]) {
      const { store, weeks } = memoryStore();
      await runSync(store, fetcherWith([ev]), NOW);
      // Muy pasado el kickoff: antes consultaba en cada corrida.
      const week = weeks.get("2026-regular-17")!;
      week.games[0].kickoffTime = NOW - 4 * 60 * MIN;

      expect(gamesNeedSync(week, NOW + 8 * MIN)).toBe(false);
      expect(gamesNeedSync(week, NOW + 10 * MIN - 1_000)).toBe(true);
    }
  });

  it("does not call ESPN when nothing is pending", async () => {
    const { store } = memoryStore();
    await runSync(store, fetcherWith([event("post", "STATUS_FINAL")]), NOW);
    const fetcher = fetcherWith([]);

    expect(await runSync(store, fetcher, NOW + 10 * MIN)).toBe("idle");
    expect(fetcher).not.toHaveBeenCalled();
  });

  it("stores a postponed game as not played and retries it only hourly", async () => {
    const { store, weeks } = memoryStore();
    await runSync(store, fetcherWith([event("post", "STATUS_POSTPONED")]), NOW);
    const week = weeks.get("2026-regular-17")!;

    expect(week.games[0]).toMatchObject({ status: "SCHEDULED", postponed: true, homeScore: null });
    expect(gamesNeedSync(week, NOW + 30 * MIN)).toBe(false);
    expect(gamesNeedSync(week, NOW + 61 * MIN)).toBe(true);
  });

  it("maps the ESPN payload so computeWinners lines up by gameId, dropping malformed events", async () => {
    const { store, weeks } = memoryStore();
    const events = [...scoreboardFixture.events, { id: "broken", date: "x", competitions: [] }];

    await runSync(store, fetcherWith(events), NOW);

    const games = weeks.get("2026-regular-17")!.games;
    expect(games.map((g) => g.id)).toEqual(["401671876", "401671877"]);
    expect(games[0]).toMatchObject({
      homeTeamAbbr: "KC",
      awayTeamAbbr: "LV",
      homeScore: 28,
      awayScore: 14,
      status: "FINAL",
    });
    expect([...computeWinners(games)]).toEqual([["401671876", "KC"]]);
  });
});
