# RECON — Falling Leaves, Этап 0 (разведка движка)

Статус: **разведка по коду завершена (2026-12-16); проверки в игре — в списке §10, выполняются в Этапах 1 и 4.**
Игра: Build **42.23.0**, ревизия `bda9fe80f6` (`C:\Users\user\Zomboid\version.txt`).

Источник кода: декомпиляция `projectzomboid.jar` 42.23 — `D:\ZomboidDecompiler\ZomboidDecompiler\bin\output\source.42.23`
(Fernflower из IntelliJ, не в репозитории). pz MCP пока индексирует декомпиляцию **42.22** (`source`), поэтому
разведка шла по ней, а каждая ссылка ниже сверена с 42.23 (§11). Номера строк — по 42.23 и сдвигаются между сборками.
FF = `D:\Floppy-Fabrics` (эталон практик), его факты — со ссылкой на `FF RECON §N` (проверены там на 42.21).

---

## 1. Покадровый рендер летящих листьев (п.1 плана)

### Как рисуют другие
| Что | Как | Глубина |
|---|---|---|
| Деревья `FBORenderTrees` | `TextureDraw.GenericDrawer`; `IsoTree.render` кладёт дерево в `FBORenderTrees.current` (`IsoTree.java:397`), `FBORenderCell` сбрасывает пачку через `SpriteRenderer.instance.drawGeneric(...)` (`FBORenderCell.java:1459-1489`, `:2848`). В `render()` — свой ортопроектор, `VBORenderer` с `formatPositionColorUv`, по одному прогону на текстуру. | `VBORenderer.setUserDepth(calculateDepth(...))` на прогон; `calculateDepth` = `IsoDepthHelper.getSquareDepthData(...).depthStart - (getDepthValueAt(0,0,0)+1)/2` (`FBORenderTrees.java:177-197`) |
| Погодные частицы `WeatherParticleDrawer` | `GenericDrawer`, буфер квадов, один прогон на текстуру (`WeatherParticleDrawer.java:30`, `:105`), сброс в `endFrame()` | **нет** — экранные координаты, рисуется в маске погоды (`WeatherFxMask.java:747`). Для листьев не годится |
| Трассеры `FBORenderTracerEffects` | `GenericDrawer`, настоящая 3D-геометрия в изо-проекции (`calculateProjectViewXfrm`: ortho ±offscreen/1920, поворот 30° по X и 135° по Y) | `setUserDepthForAllRuns(depthStart(точки) - ...)` + z из 3D-геометрии (`FBORenderTracerEffects.java:272`, `:290`) |

### Как устроена глубина
- Вершинные шейдеры VBORenderer (`media/shaders/vboRenderer_PositionColorUV.vert:17-22` и соседние):
  `clip = (o.z+1)/2 + userDepth`. Значит итоговая глубина = глубина из геометрии + `userDepth` прогона.
- Формула игры (`IsoDepthHelper.java:13-50`, `:68-74`): внутри чанка `calculateDepth = ((8-x mod 8)+(8-y mod 8))/16·CHUNK_DEPTH
  + (2-(z-minLevel))·LEVEL_DEPTH`; между чанками `getChunkDepthData.depthStart` шагает на 8 клеток =
  8/320·0.46187 = 0.011547 — ровно 8·(CHUNK_DEPTH/16). **Глубина линейна по `x+y` и по `z`** (меньше = ближе к
  камере; тест `GL_LEQUAL` = 515), отсчёт — от чанка камеры (`centreX/8`).
- Вывод: листу можно считать точную глубину **на CPU** по той же формуле и класть её в z вершины (своя
  ортопроекция с near/far = ∓1 → `z_ndc = -z`), `userDepth = 0`. Тогда все листья — **один прогон, один draw call**,
  у каждого своя глубина, даже у каждой вершины (наклон пластинки). Без зависимости от наклона 3D-проекции.

### Порядок кадра (`FBORenderCell.performRenderTiles`, `FBORenderCell.java:1002-1122`)
кэш чанков (`renderOneChunk`) → игроки, трупы, **предметы** (`renderItemsInWorld`, `:1045`) → лужи →
движущиеся объекты → вода → анимированные вложения → мухи → **`FBORenderObjectHighlight.getInstance().render(playerIndex)`**
(`:1066`) → по уровням z: прозрачный пол, лужи, брызги дождя, тени, видимость, маркеры, **полупрозрачные объекты (деревья)**
→ туман → контуры.

### Точка внедрения (вывод)
**`FBORenderObjectHighlight.render(int)` `@OnExit`** — раз в кадр на игрока, после всего непрозрачного и предметов,
до полупрозрачного прохода. Листья пишут глубину (с отбросом по альфе), и деревья/срезанные стены, рисуемые позже с
тестом глубины, корректно их заслоняют. Класс не патчит ни один из 35 Java-модов в Workshop (§8). `playerIndex`
приходит аргументом → сплитскрин работает (свой drawer на игрока, как `IsoWeatherFX.drawers[player][state]`).
Наполнение — главный поток; `render()` drawer-а — рендер-поток (FF RECON §7). Отвергнуто: `IsoMarkers.renderIsoMarkers`
(патчит DeadCanvasTrauma), `WorldMarkers.renderGridSquareMarkers` (по уровням — лишнее), всё внутри `FBORenderCell` (FF D107).
- В 42.23 старого рендерера больше нет: флаг `PerformanceSettings.fboRenderChunk` и debug-клавиша переключения,
  которые были в 42.22, удалены, а `IsoChunk.invalidateRenderChunkLevel` его больше не проверяет (`IsoChunk.java:5404`).
  FBO-путь — единственный.

## 2. Лежащий слой в кэше пола чанка (п.2)

- `FBORenderSnow.RenderSnow(IsoChunk, int)` (`FBORenderSnow.java:249`) вызывается из `FBORenderCell.renderOneLevel`
  (`FBORenderCell.java:1390`) **только внутри `if (isDirty && canRender)`** (`:1184`), т.е. только при перерисовке
  кэша уровня чанка. Вокруг: `IndieGL.disableDepthTest()` … `enableDepthTest()`, после пола (`renderFloor`), до крови.
- Список клеток пола — статический `IsoCell.SolidFloor`, заполнен для этого чанка-уровня (`FBORenderCell.java:1327`).
  Снег фильтрует `square.room == null && exterior && solidfloor`, вода — особый случай (`FBORenderSnow.java:270`).
- Координаты при кэшировании (`FBORenderSnow.java:287-305`): `sx = IsoUtils.XToScreen(x mod 8, y mod 8, z, 0) +
  FBORenderChunkManager.instance.getXOffset()`, то же для `y`; затем `-64, -192` (якорь тайла), `-64/-128` для
  `FloorHeightOneThird/TwoThirds`. Без кэширования — минус `IsoCamera.frameState.offX/offY`.
- Свет: `square.getVertLight(0..3, playerIndex)` → цвета вершин (`FBORenderSnow.java:324`).
- **Инвалидация**: `IsoChunk.invalidateRenderChunkLevel(level, FBORenderChunk.DIRTY_REDRAW)` (`IsoChunk.java:5404`,
  все 4 игрока) или `chunk.getRenderLevels(p).invalidateLevel(level, 1024L)` (`FBORenderLevels.java:290`).
  Флаги — `FBORenderChunk.java:35-51` (`DIRTY_BLOOD=1`, `DIRTY_REDRAW=1024` …).
- **Цена**: любой dirty-флаг → полная перерисовка FBO **пары уровней** чанка (`FBORenderChunkManager.beginRenderChunkLevel`,
  `:130`; `NLevels` на 2 уровня, `FBORenderLevels.java:41`). Перерисовка случается и без нас: зум, свет,
  срезы стен, снег (`FBORenderCell.java:310`). Хук должен рисовать быстро.
- Конфликт: `RenderSnow` патчит **VPIsometricLighting** (`Patch_NativeGroundSnow`) → риск затирания (FF D107) →
  `HookWatch` + `retransformClasses`, как в FF.

## 3. Свой FBO/атлас (п.3)

- `DeadBodyAtlas`: атлас создаётся **в главном потоке** при наполнении кадра (`DeadBodyAtlas.java:224`):
  `new Texture(1024, 1024, 16)` (флаг 16 — цель FBO, `TextureID.java:72`; `Atlas`, `DeadBodyAtlas.java:617`), глубина `new Texture(w, h, 512)`,
  `new TextureFBO(tex, depth, false)` — конструктор сам блокирующе выполняется в контексте рендера
  (`TextureFBO.java:74` → `RenderThread.invokeOnRenderContext`, `RenderThread.java:435`).
- Рисование в атлас — в `GenericDrawer.render()` (рендер-поток): `fbo.startDrawing()`, `glViewport`, своя
  ортопроекция через `Core.getInstance().projectionMatrixStack`, `VBORenderer`, `fbo.endDrawing()`, восстановление
  scissor и программы (`DeadBodyAtlas.toBodyAtlas`, `:466`). Задачи ставятся `drawGeneric` из
  `DeadBodyAtlas.render()`, которую `IsoWorld` вызывает **до** `currentCell.render()` (`IsoWorld.java:2951`) — запечённое
  доступно в том же кадре.
- Удаление текстур — `RenderThread.invokeOnRenderContext(() -> glDeleteTextures(...))` (`DeadBodyAtlas.java:667`).
- **Вывод для плана 3.9**: раз хук `RenderSnow` срабатывает только при перекэшировании, **сам FBO чанка и есть
  запекание** — можно рисовать отдельные листья прямо в нём (детерминированные позиции по сиду подъячейки) и не
  заводить свой атлас «ковров». Свой атлас-FBO — запасной путь, если замер покажет дорогую перерисовку чанка.

## 4. Препятствия (п.4)

- Флаги клетки (`IsoFlagType`, полный список в `IsoFlagType.java`): `collideN/W`, `WallN/W/NW/SE`, `WallNTrans/WTrans`,
  `HoppableN/W`, `TallHoppableN/W`, `solid`, `solidtrans`, `solidfloor`, `exterior`, `BlockRain`, `isEave`,
  `openAir`, `FloorHeightOneThird/TwoThirds`, `vegitation`, `water`, `doorN/W`, `windowN/W`.
- Запросы `IsoGridSquare`: `getWall(bool north)`, `getWallSE/NW`, `isWallTo`, `isHoppable(GridSquareEdge)`,
  `getHoppableWall`, `isSolid/isSolidTrans`, `isSolidFloor`, `hasRainBlockingTile()` (`solidfloor || BlockRain`,
  `IsoGridSquare.java:2418`), `haveRoofFull()`.
- **Интерьер**: `isOutside()` = флаг `exterior` (`IsoGridSquare.java:8453`); `isInARoom()` = `room != null` или
  игровая комната игрока (`:9078`). Для листьев: снаружи = `exterior && room == null && !isInARoom()` (как
  `FBORenderSnow.gridSquareIsSnow`, `FBORenderSnow.java:218`).
- **Геометрия тайлов**: `TileGeometryManager.getGeometry(modID, tileset, col, row)`, метры, 1 клетка = 1 м, уровень
  √6 м, координаты от центра клетки — переиспользуем разбор FF (`FF pz-adapter/.../Scenery.java`, проверено на 42.21).
- **Крыши**: спрайты `roofs_01..05_*`, группы `RoofGroup` (`IsoRoofFixer.java:48`, `:429`); на крыши ложится
  снег подменой спрайтов `e_roof_snow_1_*` (`ErosionIceQueen.java:267-299`) — таблица крыш там же. Наклона в данных
  нет → MVP: плоские крыши/`solidfloor` верхнего уровня; скаты — по таблице спрайтов позже.
- **Бордюры**: тайлсет `street_curbs_01` (+ `_blend_*`, `_diag`, `_diag_2`), в `newtiledefinitions.tiles.txt:219457`
  это `FloorOverlay` + `attachedFloor`, **без высоты**; в `tileGeometry.txt` есть только `street_curbs_01_9`
  (`:44325`). Ребро бордюра по индексу спрайта — ручная таблица в `tools/` (риск плана подтверждён).
- **Машины**: `BaseVehicle.getPoly()/getPolyPlusRadius()` (`VehiclePoly`), `getAngleZ()`, `getForwardVector`,
  `getLinearVelocity`, `getCurrentSpeedKmHour`, `getWorldTransform`, `getScript()` (габариты) — каждый кадр.
  Оси физики: x = x мира, **z = y мира**, y — высота (`VehiclePhysicsPacket.java:166`, `BaseVehicle.getSpeed2D`
  `:4420`); скорость — публичное поле `jniLinearVelocity` (`:293`), м/с (км/ч = × 3.6, `VehicleManager.java:237`).

## 5. Деревья и сезон (п.5)

- `NatureTrees.trees` (`NatureTrees.java:16-26`): 11 видов; **вечнозелёные** (3-й аргумент `TreeInit`, сохраняется
  как `evergreen`): American Holly, Canadian Hemlock, Virginia Pine. **Лиственные**: Riverbirch, Cockspur Hawthorn,
  Dogwood, Carolina Silverbell, Yellowwood, Eastern Redbud, Redmaple, American Linden.
- Тайлсеты: `e_<вид>_1`, `e_<вид>JUMBO_1`, `JUMBOXL_1`, `JUMBOXXL_1`; карта индексов (`NatureTrees.java:194`):
  обычные стадии 0–3 — `season·4 + stage`, JUMBO 4/5 — `season·2(+1)`, XL/XXL — `season`; где колонка
  `season` ∈ {0 база(голое/зима), 1 снег, 2 весна, 3 лето, 4 позднее лето, 5 осень}. Ширина текстуры кроны:
  128/384/640/896 px (`FBORenderTrees.java:223-229`).
- **Смена спрайта осенью** (`ErosionCategory.currentSeason`, `ErosionCategory.java:90-120`; осень `split = true`,
  `season1 = 4`, `season2 = 0`, `NatureTrees.java:170-172`): при `D = getSeasonDays()`, `d = getSeasonDay()`,
  `m = magicNum` клетки: `d < (D/2)·m` → ещё летний вид; `(D/2)·m ≤ d < D/2 + (D/2)·m` → **осенняя листва**;
  дальше → **голое**. `m = RandLocation(x,y).rand(x,y,100)/100` (`ErosionMain.java:242`) —
  детерминирован по координатам и хранится в `IsoGridSquare.getErosionData().magicNum`. Пик листопада ставим перед
  оголением конкретного дерева.
- Сезон: `ErosionMain.getInstance().getSeasons()` → `getSeason()` (4 = осень), `getSeasonDay/Days/Progression`.
  `ErosionMain` создаётся на всех сторонах (`IsoWorld.java:2183` → `ErosionGlobals.Boot`), состояние в MP приходит
  `WeatherPacket` (`WeatherPacket.java:31`). Из Lua — событие `OnInitSeasons` (`ErosionMain.java:401`).
- Размер дерева: свойство спрайта `tree` → `IsoTree.size` 1..8, иначе 4 (`IsoTree.java:153`), `getSize()`.

## 6. Предметы, шаги, снег (п.6)

- **Предметы на земле** по умолчанию рисуются **каждый кадр** (`renderItemsInWorld`, `FBORenderCell.java:1045`,
  `:2364`; `ItemsInChunkTexture` — debug-опция, `FBORenderDebugOptions.java:17`) → `IsoWorldInventoryObject.render`
  (через приватный `FBORenderCell.renderWorldInventoryObject`, `:2728`). Поскольку наш покадровый проход идёт позже
  (§1), «накрывающие» листья, нарисованные по клеткам с толстым слоем и мелким предметом, закроют предмет по
  глубине **без хука** (3D-модели предметов тоже рисуются с глубиной). `IsoWorldInventoryObject.render` патчит
  RealWater — не трогаем.
- **Шаги**: `ParameterFootstepMaterial2` (`ParameterFootstepMaterial2.java`): `getMaterial()` private, возвращает
  package-private enum; публичный `calculateCurrentValue()` (`:18`) возвращает `getMaterial().label` (float):
  `None=0 … Leaves=5` (`:56-61`). Ванильные листья — тайлсет `d_floorleaves_1` (`:38`). Хук проще на
  **`calculateCurrentValue()` `@OnExit`**: если вернулось `0` и наш слой толще порога → `5.0f`. Класс никто не патчит.
- **Снег на клетке**: `FBORenderSnow.getInstance().gridSquareIsSnow(x, y, z)` (public, `FBORenderSnow.java:218`);
  глобально — `IsoWorld.instance.currentCell.getSnowTarget() > 0`, опция `SandboxOptions.enableSnowOnGround`
  (`FBORenderCell.java:310`).

## 7. Кэш на диске и события чанков (п.7)

- Корень: `ZomboidFileSystem.instance.getCacheDir()` = `~/Zomboid` (`ZomboidFileSystem.java:222`).
  Сейв: `getCurrentSaveDir()` = `Saves/<GameMode>/<Core.gameSaveWorld()>` (`:164`).
- **Ключ мира**: `Core.getInstance().getGameMode()` + `Core.gameSaveWorld()`. В 42.23 это приватное поле с геттером
  `Core.gameSaveWorld()` (`Core.java:1541`); в 42.22 было публичное поле `Core.gameSaveWorld`. В MP значение
  `ip + "_" + port + "_" + encrypt(user)` (`GameClient.java:1649`), в коопе — `CoopMaster.getPlayerSaveFolder` (`:1655`). Один формат на SP и MP → `~/Zomboid/FallingLeaves/<GameMode>/<gameSaveWorld()>/`.
- **Загрузка чанка**: `IsoChunk.doLoadGridsquare()` (`IsoChunk.java:3671`) → в конце Lua-событие `LoadChunk`
  (`:3943`). **Выгрузка**: `IsoChunk.removeFromWorld()` (`:3136`). Оба метода патчат DeadCanvasTrauma
  (`doLoadGridsquare`, `loadInWorldStreamerThread`, `removeFromWorld`, `addBloodSplat`) и RealLimbs
  (`removeFromWorld`); `IsoChunk` патчат ещё RealWater и VPIsometric3D → **`IsoChunk` не патчим**: раз в кадр
  сравниваем сетку `IsoChunkMap` (видимые чанки, по идентичности объекта и `wx/wy`) со своей таблицей — новые грузим,
  пропавшие пишем на диск. Ноль хуков.

## 8. Совместимость (п.8)

Скан 35 Java-модов из Workshop (`.../workshop/content/108600`, `@Patch(className, methodName)` из пула констант):

| Наш кандидат | Кто ещё патчит | Решение |
|---|---|---|
| `FBORenderObjectHighlight.render` | никто (WindSway, Re:Vision только вызывают `getInstance()`) | основной хук частиц |
| `FBORenderSnow.RenderSnow` | VPIsometricLighting | хук + `HookWatch`/retransform (FF D107) |
| `ParameterFootstepMaterial2.calculateCurrentValue` | никто | хук |
| `IsoChunk.*` | DeadCanvasTrauma, RealLimbs, RealWater, VPIsometric3D | не патчим, опрос (§7) |
| `IsoWorldInventoryObject.render` | RealWater | не патчим, накрытие (§6) |
| `IsoMarkers.renderIsoMarkers` | DeadCanvasTrauma | не используем |
| `FBORenderCell.*` | WindSway, FF и др. | не патчим (D6, FF D107) |

- **FF** патчит `Texture.render` (2 перегрузки), `IsoSprite.performRenderFrame/startTileDepthShader`,
  `FBORenderCell.calculateObjectRenderLayer`, `IsoObject` (вложенные спрайты, `getSpriteModel`), `IsoDoor`, `IsoWindow`,
  `ClothingItem.getModel`, `UIManager.render`, `AnimatedModelInstanceRenderData`, классы WindSway — пересечений нет.
  Свои листья мы рисуем не через `Texture.render`, так что тканевый хук FF их не трогает.
- **WindSway** (`windsway.jar` 42.20): патчит `FBORenderCell`, `FBORenderTrees`, `ObjectRenderEffects`,
  `ClimateManager.getWindTickFinal` (FF D107–D109) — пересечений нет; `getWindTickFinal` не используем.
- **Re:Vision** (`ReVision-agent.jar`, свой javaagent, не ZB): с нашими классами только вызовы.
- **PZ_Optimization** сейчас **не установлен** (в папке игры только `ProjectZomboid64.json.pzopt-backup`); он
  подменяет ~498 классов игры (скилл `pz-optimization-maintenance`). Проверить в Этапе 9: есть ли среди них
  `FBORenderObjectHighlight`, `FBORenderSnow`, `ParameterFootstepMaterial2` и совпадают ли сигнатуры (`verifyPatches`
  с classpath PZopt).

## 9. Прочее

- Ветер: `ClimateManager.getWindspeedKph()`, `getWindAngleDegrees()`, `getWindIntensity()`, вектор мира
  `(sin θ, cos θ)` — FF RECON §6 (проверено FF в игре). Время: `GameTime.getRealworldSecondsSinceLastUpdate()`,
  пауза `GameTime.isGamePaused()` — FF RECON §6.
- ZombieBuddy: поиск патчей — ровно в пакете мода; все параметры advice аннотировать; `patches_jar` с
  относительным путём — FF RECON §8b.

## 10. Проверить в игре (через TestBridge, тест-листы этапов)

1. Этап 1: drawer на `FBORenderObjectHighlight.render` — квадрат с CPU-глубиной за деревом/стеной заслоняется,
   перед ними — нет; сплитскрин не нужен для проверки, но `playerIndex` логируется.
2. Этап 1: `@OnExit RenderSnow` вызывается при перекэшировании (счётчик), `invalidateRenderChunkLevel(z, 1024)`
   перерисовывает чанк; замер мс на перерисовку с 2000 квадов на чанк.
3. Этап 4: смена спрайта дерева осенью по формуле §5 против наблюдения (`forceSeason`).
4. Этап 4: опрос `IsoChunkMap` ловит загрузку/выгрузку без пропусков при беге и телепорте.
5. Этап 8: шаги по нашему слою дают звук листьев (`calculateCurrentValue` → 5). **Проверено 2026-12-16** (D33):
   параметр игрока 5 на клетке с 90 листьями, 0 на голой; при ходьбе хук срабатывает.
6. Этап 9: с VPIsometricLighting — хук `RenderSnow` жив (HookWatch); с PZ_Optimization — `verifyPatches`.

## 11. Сверка с 42.23

Все ссылки на код игры выше сверены с декомпиляцией 42.23 (2026-12-16) — по опорной строке, не по номеру. Смысл
фактов совпал с 42.22 (порядок проходов, `RenderSnow` внутри `isDirty`, формула глубины, деревья и сезоны, шаги,
события чанков). Два отличия 42.23 от 42.22: удалён старый рендерер вместе с флагом `PerformanceSettings.fboRenderChunk`
(§1), а `Core.gameSaveWorld` стал приватным полем с геттером `gameSaveWorld()` (§7). Номера строк Fernflower и
Vineflower (которым сделана 42.22 в pz MCP) не совпадают даже для одинакового кода.

## 12. Факты Этапа 4 (проверено в игре 2026-12-16)

- **Кадр без хуков**: `GameWindow.logic()` раз за кадр (`GameWindow.java:685`) → `LineDrawer.clear()` (`:333`) →
  `states.update()` → `OnTickEvenPaused` (`IngameState.java:1363`; при пропуске апдейта — `GameWindow.java:365`) →
  рендер, где `IsoWorld.renderInternal` безусловно вызывает `LineDrawer.render()` (`IsoWorld.java:2978`, без теста
  глубины). Линии из `OnTickEvenPaused` видны в том же кадре, и на паузе (D23).
- **Бордюр — вложенный спрайт пола**, а не объект клетки: `IsoObject.getAttachedAnimSprite()` (`IsoObject.java:1802`)
  пола содержит `street_curbs_01_N` (Мулдро, 10599, 10299). Рёбра по индексу — `Curbs.java` (по спрайтам
  `Tiles2x.floor.pack`). `street_curbs_01_blend_*` — маски грунта. Покрашенные бордюры `street_trafficlines_curb_*` —
  разметка, не бордюр.
- Заборы в определениях тайлов: `HoppableN/W` + `Material` (`MetalBars` 355 тайлов, `Wood` 180, `MetalWire` 150 —
  рабица) (`newtiledefinitions.tiles.txt`).
- Асфальт: полы `blends_street_01*` (как `ParameterVehicleRoadMaterial`) и `floors_exterior_street_01*` (в игре).
- `VehiclePoly` (`zombie.pathfind`) — публичные `x1..y4, z`; `BaseVehicle.getCurrentSpeedKmHour()` (`:4427`).
- `ErosionData.Square.init`/`magicNum` — публичные поля (`ErosionData.java:18`, `:27`); `magicNum` задаётся
  в `ErosionMain.initGridSquare` (`ErosionMain.java:243`).
- §10 п.4: чанки не опрашиваются через `IsoChunkMap` — окно проверяет клетки `IsoCell.getGridSquare(x, y, 0)`
  (`IsoCell.java:1612`) по чанку за кадр; незагруженный чанк (все клетки `null`) пересканируется, пока не появится.
  Пропусков при беге и телепорте на 4–5 км не замечено.

## 13. Факты Этапа 6 (по коду 42.23)

- **Порядок вершинного света клетки**: `getVertLight(0)` = угол (x, y), `1` = (x+1, y), `2` = (x+1, y+1), `3` = (x, y+1);
  4–7 — те же углы уровнем выше. Доказательство: северная стена берёт 0 и 1, западная — 0 и 3
  (`IsoGridSquare.DoCutawayShader`, ветки `dir == N` `:1305` → `:1372`, `dir == W` `:1435` → `:1504`).
- **Своё FBO посреди прохода мира**: `TextureFBO.startDrawing` кладёт текущий `lastID` в стек и биндит своё,
  `endDrawing` возвращает предыдущее (`TextureFBO.java:367`, `:340`); вьюпорт — `glPushAttrib(GL_VIEWPORT_BIT)`
  (`DeadBodyAtlas.toBodyAtlas`, `:466`). Цвет очистки игра держит `(0, 0, 0, 1)` — вернуть после своей очистки.
- `VBORenderer` не трогает смешивание (только текстуру, фильтры, тест глубины, шейдер — `startRun(Run)`,
  `VBORenderer.java:633`); цвет на вершину — `reserve(4)` + `addElement(x, y, z, u, v, r, g, b, a)` (`:260`, `:489`).
- Шейдер `vboRenderer_PositionColorUV.frag` отбрасывает тексели с альфой < 0.01: пустые места ковра глубину не пишут.

### Снег, время, крыши (Этап 6, D30)

- `FBORenderSnow.gridSquareIsSnow(x, y, z)` (`FBORenderSnow.java:218`) сразу `false` при `snowTarget ≤ 0`; иначе
  только для клетки с `solidfloor`, без воды, `exterior` и вне комнаты (`:228-233`), по сетке шума чанка
  (`snowGridCur.check`) — снег пятнами. Метод меняет поле `snowGridCur`, но `RenderSnow` перед использованием сам
  вызывает `updateSnow` (`:252-253`), так что вызов из нашего прохода рендер снега не сбивает.
- Снег на земле вообще: `SandboxOptions.enableSnowOnGround` и `IsoCell.getSnowTarget() > 0` (`FBORenderCell.java:310`).
  Из Lua `SandboxOptions.instance` не виден (`attempted index: getValue of non-table`), только из Java.
- Тестовый снег: `Core.setForceSnow(true)` → `snowFracNow = 0.7`, `snowTarget = 70` (`ClimateManager.java:1137-1140`);
  после `false` доля снега берётся из `snowStrength` (`:1143-1146`) — сейв не меняется.
- Игровое время: `GameTime.getWorldAgeHours()` (`GameTime.java:899`), растёт и во сне.
- В отладочном запуске ошибка Lua из команды TestBridge останавливает игру в отладчике («Break On Error»), команды
  не принимаются до нажатия ▶.

## 14. Факты Этапа 8: курсоры, компостер, мешки (по коду 42.23, проверено в игре 2026-12-16)

- **Курсоры.** `ISBuildingObject` определён в `server/BuildingObjects`, а `server/` грузится после `client/`:
  `require "BuildingObjects/ISBuildingObject"` из `client/` падает (`attempted index: derive of non-table`). Курсор
  кладём в `server/`, как ванильный `ISPickDungCursor` (`server/Animal`). Клавиша R доходит до `drag:rotateKey`
  через ванильный `OnKeyPressed` для игрока 0 (`ISBuildingObject.lua:607`). `tryBuild` при `ISBuildMenu.cheat` не
  зовёт `walkTo` (`ISBuildingObject.lua:226`) — в тестовом режиме персонаж не идёт.
  `renderIsoRect(x, y, z, side, …)` — квадрат от `(x − 1, y − 1)` со стороной `side` (`LuaManager.java:8474`);
  `renderIsoLine(x, y, z, tx, ty, tz, thickness, r, g, b, a)` (`:8509`); `renderIsoCircle(x, y, z, radius,
  segments, thickness, r, g, b, a)` (`:8444`).
- **Компостер.** `IsoCompost.update` (`IsoCompost.java:73-130`, только не на клиенте MP): каждый `Food` без тега
  `cantcompost`, который гнилой **или** с тегом `iscompostable`, копит `compostTime`; при `compostTime ≥
  SandboxOptions.getCompostHours()` (по умолчанию 336) даёт `|hungerChange|·2` компоста, при голоде 0 —
  `weight·10`, до 100; предмет `Use()` и уходит. Ванильные примеры — `Base.Dung_*` (`Food`, `CantEat`,
  `Tags = base:iscompostable`). Контейнер компостера — `composter`, вместимость из свойства спрайта, иначе 30.
  Спрайты компостера `camping_01_19/20`, `carpentry_02_116/117` (`MOCompost.lua:29-32`).
- **ReplaceOnUse.** `InventoryItem.Use` добавляет предмет `ReplaceOnUse` в тот же контейнер, если `bInContainer` ложно
  (`InventoryItem.java:1297-1305`): мешок листьев, сгнивший в компостере, оставляет там пустой мешок (в игре: так).
- **perform/complete.** `LuaTimedActionNew.perform` — у действующего клиента (`:163`); `complete` — не на клиенте MP
  (`:174`): на сервере (`NetTimedAction.perform` зовёт `complete`, `NetTimedAction.java:135`) и в SP. Действие без
  `complete` — клиентское (`:82`). Сервер собирает действие заново из аргументов `new` — действия с `complete`
  лежат в `shared/`.
