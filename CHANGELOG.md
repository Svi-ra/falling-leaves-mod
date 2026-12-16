# CHANGELOG

Формат: по этапам до первого релиза, дальше — по версиям (SemVer).

## [Не выпущено]

### Этап 2 — ветер и препятствия в `leaf-core` (2026-12-16)
- `ObstacleGrid` (высота, проницаемость, тип поверхности по подъячейкам 0.125 м) и `Sdf` — точное знаковое
  расстояние до препятствий (Фельценшвальб), с градиентом для выталкивания листьев из стен.
- `WindField`: «stable fluids» на MAC-сетке 128 × 128 × 0.5 м — адвекция, релаксация к ветру с порывами (`Gusts`),
  vorticity confinement, пористые препятствия, проекция red-black SOR; открытая граница, прокрутка окна целыми
  ячейками, без аллокаций в шаге (D20). `WindSnapshot` — копия для других потоков с переходом к свободному потоку
  по высоте над укрытием.
- Сцены L-дом / проход / заборы (`testFixtures`), PNG поля и CSV метрик в `leaf-demo`, бенчмарк 2.1–2.3 мс на шаг
  (бюджет 3 мс); базовая линия — `docs/SIM_BASELINE.md`.
- Тесты: дивергенция после проекции, непроницаемость стен, штиль, детерминизм по сиду, ноль аллокаций, прокрутка,
  снимок, пороги сценариев, SDF против перебора.

### Этап 1 — скелет проекта (2026-12-16)
- Gradle 9.5 (обёртка), JDK 25 (`--release 25`, `-Xlint:all -Werror`), модули `leaf-core`, `leaf-demo`, `pz-adapter`.
- `pz-adapter`: задачи `assembleMod`, `deployMod`, `deployWorkshop`, `verifyPatches`; подпись `FallingLeaves.jar.zbs`
  ключом FF (D17). Точка входа `Main` — строка версии; Lua-глобалы `FallingLeaves_status()`, `FallingLeaves_verbose(bool)`,
  `FallingLeaves_setEnabled(bool)`; выключатель «первая ошибка → лог → отключение».
- `mod/42/mod.info` (v0.0.1, `require=\ZombieBuddy`, `ZBVersionMin=2.3.4`), строка статуса на мир (D18).
- Тесты: `NoPzImportsTest`, `ConsoleOutputTest`, `VersionTest`. `.claude/workshop.json` без `publishedFileId`.

### Этап 0 — разведка движка (2026-12-16)
- `RECON.md`: точки рендера (покадровый `GenericDrawer` с CPU-глубиной, слой в кэше пола чанка через
  `RenderSnow`), создание FBO, источники препятствий, деревья и осенняя смена спрайтов, шаги, снег, предметы,
  ключ кэша, события чанков, скан конфликтов с 35 Java-модами Workshop.
- `DECISIONS.md`: D9–D16 и открытые вопросы этапа.
- Декомпиляция 42.23 вне репозитория (`D:\ZomboidDecompiler\...\source.42.23`) — эталон ссылок.
- Ссылки RECON сверены с 42.23. Отличия от 42.22: удалён старый рендерер (`PerformanceSettings.fboRenderChunk`),
  `Core.gameSaveWorld` — теперь геттер `gameSaveWorld()`.
