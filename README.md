# Falling Leaves (рабочее название) — Project Zomboid Build 42

Осенний листопад с физикой: листья срываются с деревьев, летят по полю ветра, обтекающему здания, сталкиваются с
окружением и копятся у бордюров, в углах зданий, у заборов и на крышах. Java-мод через ZombieBuddy.

Статус: **Этап 1 (скелет) выполнен**: мод собирается, подписывается, грузится в игре и отвечает на `FallingLeaves_status()` ([docs/PHASE1_TEST.md](docs/PHASE1_TEST.md)). Следующее: пробы рендера (`RECON.md §10` п.1–2), затем Этап 2. Сборка: `.\gradlew.bat test :pz-adapter:deployMod` (только при закрытой игре; пути — `gradle.properties.example`).

- План разработки: [docs/DEVELOPMENT_PLAN.md](docs/DEVELOPMENT_PLAN.md)
- Требования к атласу листьев: [docs/ATLAS_SPEC.md](docs/ATLAS_SPEC.md)
- Разведка движка: [RECON.md](RECON.md)
- Журнал решений: [DECISIONS.md](DECISIONS.md)
- Изменения: [CHANGELOG.md](CHANGELOG.md)
- Рабочие правила: [CLAUDE.md](CLAUDE.md)
