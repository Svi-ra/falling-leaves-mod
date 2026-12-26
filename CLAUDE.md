# Falling Leaves: рабочие правила

- План: `docs/DEVELOPMENT_PLAN.md` — работать по этапам, отмечать статус этапа в нём же.
- Эталон практик — `D:\Floppy-Fabrics` (README, RECON, DECISIONS, CLAUDE.md, docs/ZOMBIEBUDDY_SIGNING.md).
  При расхождении — проверять по коду игры (pz MCP) и записывать вывод с файлом и строкой.
- ID мода `FallingLeaves`, пакет `pzmod.fallingleaves`, тег `[FallingLeaves]` — не менять (D1). Отображаемое имя
  пилотное.
- Любой факт о движке — только с доказательством из кода 42.23 (`pz_get_class`, `pz_read_java`, `pz_find_overloads`),
  в `RECON.md`. ZB-патчи: все параметры advice аннотированы, классы патчей — ровно в `pzmod.fallingleaves`.
- Не патчить `FBORenderCell`, если есть альтернатива (FF D107). Каждый хук: try/catch, первая ошибка → лог один
  раз → отключение → ваниль.
- `leaf-core` без импортов PZ и без аллокаций в шаге симуляции.
- После изменений: `.\gradlew.bat test :pz-adapter:deployMod`, никогда при запущенной игре.
- Консоль чистая: только строка версии, строка статуса на мир, `WARN`/`ERROR`; остальное — `debug(...)`.
- Тесты в игре — через TestBridge (скилл `pz-game-control`); тест-листы `docs/PHASE<N>_TEST.md`.
- Правила поведения в тестах:
  - Игрок не должен погибнуть: режим бога (`TB.safe(true)`) — первым действием после загрузки мира (`pzctl.sh start`), проверить
    `isGodMod()`, и не выключать ни во время теста, ни после него. Тест, где нужен уязвимый игрок, — спросить автора.
  - Быстрое или дёрганое разбирать покадрово: пауза `setGameSpeed(0)`, затем шаг на один кадр —
    `UIManager.getSpeedControls():ButtonClicked('StepForward')` (та же кнопка есть в UI у скоростей), после каждого
    шага снимок или `FallingLeaves_stats()`; в конце `setGameSpeed(1)`.
- Решения → `DECISIONS.md`; изменения → `CHANGELOG.md`; заметки для игроков → `docs/WORKSHOP_UPDATE_NOTES.md`.
- Загрузка на Workshop — только по просьбе автора (скилл `steam-workshop`).
