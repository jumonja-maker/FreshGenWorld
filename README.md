# FreshGenerator 1.0.7 Release · Minecraft Java 26.4 / 26.4.1

[English](#english) · [Русский](#русский)

| Minecraft Java | Fabric API | Download / Скачать |
| --- | --- | --- |
| 26.4.1 | 0.170.0+ | [FreshGenerator-Fabric-26.4.1-1.0.7+Release.jar](https://github.com/jumonja-maker/FreshGenWorld/releases/download/v1.0.7-release/FreshGenerator-Fabric-26.4.1-1.0.7%2BRelease.jar) |
| 26.4 | 0.169.0+ | [FreshGenerator-Fabric-26.4-1.0.7+Release.jar](https://github.com/jumonja-maker/FreshGenWorld/releases/download/v1.0.7-release/FreshGenerator-Fabric-26.4-1.0.7%2BRelease.jar) |

## English

FreshGenerator shapes terrain, climate, rivers and living forests in the Overworld. This release brings both supported Minecraft versions together. Choose the file that matches your game.

### Changelog since 1.0.7

**Trees**

- Spruces vary more in height, especially outside the taiga. Shelter and nearby trees influence their shape. If an obstacle stops the treetop from growing, the branch tiers adjust to the shorter trunk.
- Cherry trees fork at different heights and spread wider in clearings. Oaks grow more uneven main branches and shorter straight sections of exposed roots on gentle banks.
- Oak and cherry branches have fewer sharp bends, and the lower canopy is less even. Pine treetops and branch spacing change with age. Young oaks, cherries and pines have more varied trunk and crown proportions.

**Terrain, caves and water**

- Smoothed small, repeated bumps on dry hillsides and softened the edges of low escarpments. Shallow karst entrances now follow the tunnel below more closely.
- Reduced isolated pits behind beaches and dry blocks in shallow bays. Coastal water fills gaps along the seabed and at flooded cave entrances.
- Water levels line up better where streams meet. Narrow streams follow the riverbed more closely, with gentler banks near the mouth. Each waterfall in a cascade now accounts for the level of the pool below it.

**Generation**

- Reduced repeated work in noise sampling, surface rules, lake filling and village road planning. Biome searches and tree placement reuse temporary buffers.

### Existing worlds

You can keep your world. Back it up before updating. Terrain and water changes appear in newly generated chunks. You may see a step where old and new terrain meet. The new tree shapes apply to newly generated trees and future growth. Existing trees are not rebuilt on load.

### Installation

Use **Java 25+**, **Fabric Loader 0.20.1+** and Fabric API for your Minecraft version from the table above. Close the game and stop the server. Replace the previous FreshGenerator JAR in `mods` on both client and server, even if you already have 1.0.7. Install only one file per instance. Fabric displays `1.0.7+Release`.

**SHA-256**

- 26.4.1 · `59b20aded88735ae9fd276a37e8ed78f50dd8b36f7224ff30bbde00fb27c0015`
- 26.4 · `1e120fb392ff102aadaa6505d5cef5ab1e25b2c29b87d78c425a7d2beb68f8aa`

---

## Русский

FreshGenerator формирует рельеф, климат, реки и живые леса Верхнего мира. В этом релизе собраны обе поддерживаемые версии Minecraft. Выберите файл для своей версии игры.

### Что изменилось с версии 1.0.7

**Деревья**

- Ели стали разнообразнее по высоте, особенно за пределами тайги. На их форму влияют соседние деревья и защищённость места от ветра. Если верхушка упирается в препятствие, ярусы ветвей подстраиваются под фактическую высоту ствола.
- Вишни ветвятся на разной высоте и шире раскидывают крону на открытых местах. У дубов крупные ветви сильнее различаются по длине. На пологих берегах их корни реже тянутся по прямой над землёй.
- Ветви дубов и вишен реже изгибаются под прямым углом, а нижний край кроны стал менее ровным. У сосен с возрастом меняются форма верхушки и расположение ветвей. Молодые дубы, вишни и сосны сильнее различаются пропорциями ствола и кроны.

**Рельеф, пещеры и вода**

- Сглажены повторяющиеся кочки на сухих склонах и смягчены края невысоких уступов. Неглубокие входы в карстовые пещеры точнее следуют направлению тоннеля.
- За пляжами стало меньше одиночных ям, а в мелких бухтах — сухих выступов. Вода заполняет просветы у морского дна и на входах в затопленные гроты.
- В местах слияния ручьёв стало меньше резких перепадов воды. Узкие потоки реже поднимаются над руслом, а берега у устьев стали положе. В каскадах каждый водопад учитывает уровень воды в чаше под ним.

**Генерация**

- Сокращены повторные вычисления при обработке шумов, выборе блоков поверхности, заполнении озёр и планировании дорог между деревнями. Поиск биомов и размещение деревьев повторно используют временные буферы.

### Существующие миры

Можно продолжить игру в прежнем мире. Перед обновлением сделайте резервную копию. Изменения рельефа и воды появятся в новых чанках. На границе со старой территорией возможны перепады высоты. Изменения формы деревьев действуют при генерации и дальнейшем росте. При загрузке мира уже выросшие деревья сохраняют свою форму.

### Установка

Потребуются **Java 25+**, **Fabric Loader 0.20.1+** и Fabric API для вашей версии Minecraft из таблицы выше. Закройте игру и остановите сервер. Замените прежний JAR FreshGenerator в папке `mods` на клиенте и сервере, даже если у вас уже установлена 1.0.7. Для каждой сборки игры нужен только один файл. В Fabric версия отображается как `1.0.7+Release`.

**SHA-256**

- 26.4.1 · `59b20aded88735ae9fd276a37e8ed78f50dd8b36f7224ff30bbde00fb27c0015`
- 26.4 · `1e120fb392ff102aadaa6505d5cef5ab1e25b2c29b87d78c425a7d2beb68f8aa`
