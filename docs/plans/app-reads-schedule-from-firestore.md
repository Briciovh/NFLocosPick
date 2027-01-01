# Fase 5: la app lee el calendario y los marcadores de Firestore

## Problema

La versión 1.14.2 consulta ESPN desde el teléfono y recibe HTTP 403 (Crashlytics: 44 eventos,
7 usuarios en 90 días). Además, cuando falla, cae en silencio a la Semana 1.

## Estado actual (ya desplegado)

- `syncScoreboard` escribe `nflMeta/current` (`season`, `seasonType`, `weekNumber`, `weekDocId`,
  `weekEndsAt`, `lastSuccessAt`) y `nflWeeks/{season}-{preseason|regular|postseason}-{NN}`
  (`weekId`, `season`, `seasonType`, `weekNumber`, `games[]`, `updatedAt`). Ver `functions/src/nflSync.ts`.
- Reglas: lectura para usuarios autenticados, escritura bloqueada.
- `scoreFinishedGames` puntúa cuando un partido pasa a FINAL.
- `weekDocId` es `null` en la semana del Pro Bowl y fuera de temporada.

## Restricciones

- La app vieja y la nueva conviven. La vieja lee y escribe `groups/{gid}/weeks/{weekId}` (solo la
  clave `games`) y guarda picks de postemporada con weekId `{año}-week-NN`.
- Debe salir antes de playoffs.
- Sin cambios en Functions ni en reglas.

## Pasos (cada uno compila y pasa pruebas por sí solo)

### 1. Fuente de datos de Firestore para el calendario
- `data/remote/firebase/FirebaseScheduleDataSource.kt`: Flows sobre `nflMeta/current`,
  `nflWeeks/{id}` y `nflWeeks where season == X`, con mapeo a `Game`.
- Un snapshot "no existe" proveniente de caché no se emite (se escucha con `MetadataChanges.INCLUDE`);
  así, sin conexión, no se confunde "aún no llega" con "no hay datos".
- Pruebas del mapeo (campos nulos, partido mal formado descartado).

### 2. Cambiar repositorio, casos de uso y ViewModels
- `ScheduleRepository`: `observeCurrentWeek(groupId)` y `observeGamesForWeek(seasonType, weekNumber)`.
- Semana actual: `meta.weekDocId`. Si es `null`: primera semana de la temporada, en orden de
  calendario, con algún partido cuyo kickoff sea futuro; si no hay, la última con partidos.
- Si no llega nada en 15 s, o falta `nflMeta`, error explícito. Nunca se cae a la Semana 1.
- Se conserva la escritura de `groups/{gid}/weeks/{weekId}.games` (mismo formato), porque la app
  vieja la usa para el historial. No se hace `await` (sin conexión bloquearía el flujo) y solo se
  escribe con datos del servidor y cuando cambian.
- Se conserva el desplazamiento de kickoff de 24 h en debug, solo para la semana actual.
- `PickViewModel`: la semana visible se observa en vivo; se elimina el auto-refresco de 5 min.
  Un tic por minuto recalcula el bloqueo de partidos. Pull-to-refresh vuelve a suscribirse.
  Si el listener falla habiendo datos, se conservan y se registra `pick_auto_refresh_failed`.
- `PickUiState.Error` muestra un texto de recursos (es / en), nunca el mensaje de la excepción.
- `LeaderboardViewModel` toma el tipo de temporada de la primera emisión de la semana actual.

### 3. Picks y resultados en vivo
- `PickRepository.observeWeekPicks` combina `picks/{uid}` y `results/{uid}` con listeners; así los
  aciertos aparecen cuando la función puntúa, sin recargar.
- En postemporada también lee el weekId viejo (`-week-`); el ID nuevo tiene prioridad.
- Se elimina la actualización optimista manual: el listener de Firestore ya emite la escritura local
  y la revierte si el servidor la rechaza.

### 4. Historial
- Semanas: documentos de `groups/{gid}/weeks` más las de `standings.weeklyBreakdown`.
- Partidos: de `nflWeeks` (con marcador y estado al día); si la semana no está (temporadas
  anteriores), los de `groups/{gid}/weeks`.
- El weekId viejo de postemporada se agrupa con el nuevo según los IDs de partido, sin duplicados.

### 5. Quitar ESPN y Retrofit
- Borrar `data/remote/espn/`, `di/NetworkModule.kt`, sus pruebas, las reglas de ProGuard y las
  dependencias `retrofit`, `retrofit-gson`, `okhttp-logging`, `mockwebserver`.
- `coil-network-okhttp` y los logos (`EspnLogoUrl`) se quedan: son imágenes, no la API.
- `./gradlew dependencies`, `assembleDebug`, `assembleRelease` si hay keystore, y `test`.
- Actualizar `CLAUDE.md` y `.agents/rules/architecture.md`.

## Fuera de alcance

- Retirar `scheduledScoring` (pendiente de comprobar `scoreFinishedGames` con un partido real).
- Publicar la versión en Play.
- Aviso de datos atrasados según `lastSuccessAt`.

## Riesgos

- Si `syncScoreboard` deja de funcionar, la app muestra datos viejos sin avisar.
- Las pruebas instrumentadas corren en CI; localmente no se ejecuta la app (regla 7).

## Revisión del plan (Antigravity, modelo Gemini Neon High)

Se aplica:
- `nflMeta` cambia en cada sincronización: proyectar a `(season, weekDocId)` con
  `distinctUntilChanged` antes de escuchar semanas. Meta sin `season` cuenta como ausente.
- El límite de 15 s aplica solo a la primera emisión.
- La semana expone `weekId` tal como lo guarda el servidor (`nflWeeks.weekId`), sin recalcularlo.
- La consulta por temporada vacía desde caché no se emite. Los documentos de picks y results que
  no existen sí se emiten como vacíos; cada weekId empata sus picks con sus results antes de mezclar.
- Caché de `groups/{gid}/weeks`: llave `(groupId, weekId)`, datos sin el desplazamiento de debug, y
  nunca cuando `weekDocId` es `null`.
- Historial: en postemporada siempre se lee también el weekId viejo; se compara por `weekId`
  guardado e IDs de partido; semanas sin partidos se omiten. La lógica va en una función pura probada.
- `PickViewModel`: sin `weekCache`; cambiar de tab cancela la observación anterior y la semana actual
  no mueve el tab que el usuario eligió.
- `LeaderboardViewModel` espera máximo 3 s la semana actual.
- Quitar también las versiones huérfanas en `libs.versions.toml` y actualizar el modelo de datos en docs.

No se aplica:
- Mostrar marcadores en Historial: la pantalla no los muestra hoy; queda fuera de alcance.

## Revisión de la implementación (incluye el commit de la fase 4)

Corregido: picks mal formados, FINAL sin marcador, tope de 6 h a los reintentos, puntos de
postemporada en Historial, semana vigente atrasada por caché, consulta de temporada solo con
respuesta del servidor y listeners de picks que se recreaban con cada marcador.

Pendiente o descartado:
- `weekId` usa el año del kickoff: las semanas 17 y 18 de enero comparten ID con las de diciembre
  de la temporada siguiente (problema previo, requiere su propio cambio antes de diciembre de 2027).
- Un refresco manual que falla conserva los datos sin avisar.
