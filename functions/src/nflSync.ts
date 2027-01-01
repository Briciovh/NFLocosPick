import { buildWeekId, toSeasonType, GameStatus, SeasonType } from "./espn";

const SCOREBOARD_URL = "https://site.api.espn.com/apis/site/v2/sports/football/nfl/scoreboard";

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
// Mínimo entre consultas con partidos en curso. El margen de 30 s evita que el
// desfase del programador recorra la consulta a la corrida siguiente (12 min).
const LIVE_REFRESH_MS = 10 * MINUTE - 30_000;
const POSTPONED_RETRY_MS = HOUR;
const CALENDAR_REFRESH_MS = 24 * HOUR;
const ERROR_BACKOFF_MS = LIVE_REFRESH_MS;
const STALE_ALERT_MS = 26 * HOUR;

/** Mismos campos que el modelo Game de Android. */
export interface SyncedGame {
  id: string;
  weekId: string;
  seasonType: SeasonType;
  weekNumber: number;
  homeTeam: string;
  awayTeam: string;
  homeTeamAbbr: string;
  awayTeamAbbr: string;
  homeTeamRecord: string | null;
  awayTeamRecord: string | null;
  kickoffTime: number;
  homeScore: number | null;
  awayScore: number | null;
  status: GameStatus;
  postponed: boolean;
}

export interface WeekDoc {
  weekId: string | null;
  season: number;
  seasonType: SeasonType;
  weekNumber: number;
  games: SyncedGame[];
  updatedAt: number;
}

export interface MetaDoc {
  season?: number;
  seasonType?: SeasonType | null;
  weekNumber?: number | null;
  weekDocId?: string | null;
  weekEndsAt?: number | null;
  lastCalendarSyncAt?: number;
  lastSuccessAt?: number;
  lastErrorAt?: number | null;
  lastError?: string | null;
}

export interface SyncStore {
  getMeta(): Promise<MetaDoc | undefined>;
  mergeMeta(patch: MetaDoc): Promise<void>;
  getWeek(docId: string): Promise<WeekDoc | undefined>;
  setWeek(docId: string, week: WeekDoc): Promise<void>;
}

export type FetchScoreboard = (query: string) => Promise<any>;

export const fetchScoreboard: FetchScoreboard = async (query) => {
  const res = await fetch(`${SCOREBOARD_URL}?${query}`, { signal: AbortSignal.timeout(15_000) });
  if (!res.ok) throw new Error(`ESPN scoreboard request failed: ${res.status}`);
  return res.json();
};

interface CalendarWeek {
  seasonType: number;
  weekNumber: number;
  start: number;
  end: number;
}

export function weekDocId(season: number, seasonType: SeasonType, weekNumber: number): string {
  return `${season}-${seasonType.toLowerCase()}-${String(weekNumber).padStart(2, "0")}`;
}

function parseCalendar(data: any): CalendarWeek[] {
  const weeks: CalendarWeek[] = [];
  for (const group of data?.leagues?.[0]?.calendar ?? []) {
    const seasonType = Number(group.value);
    if (![1, 2, 3].includes(seasonType)) continue;
    for (const entry of group.entries ?? []) {
      const weekNumber = Number(entry.value);
      const start = Date.parse(entry.startDate);
      // endDate llega como "06:59Z": se cubre el minuto completo.
      const end = Date.parse(entry.endDate) + 59_999;
      if (seasonType === 3 && weekNumber === 4) continue; // Pro Bowl
      if (Number.isNaN(weekNumber) || Number.isNaN(start) || Number.isNaN(end)) continue;
      weeks.push({ seasonType, weekNumber, start, end });
    }
  }
  return weeks;
}

function toGame(event: any, seasonType: SeasonType, weekNumber: number): SyncedGame {
  const competition = event.competitions[0];
  const home = competition.competitors.find((c: any) => c.homeAway === "home");
  const away = competition.competitors.find((c: any) => c.homeAway === "away");
  const kickoffTime = Date.parse(event.date);
  if (!home || !away || Number.isNaN(kickoffTime)) throw new Error("malformed event");

  const type = competition.status.type;
  const postponed = type.name === "STATUS_POSTPONED" || type.name === "STATUS_CANCELED";
  let status: GameStatus = "SCHEDULED";
  if (!postponed) {
    if (type.completed || type.state === "post") status = "FINAL";
    else if (type.state === "in") status = "IN_PROGRESS";
  }

  const score = (c: any): number | null => {
    const n = parseInt(c.score, 10);
    return status === "SCHEDULED" || Number.isNaN(n) ? null : n;
  };
  const record = (c: any): string | null =>
    c.records?.find((r: any) => r.name === "overall")?.summary ?? null;

  return {
    id: event.id,
    weekId: buildWeekId(new Date(kickoffTime).getUTCFullYear(), weekNumber, seasonType),
    seasonType,
    weekNumber,
    homeTeam: home.team.displayName,
    awayTeam: away.team.displayName,
    homeTeamAbbr: home.team.abbreviation,
    awayTeamAbbr: away.team.abbreviation,
    homeTeamRecord: record(home),
    awayTeamRecord: record(away),
    kickoffTime,
    homeScore: score(home),
    awayScore: score(away),
    status,
    postponed,
  };
}

async function syncWeek(
  store: SyncStore,
  fetcher: FetchScoreboard,
  season: number,
  seasonTypeRaw: number,
  weekNumber: number,
  now: number,
): Promise<void> {
  const data = await fetcher(`seasontype=${seasonTypeRaw}&week=${weekNumber}`);
  if (!Array.isArray(data?.events)) throw new Error("ESPN response without events");

  const seasonType = toSeasonType(seasonTypeRaw);
  const games: SyncedGame[] = [];
  for (const event of data.events) {
    try {
      games.push(toGame(event, seasonType, weekNumber));
    } catch {
      continue;
    }
  }

  const docId = weekDocId(season, seasonType, weekNumber);
  const previous = await store.getWeek(docId);
  // Nunca se reemplaza un dato bueno por una lista vacía.
  if (games.length === 0 && (previous?.games.length ?? 0) > 0) {
    throw new Error(`ESPN returned no games for ${docId}`);
  }
  await store.setWeek(docId, {
    weekId: games[0]?.weekId ?? null,
    season,
    seasonType,
    weekNumber,
    games,
    updatedAt: now,
  });
}

/** true si algún partido de la semana requiere consultar ESPN ahora. */
export function gamesNeedSync(week: WeekDoc, now: number): boolean {
  const age = now - week.updatedAt;
  return week.games.some((g) => {
    if (g.status === "FINAL" || g.kickoffTime > now) return false;
    if (g.postponed) return age >= POSTPONED_RETRY_MS;
    return age >= LIVE_REFRESH_MS;
  });
}

/** Refresca semana actual y siguiente, y rellena las semanas que falten. */
async function syncCalendar(store: SyncStore, fetcher: FetchScoreboard, now: number): Promise<void> {
  const today = new Date(now).toISOString().slice(0, 10).replace(/-/g, "");
  const data = await fetcher(`dates=${today}`);
  const season: number | undefined = data?.leagues?.[0]?.season?.year;
  const weeks = parseCalendar(data);
  if (!season || weeks.length === 0) throw new Error("ESPN response without calendar");

  const index = weeks.findIndex((w) => now >= w.start && now <= w.end);
  const current = index >= 0 ? weeks[index] : undefined;

  for (let i = 0; i < weeks.length; i++) {
    const w = weeks[i];
    const docId = weekDocId(season, toSeasonType(w.seasonType), w.weekNumber);
    const isNearby = index >= 0 && (i === index || i === index + 1);
    if (isNearby || !(await store.getWeek(docId))) {
      await syncWeek(store, fetcher, season, w.seasonType, w.weekNumber, now);
    }
  }

  const seasonType = current ? toSeasonType(current.seasonType) : null;
  await store.mergeMeta({
    season,
    seasonType,
    weekNumber: current?.weekNumber ?? null,
    weekDocId: current && seasonType ? weekDocId(season, seasonType, current.weekNumber) : null,
    weekEndsAt: current?.end ?? null,
    lastCalendarSyncAt: now,
  });
}

export type SyncResult = "idle" | "calendar" | "week" | "backoff";

export async function runSync(
  store: SyncStore,
  fetcher: FetchScoreboard,
  now: number,
): Promise<SyncResult> {
  const meta = await store.getMeta();
  if (meta?.lastErrorAt && now - meta.lastErrorAt < ERROR_BACKOFF_MS) return "backoff";

  try {
    const calendarDue =
      !meta?.lastCalendarSyncAt ||
      now - meta.lastCalendarSyncAt >= CALENDAR_REFRESH_MS ||
      (meta.weekEndsAt != null && now > meta.weekEndsAt);

    let result: SyncResult = "idle";
    if (calendarDue) {
      await syncCalendar(store, fetcher, now);
      result = "calendar";
    } else if (meta.weekDocId) {
      const week = await store.getWeek(meta.weekDocId);
      if (week && gamesNeedSync(week, now)) {
        const raw = { PRESEASON: 1, REGULAR: 2, POSTSEASON: 3 }[week.seasonType];
        await syncWeek(store, fetcher, week.season, raw, week.weekNumber, now);
        result = "week";
      }
    }
    if (result !== "idle") {
      await store.mergeMeta({ lastSuccessAt: now, lastErrorAt: null, lastError: null });
    }
    return result;
  } catch (err) {
    const message = err instanceof Error ? err.message : String(err);
    await store.mergeMeta({ lastErrorAt: now, lastError: message });
    const stale = meta?.lastSuccessAt != null && now - meta.lastSuccessAt > STALE_ALERT_MS;
    throw new Error(stale ? `Datos de ESPN atrasados. ${message}` : message);
  }
}
