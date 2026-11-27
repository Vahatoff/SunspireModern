=== Sunspire Modern — Совместимость (ItemsAdder / Nexo / ModelEngine / MythicMobs) ===

1. Ресурспак:
   Весь ресурспак Sunspire Modern изолирован в собственном namespace "assets/sunspire/".
   Он НЕ перезаписывает ванильные файлы minecraft: (включая minecraft/items/paper.json).

   - ItemsAdder: скопируйте папку assets/sunspire/ из sunspire_modern_resourcepack.zip в:
       plugins/ItemsAdder/contents/sunspire/resourcepack/assets/sunspire/
     и конфиг sunspire_items.yml в:
       plugins/ItemsAdder/contents/sunspire/configs/sunspire_items.yml
     Затем выполните /iazip. Все предметы IA автоматически распознаются плагином!

   - Nexo: скопируйте assets/sunspire/ в:
       plugins/Nexo/pack/assets/sunspire/
     и sunspire_items.yml в:
       plugins/Nexo/items/sunspire_items.yml
     Затем выполните /nexo reload all. Плагин распознаёт предметы Nexo нативно!

2. ModelEngine (R4+):
   - Боссы и мобы на базе ModelEngine (включая кастомные Interaction/SubHitbox хитбоксы)
     автоматически пробиваются танковыми снарядами, пушками ЗСУ, НУР и тараном с зачётом килла наводчику/мехводу.
   - В папке models/ также лежат .bbmodel файлы всех 8 наземных машин и 4 самолётов, совместимые с Blockbench и ModelEngine.
   - Добавлен отдельный предмет ОФ-снаряда для САУ: artillery_shell (ItemsAdder / Nexo: sunspire_artillery_shell).

3. MythicMobs (5.x):
   Автоматически регистрируются механики и условия:
   Механики:
     - sunspirespawntank{type=t90m|leopard2a6m|m1a1|raamsagol|gepard|tunguska|paladin|koalitsiya}
     - sunspiredamagetank{amount=45;radius=6}
     - sunspirerefueltank{amount=400;radius=6}
     - sunspirerepairtank{amount=50;radius=6}
     - sunspirespawnplane{type=su57|su25|f35a|a10c}
     - sunspiredamageplane{amount=45;radius=10}
     - sunspirerefuelplane{amount=400;radius=8}
   Условия:
     - insunspiretank{type=any|t90m|leopard2a6m|m1a1|raamsagol|gepard|tunguska|paladin|koalitsiya}
     - nearsunspiretank{radius=8}
     - insunspireplane{type=any|su57|su25|f35a|a10c}
     - nearsunspireplane{radius=12}
   Все снаряды, ОФ САУ, ленты ЗСУ, ракеты НУР, авиапушки и таран засчитывают игрока как источник урона (threat tables, дроп и квесты MythicMobs работают корректно), а снаряды/скиллы/прожектайлы мобов наносят урон наземной и воздушной технике.
   В папке models/ лежат .bbmodel файлы всех 8 наземных машин (4 ОБТ, 2 ЗСУ, 2 САУ) и 4 самолётов для Blockbench / ModelEngine.
