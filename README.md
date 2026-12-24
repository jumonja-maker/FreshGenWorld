# FreshGenerator 1.0.7 · Minecraft Java 26.4 / 26.4.1

[English](#english) · [Русский](#русский)

| Minecraft Java | Fabric API | Download / Скачать |
| --- | --- | --- |
| 26.4.1 | 0.170.0+ | [FreshGenerator-Fabric-26.4.1-1.0.7.jar](https://github.com/jumonja-maker/FreshGenWorld/releases/download/v1.0.7-mc26.4.1/FreshGenerator-Fabric-26.4.1-1.0.7.jar) |
| 26.4 | 0.169.0+ | [FreshGenerator-Fabric-26.4-1.0.7.jar](https://github.com/jumonja-maker/FreshGenWorld/releases/download/v1.0.7-mc26.4/FreshGenerator-Fabric-26.4-1.0.7.jar) |

## English

**Changes since FreshGenerator 1.0.6 Fix**

### Living trees and wood rendering

- Replaced the previous cylindrical branch tips with neighbor-aware dynamic wood rendering: trunks and branches now taper as continuous conical segments with flared forks and elbows, smooth deadwood transitions, hillside root collars, cached mesh geometry, and merged straight segments.
- Overhauled tree morphology and individualization: species now grow to more realistic heights and varied silhouettes with per-tree differences in height, thickness, clear-bole height, and crown habit, smooth branch tapering, crooked broadleaf scaffolds, lateral sub-canopy branching when blocked, natural stem exclusion in dense forests, and hollowed invisible interior leaves.
- Fixed natural Creaking Heart placement inside mature Pale Oaks in Pale Gardens and flush Cocoa pod placement on mature Jungle trunks.
- Added atomic cleanup of unsupported Pale Hanging Moss strands and hanging Mangrove Propagules when neighboring branches grow through foliage, and raised structural traversal and felling limits for tall emergent giants.

### Wildflowers

- Added natural wildflower patches and slow ecological dispersal across grassland, forest, and water-bank microsites using vanilla flower blocks. Flowers are placed after lighting so they respond to shade and moisture without replacing existing native vegetation.
- Added a **FreshGenWorld Flowers** toggle in the world editor (**Biomes & Ores** tab) to disable natural wildflower cohorts and keep vanilla flower distribution. Worlds created with this option disabled preserve that setting.

### Mountains, biomes and shores

- Refined dry mountain and highland biome placement, cool mountain slope transitions, mountain moisture boundaries, and cherry grove borders, and smoothed isolated single-cell biome edge protrusions across dry and temperate transitions.
- Added low vegetated coastal ridges along windswept shores and natural grass-to-sand landward beach margins, while leveling small sealed beach depressions and softening coastal bank rims to eliminate abrupt sand steps and isolated sea-fill pockets.

### Water, terrain support and generation

- Refined waterfall plunge-pool outlets and side slopes, strengthened gravel, vine, and hanging-plant support checks, and reduced work during lake flood searches, terrain support passes, and canopy competition previews without altering terrain heights.

### Existing worlds

You can continue playing in an existing world. Updated tapered wood rendering applies to existing living trees as soon as you update, while the new tree morphology, wildflower cohorts, and mountain or coastal refinements appear in newly generated chunks. Existing chunks are preserved. Back up your save before updating.

### Installation

Use **Java 25+**, **Fabric Loader 0.20.1+** and the Fabric API build for your Minecraft version listed above. Close the game and stop the server. Remove the previous FreshGenerator JAR from `mods` on both the client and the server. Install only the JAR for your Minecraft version in its place. Fabric displays the version as `1.0.7`.

**SHA-256**

- 26.4.1 · `f31f337e66896f31eca0d91e5eb855865ebfb8fd470371b1628c644c2c8707be`
- 26.4 · `af9d80165c683c3172aa048096037a38f2986214b3024f3128adbcd8298c2937`

## Русский

**Изменения с FreshGenerator 1.0.6 Fix**

### Живые деревья и рендер древесины

- Прежний рендер ветвей заменён на динамическую модель древесины с учётом соседей: стволы и ветви плавно сужаются коническими сегментами, развилки и изгибы получили естественные расширения, улучшены стыки валежника и приземлённых корней на склонах, добавлены кэширование геометрии и объединение прямых участков.
- Переработана морфология и индивидуализация деревьев: виды получили более реалистичные размеры и разнообразие силуэтов с индивидуальной высотой, толщиной, высотой очищенного ствола и раскидистостью кроны, плавным сужением ветвей, живыми развилками лиственных пород, боковым ветвлением под пологом, естественным прореживанием в густых лесах и удалением невидимой внутренней листвы.
- Исправлено размещение естественных сердец скрипуна в зрелых бледных дубах в Бледном саду и плотное прилегание какао-бобов к стволам взрослых джунглевых деревьев.
- Добавлена атомарная очистка повисших без опоры прядей бледного висячего мха и висячих отростков мангра при прорастании соседних ветвей сквозь листву; увеличены лимиты обхода, рубки и отслеживания крон для высоких деревьев-гигантов.

### Дикие цветы

- Добавлено природное размещение цветочных групп и постепенное естественное рассевание по лугам, лесам и берегам с использованием ванильных блоков цветов. Цветы высаживаются после расчёта освещения с учётом тени и влажности и не заменяют существующую растительность.
- В редакторе мира (вкладка **Биомы и руды**) добавлен переключатель **Цветы FreshGenWorld**, позволяющий отключить природные цветочные группы и оставить стандартное распределение цветов Minecraft. Мир, созданный с выключенной опцией, сохраняет этот запрет.

### Горы, биомы и берега

- Уточнены границы сухих горных и высокогорных биомов, переходы на прохладных горных склонах, горная влажность и края вишнёвых рощ; сглажены одиночные выступы на границах сухих и умеренных биомов.
- На открытых ветреных берегах добавлены невысокие прибрежные холмики, на сухой границе песчаных пляжей — естественный переход песка в дёрн, выровнены мелкие замкнутые прибрежные впадины и смягчены кромки береговых отмелей.

### Вода, опоры рельефа и генерация

- Уточнены уровни выхода из чаш под водопадами и их боковые склоны, усилена проверка опор гравия и вьющихся растений, а также оптимизированы расчёт озёрных впадин, проходы проверки опор и предварительная оценка конкуренции крон без изменения высот рельефа.

### Существующие миры

Можно продолжать игру в текущем мире. Обновлённый плавный рендер древесины сразу заработает на уже выросших живых деревьях, а новая морфология деревьев, цветочные группы и уточнения гор и берегов проявятся при генерации новых чанков. Уже созданные чанки сохраняются. Перед обновлением сделайте резервную копию сохранения.

### Установка

Потребуются **Java 25+**, **Fabric Loader 0.20.1+** и Fabric API для вашей версии Minecraft из таблицы выше. Закройте игру и остановите сервер. Удалите прежний JAR FreshGenerator из папки `mods` на клиенте и сервере. Положите туда только JAR для вашей версии Minecraft. В Fabric версия отображается как `1.0.7`.

**SHA-256**

- 26.4.1 · `f31f337e66896f31eca0d91e5eb855865ebfb8fd470371b1628c644c2c8707be`
- 26.4 · `af9d80165c683c3172aa048096037a38f2986214b3024f3128adbcd8298c2937`
