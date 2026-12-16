# Этап 1 — тест-лист (скелет проекта)

Формат FF: «Делай / Ожидай». Проверка через TestBridge (скилл `pz-game-control`). Тестовый мир проекта (решение автора 2026-12-16) —
`Saves/Apocalypse/2026-12-16_11-03-29`, моды: ZombieBuddy, FloppyFabrics, TFC_BTP_Continued, WindSway, TestBridge,
FallingLeaves.

## Офлайн

| # | Делай | Ожидай |
|---|---|---|
| 1 | `.\gradlew.bat test` | зелёный: `NoPzImportsTest`, `ConsoleOutputTest` (2), `VersionTest` |
| 2 | `.\gradlew.bat :pz-adapter:deployMod` | `~/Zomboid/mods/FallingLeaves/42/media/java/client/FallingLeaves.jar` + `.jar.zbs`, `mod.info`, Lua |
| 3 | `.\gradlew.bat :pz-adapter:verifyPatches` | `[PatchProbe] done`, `no patches in package pzmod.fallingleaves`, без ERROR |

## В игре

| # | Делай | Ожидай |
|---|---|---|
| 4 | Запуск игры, одобрить jar в ZombieBuddy | в `console.txt` ровно одна строка `[FallingLeaves] v0.0.1 loaded (ZombieBuddy 2.3.4, game …, java …)` |
| 5 | Загрузить сейв | одна строка статуса `[FallingLeaves] FallingLeaves 0.0.1 enabled=true failed=false …` (OnGameStart) |
| 6 | `$S lua "return FallingLeaves_status()"` | возвращает строку статуса |
| 7 | `grep "\[FallingLeaves\]" console.txt` | только строки 4–6, без WARN/ERROR |

## Результат

Прогон 2026-12-16, Build 42.23.0, ZombieBuddy 2.3.4, Java 25.0.5.1.

- 1–3: пройдено (тесты зелёные, jar + `.zbs` задеплоены, `verifyPatches` без ошибок).
- 4: пройдено, одна строка `[FallingLeaves] v0.0.1 loaded (ZombieBuddy 2.3.4, game 42.23.0 bda9fe80f6 agents=2, java 25.0.5.1)`.
- 5: пройдено, строка статуса один раз при входе в мир (OnGameStart).
- 6: пройдено и в главном меню, и в мире: `FallingLeaves 0.0.1 enabled=true failed=false verbose=false format=1`.
- 7: пройдено, WARN/ERROR от мода нет.
- Замечание: вызов `MainScreen.continueLatestSave('Apocalypse', 'FL_Stage1_Test')` через TestBridge открыл не копию
  сейва, а новый мир `2026-12-16_11-03-29`. Автор оставил этот мир тестовым для мода. Загружать его через меню
  LOAD (`$S ui`) или `continueLatestSave`, пока он последний сейв.
