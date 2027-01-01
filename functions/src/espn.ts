export type GameStatus = "SCHEDULED" | "IN_PROGRESS" | "FINAL";

// 1=pre-temporada, 2=temporada regular, 3=post-temporada (valores de ESPN season.type).
export type SeasonType = "PRESEASON" | "REGULAR" | "POSTSEASON";

export function toSeasonType(type: number): SeasonType {
  switch (type) {
    case 1:
      return "PRESEASON";
    case 3:
      return "POSTSEASON";
    default:
      return "REGULAR";
  }
}

// Keep in sync with EspnMapper.kt::buildWeekId (Android) — both must produce
// byte-for-byte identical weekIds, since picks are written client-side and
// scored server-side against the same id. Postseason uses "-post-week-" so it
// never collides with regular-season weeks 1..5 of the same calendar year.
export function buildWeekId(year: number, weekNumber: number, seasonType: SeasonType): string {
  const nn = String(weekNumber).padStart(2, "0");
  const prefix = { PRESEASON: "pre-week", REGULAR: "week", POSTSEASON: "post-week" }[seasonType];
  return `${year}-${prefix}-${nn}`;
}

export interface FinishedGame {
  id: string;
  homeTeamAbbr: string;
  awayTeamAbbr: string;
  homeScore: number | null;
  awayScore: number | null;
  status: GameStatus;
}

/**
 * Determina el ganador de cada juego FINAL. null = empate (nadie acierta).
 * Replica la lógica pura de ScoreWeekPicksUseCase.kt.
 */
export function computeWinners(games: FinishedGame[]): Map<string, string | null> {
  const winners = new Map<string, string | null>();
  for (const game of games.filter((g) => g.status === "FINAL")) {
    const { homeScore: home, awayScore: away } = game;
    // Sin marcador no se puntúa: el resultado no se vuelve a calcular.
    if (home == null || away == null) continue;
    const winner =
      home > away ? game.homeTeamAbbr : away > home ? game.awayTeamAbbr : null;
    winners.set(game.id, winner);
  }
  return winners;
}
