# FreshGenerator 1.0.6 · Minecraft Java 26.4 / 26.4.1

[English](#english) · [Русский](#русский)

| Minecraft Java | Fabric API | Download / Скачать |
| --- | --- | --- |
| 26.4.1 | 0.170.0+ | [FreshGenerator-Fabric-26.4.1-1.0.6.jar](https://github.com/jumonja-maker/FreshGenWorld/releases/download/v1.0.6-mc26.4.1/FreshGenerator-Fabric-26.4.1-1.0.6.jar) |
| 26.4 | 0.169.0+ | [FreshGenerator-Fabric-26.4-1.0.6.jar](https://github.com/jumonja-maker/FreshGenWorld/releases/download/v1.0.6-mc26.4/FreshGenerator-Fabric-26.4-1.0.6.jar) |

## English

**Changes since FreshGenerator 1.0.5**

### Beaches, coasts and ocean biomes

- Sand now reaches the water on low beaches and continues across the shallows. Patches of gravel and exposed rock become more common as the seabed drops away.
- The width of the shallows varies along the coast. Low banks slope down to the sea more gradually, while high cliffs and rocky headlands retain their steep faces.
- Fixed small, isolated holes filled with water and seagrass in the middle of sandy beaches. Shallow recesses open to the sea can still fill with water.
- Fixed cases where standing on a dry beach or a forested cliff put the player in an ocean biome. The generator now checks which biome Minecraft selects at the finished ground level and just above it. Where land and water share a biome cell, the shore takes priority. A few blocks of water can therefore share the land biome, and the biome can still change with height at the waterline.

### Rivers, waterfalls and lakes

- The shape of a stream’s headwater hollow and the shallow pool at its source depend on the contributing drainage area, the slope and how readily water soaks into the ground. Damp sediment is concentrated near the centre of the channel.
- Small streams in plains and hills have gentler banks. On bends, the outside bank can be steeper and the channel deeper. Shallow riffles alternate with deeper sections.
- Fixed strips of grass and soil hanging over the water. Also fixed dry ridges across channels at bends in a ravine and gaps where a shallow stream crossed diagonally between blocks.
- Waterfalls follow the rock face more closely. Water flows across ledges, spreads at the foot of the drop and feeds a pool shaped by the surrounding rock and the outgoing channel. Freezing now accounts for the different ledges feeding the same fall.
- Large lakes have more varied inlets. Broad, shallow beds now have gentle depressions away from the shoreline and river channels. Patches of clay break up flat gravel beds, with more exposed stone on slopes.
- Low, open banks of unfrozen lakes can support small groups of ferns, grass, flowers and bushes. The mix follows the local climate and vegetation settings.

### Tree growth and forest shape

- Young trees grow in smaller steps. The timing of intermediate stages, the first side shoots and the spread of leaves vary by species and individual tree. Growth progress survives chunk unloading.
- Crowns fill out from the centre and spread towards the tips as the tree matures. The height of the first branches varies more. Birch and poplar retain a clearer central stem.
- Fixed trunks forming repeated sideways steps on forested slopes. Strong wind-shaped forms are reserved for exposed habitats. A crown can still grow towards an opening in the canopy.
- Growing trees assess light near the top of the crown and account for their own foliage. Azaleas also respond to light from blocks. Growth waits for the required neighbouring chunks to load, so a group of saplings can grow together without losing part of the group.
- Neighbouring trees compete for space more consistently across chunk boundaries. After nearby plants and terrain features are placed, the generator checks that natural leaves connect to wood and that plants still have support.
- Giant mushrooms avoid tree crowns. Bamboo, big dripleaf and cave vines retain a proper tip when a tree limits their height. Thin upright shoots now visibly meet the leaf above them.
- Felling a partly stripped tree preserves the stripped sections on the stump and fallen trunk.

### Terrain and biome transitions

- Steep slopes around Badlands plateaus expose coloured terracotta layers. Soil and dry grass remain on gentler shelves and summits. Shallow erosion channels break up the slopes, and the continuous grey stone rim is less prominent.
- Fixed tall formations in eroded Badlands being cut off in a straight line at chunk borders.
- Sediment gives older crater floors a more uneven profile that follows the rim. Bends in rifts, rock ledges and scree have smoother transitions. Rock layers bend and taper, and deep ocean basins approach their depth limit more gradually.
- At the edge of a mire, firmer ground blends into the grass and podzol of the taiga. Wet mud remains in the low spots. Near the Badlands, semi-desert soil mixes with packed mud, terracotta and red sand.
- The understory changes gradually between monsoon forest and open woodland. In mountain groves, taiga and snowy slopes, isolated snow blocks on soil follow the local snow line more closely. Deep snow and glaciers are preserved.
- Small isolated biome patches are smoothed where the surrounding biome is clear. The biome search also rechecks the location it returns.

### Caves, roads and villages

- Amethyst geodes that open through the seabed can fill with water around the crystals. The fill is confined to the geode cavity. Cave gardens coordinate pools and planting across chunk borders, leaving room for nearby crowns.
- Improved support for rock, cave formations and exposed mineshaft roofs. Where two mineshafts cross, a short support can carry the rails. If that would block the lower passage, the rail ends at the gap.
- Exposed magma and lava affect adjacent ice and snow. Fragile snow holding back a high mountain spring can give way to a solid rock edge.
- Roads take more account of shoulders, abrupt changes in slope and tight diagonal turns. Roots and trunks leave the route clear even where the road surface is worn. Bridge supports can reach the bed through ice, while ruined spans keep their gaps.
- Village paths meet doors and street ends more smoothly. Hay piles and ice spikes leave passages clear. Villagers and iron golems take one another’s size into account when finding a place to spawn.

### Rain, fireflies and settings

- Wind-driven rain checks the first surface a drop reaches, including roof edges, sloping water and waterlogged blocks. Vanilla splashes are suppressed locally where physical rain supplies the effect.
- Fireflies around azaleas fade more gradually with distance. Nearby swarms are less likely to overlap, and changes to canopy cover affect how the light around the plant is evaluated.
- The world and particle editors verify that settings can be saved before replacing the previous file. A failed save keeps the changes available for another attempt. Retrying world creation retains the selected data packs. Leaving the particle editor without pressing **Done** restores the previous settings.
- Long labels wrap and scroll more reliably. The compatibility screen distinguishes installed mods from active world settings and flags possible overlaps in tree placement and seasonal snow. It also explains when TerraBlender integration is unavailable. A failed world start clears temporary integration settings.

### Existing worlds

Previously generated terrain stays in place. New landforms, shorelines, forests, caves, roads and villages appear in newly generated chunks. You may see transitions where old and new chunks meet. Changes to live tree growth, weather effects and settings also apply in existing worlds. Back up your save before updating.

### Installation

Use **Java 25+**, **Fabric Loader 0.20.1+** and the Fabric API build for your Minecraft version listed above. Close the game and stop the server. Remove the old FreshGenerator JAR from `mods` on both the client and the server. Install only the JAR for your Minecraft version in its place.

**SHA-256**

- 26.4.1 · `1a1ace69ecc84ff13d250613195a5c9ab9107bb4ec80c7ee400a97ca06c4c594`
- 26.4 · `eadf9454f5359307c4db580ddd8ecd37a78f1d53d19744260ec43f7901e06852`

---

## Русский

**Что изменилось с FreshGenerator 1.0.5**

### Пляжи, побережья и океанские биомы

- На низких пляжах песок доходит до самой воды и продолжается под ней. По мере погружения всё чаще встречаются участки гравия и обнажённого камня.
- Ширина мелководья меняется вдоль берега. Низкие берега спускаются к морю плавнее, а высокие обрывы и скалистые мысы сохраняют крутые склоны.
- Исправлены небольшие замкнутые ямы с водой и морской травой посреди песчаных пляжей. Открытые со стороны моря углубления у кромки берега по-прежнему могут заполняться водой.
- Исправлены случаи, когда игра определяла океан на сухом пляже или на краю лесного обрыва. Генератор учитывает, какой биом Minecraft выберет на поверхности готового склона и чуть выше. Если суша и вода попадают в одну ячейку, приоритет получает берег. Поэтому прибрежный биом иногда заходит на несколько блоков в воду, а у самой кромки биом ещё может меняться с высотой.

### Реки, водопады и озёра

- Форма ложбины в верховьях ручья и появление неглубокого плёса у истока зависят от площади водосбора, уклона и способности почвы впитывать воду. Влажные наносы сосредоточены ближе к середине русла.
- У небольших ручьёв на равнинах и холмах берега стали положе. На внешней стороне поворота берег может быть круче, а русло глубже. Мелкие перекаты чередуются с углублениями.
- Исправлены полосы земли и дёрна, которые висели над водой. Убраны сухие перемычки на изгибах русла в расщелинах и разрывы там, где мелкий поток проходил по диагонали между блоками.
- Водопады точнее повторяют форму скалы. Вода течёт по уступам, расширяется у подножия и попадает в чашу, форма которой зависит от окружающих скал и направления русла. При замерзании учитываются разные уступы, питающие один водопад.
- Заливы крупных озёр стали разнообразнее по форме и ширине. На широком мелководье появились плавные углубления в стороне от береговой ступени и речных русел. На ровных участках гравийного дна встречается глина, на склонах чаще виден камень.
- На свободных пологих берегах незамёрзших озёр появляются небольшие группы папоротников, трав, цветов и кустов. Состав растительности зависит от местного климата и настроек мира.

### Рост деревьев и облик леса

- Молодые деревья растут меньшими шагами. У каждой породы и отдельного дерева по-своему развиваются первые боковые побеги и листва, различаются сроки промежуточных стадий. При выгрузке чанка дерево сохраняет достигнутую стадию роста.
- По мере взросления крона заполняется от центра к концам ветвей. Высота первых ветвей сильнее различается от дерева к дереву. У берёз и тополей отчётливее выражен центральный ствол.
- Исправлены стволы, которые на лесных склонах изгибались повторяющейся лесенкой. Выраженные ветровые формы остались в открытых местах. В густом лесу крона по-прежнему может тянуться к просвету.
- Растущее дерево оценивает освещённость у верхушки с учётом собственной листвы. Для азалии важен и свет от блоков. Если соседние чанки ещё не загрузились, рост откладывается. Это защищает группы саженцев от частичного исчезновения при прорастании.
- Соседние деревья лучше делят пространство на границах чанков. После размещения растений и других деталей ландшафта генератор проверяет связь природной листвы с древесиной и наличие опоры под растениями.
- Гигантские грибы обходят кроны. Если дерево ограничивает высоту бамбука, большого каплелиста или пещерной лианы, растение сохраняет правильно оформленную верхушку. Тонкие вертикальные побеги теперь визуально соединяются с листом над ними.
- Если перед рубкой снять кору с части дерева, обтёсанные участки сохранятся на пне и поваленном стволе.

### Рельеф и переходы между биомами

- На крутых склонах плато в бесплодных землях (Badlands) видны цветные слои терракоты. Почва и сухая трава остаются на пологих уступах и вершинах. На склонах появились неглубокие промоины, а сплошная серая окантовка из камня стала менее заметной.
- Исправлены ровные вертикальные срезы высоких терракотовых столбов на границах чанков в эродированных бесплодных землях.
- Наносы на дне старых кратеров распределяются с учётом формы вала. Повороты разломов, каменные уступы и осыпи плавнее переходят друг в друга. Пласты пород изгибаются и сужаются, а дно глубокого океана постепенно выходит на предельную глубину.
- На границе болота и тайги сухие участки постепенно переходят в траву и подзол. В низинах сохраняется влажный ил. На стыке полупустыни и бесплодных земель к почве примешиваются утрамбованная грязь, терракота и красный песок.
- Между муссонным лесом и редколесьем постепенно меняется подлесок. В горных рощах, тайге и на снежных склонах одиночные блоки снега на почве точнее следуют местной снеговой линии. Глубокий снег и ледники сохраняются.
- Небольшие вкрапления биомов сглаживаются там, где вокруг явно преобладает один биом. Поиск биома дополнительно проверяет найденную точку.

### Пещеры, дороги и деревни

- Если трещина в морском дне открывает аметистовую жеоду, вода может заполнить её полость вокруг кристаллов. Заполнение ограничено самой жеодой. В пещерных садах водоёмы и растительность согласуются на стыках чанков с учётом места для будущих крон.
- Улучшены опоры у скал, пещерных образований и нависающих крыш открытых заброшенных шахт. На пересечениях шахт под рельсами может появиться короткая опора. Если она перекрыла бы нижний проход, рельсы заканчиваются у края.
- Открытая магма и лава влияют на соседние блоки льда и снега. У высокогорных источников хрупкий снежный край, сдерживающий воду, местами заменяется камнем.
- Дороги лучше учитывают обочины, резкие перепады высот и узкие диагональные повороты. Стволы и корни оставляют проход даже на стёртых участках дороги. Опоры мостов проходят сквозь лёд до дна, а у разрушенных пролётов сохраняются разрывы.
- В деревнях стали плавнее подходы к дверям и окончания улиц. Стога сена и ледяные шпили оставляют проходы свободными. При заселении деревни жители и железные големы учитывают размеры друг друга.

### Дождь, светлячки и настройки

- Капли дождя, летящие по ветру, учитывают первую поверхность на своём пути, включая края крыш, наклонную поверхность воды и блоки с водой внутри. Обычные брызги Minecraft отключаются локально там, где их заменяет физический дождь.
- Светлячки у азалий плавнее исчезают вдали. Близкие рои реже накладываются друг на друга. При изменении кроны над растением пересчитывается освещённость.
- Редакторы мира и частиц проверяют запись настроек перед заменой предыдущего файла. При ошибке изменения сохраняются для повторной попытки. При повторном создании мира сохраняется выбор наборов данных. Выход из настроек частиц без нажатия «Готово» возвращает прежние значения.
- Длинные подписи лучше переносятся и прокручиваются. Экран совместимости показывает, какие моды установлены и какие настройки мира активны. Он предупреждает о возможных пересечениях при размещении деревьев и сезонного снега, а также объясняет, когда интеграция с TerraBlender недоступна. При неудачном запуске мира временные настройки интеграции сбрасываются.

### Существующие миры

Уже созданный рельеф сохраняется. Новые формы рельефа, берега, леса, пещеры, дороги и деревни появятся в новых чанках. На границе со старой местностью могут быть заметны переходы. Изменения роста живых деревьев, погодных эффектов и настроек действуют и в существующих мирах. Перед обновлением сделайте резервную копию сохранения.

### Установка

Потребуются **Java 25+**, **Fabric Loader 0.20.1+** и Fabric API для вашей версии Minecraft из таблицы выше. Закройте игру и остановите сервер. Удалите старый JAR FreshGenerator из папки `mods` на клиенте и сервере. Положите туда только файл для своей версии Minecraft.

**SHA-256**

- 26.4.1 · `1a1ace69ecc84ff13d250613195a5c9ab9107bb4ec80c7ee400a97ca06c4c594`
- 26.4 · `eadf9454f5359307c4db580ddd8ecd37a78f1d53d19744260ec43f7901e06852`
