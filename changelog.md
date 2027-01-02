# 7.8.9

* Fixed building tooltips not appearing when hovering over the Blueprint on Retina and other high-DPI displays.
* Fixed pressing R over the Villager Editor preview failing to reset the camera on high-DPI displays.
* Fixed character previews shifting up or down when switching model types in the Villager Editor.
* Fixed custom character names reverting after rejoining or respawning. Setting your character name back to your Minecraft username now clears the custom name.
* The limited Villager Editor now has a Done button for saving name changes. Previewing a different name and closing without saving no longer changes your character's name.
* Fixed villagers getting stuck when climbing between neighbouring scaffolding columns.
* Improved villager pathfinding around open trapdoors.
* Villagers now reconsider jumps if a block is placed above them or in their landing spot.
* Fixed a bug that made players’ adult children less likely to get married because of their affection for their parents.
* Matchmaking no longer favours the same villagers when heart counts are tied. If one villager can’t find a partner, other couples can still get married.
* The Matchmaker's Ring no longer pairs villagers who are already engaged or promised to someone else.

# 7.8.8

* Adventurers and cultists now gather at the village bell in the afternoon and head back to their inn in the evening. They still socialise during the day, but stop following villagers who go to sleep.
* Fixed inn guests and idle mercenaries staying awake all night despite having a bed. Mercenaries still obey follow and stay orders at bedtime.
* Fixed villagers taking up a spot at the village bell after turning into zombies.
* Fixed villagers getting stuck when stepping up beside an open door.

# 7.8.7

* Fixed a bug that moved the camera up or down with your character’s height in first and third person when MCA player models were disabled.
* Dispensers now spawn villagers, zombie villagers and the Grim Reaper from MCA spawn eggs instead of dropping the eggs.

## Villager movement
* Villagers spend less time finding paths around trapdoors and ledges with uneven landings.
* Villagers on a casual stroll now step down at most one block at a time, so they’re less likely to get stuck in holes.
* Villagers can climb down scaffolding beside a ledge and find their way to scaffolding on lower floors. They also check for headroom before stepping onto a hanging scaffold.
* Fixed villagers getting stuck on stairs and slabs beside posts or walls, or repeatedly trying to jump back onto a wall they’d slipped off.
* Villagers judge drops more accurately near stairs, fences and trapdoors, and when their route changes mid-jump.
* Villagers no longer mistake open trapdoors for solid floors. They also avoid dropping onto stalagmites or into cobwebs.

# 7.8.6

## Appearance
* Added Glowing Eyes, a rare inherited trait that makes the irises glow in the dark.
* Renamed the Asexual trait to Aromantic.

## Villagers and villages
* Spouses and children use dialogue written for their family relationship more often instead of generic personality lines.
* Villagers only accept answers to their current dialogue question. Closing the conversation clears the unanswered question.
* Villagers no longer try drops or scaffold exits they can't fit through, and judge fall height more accurately.
* Inn visitors can spawn on a solid floor when low ceilings leave no space above the furniture.
* Fixed pressing Escape while Destiny is loading from skipping character creation.

## Configuration and mod compatibility
* Added the `villagersFleeFromEntities` setting to configure additional entities villagers flee from.
* Datapack authors can now run commands as villagers through dialogue actions.
* Players without access to ChatAI no longer see its command in command suggestions.
* Adjusted how villager pathfinding reads blocks on Sable's moving structures.
* Updated translations.

# 7.8.5

* Improved villager pathfinding and performance, especially in crowded villages.
* Optimised villager skin and eye rendering.

## Villagers
* Villagers navigate stairs and scaffolding more reliably. They're also less likely to take fall damage when climbing down from walls and fences.
* Villagers take fewer detours around closed trapdoors and avoid walking on magma blocks.
* Villagers no longer recalculate their route every time a wooden door opens or closes.
* Reduced unnecessary pathfinding when villagers gather at the village bell.
* Improved performance when villagers look for shelter at night.
* Fixed a bug that stopped villagers from walking over to pick up nearby items.
* Sleeping guards and archers now wake up to fight nearby threats.
* Added MCA zombie villagers and the Grim Reaper to the `#minecraft:undead` tag.

## Villages and homes
* You can no longer use Set Home to assign an inn bed to a new resident. If you turn a house into an inn, the villagers who live there keep their beds.
* If you use Set Home to move a villager out of the village, they give up their old bed and leave the resident list.
* Villagers remember their beds even if they're in another dimension at bedtime.

## Rendering
* Reloading resource packs no longer leaves old crib textures in memory.
* Text on tombstones now has an outline only when you're up close or looking through a spyglass.

## Compatibility
* MCA now waits until players enter the world before updating their hitboxes. This helps prevent other mods from reading player data too early.
* Improved villager pathfinding on moving structures with Sable.

# 7.8.4

* Villagers avoid unsafe drops without overlooking nearby safe routes.
* General optimisations / bug fixes
* Fixed extra wooden hoe drops from MCA farmers when Smarter Farmers is installed.

# 7.8.3

* Adjusted villager and player armor so chestplates fit better and clip less at the back.
* Improved pathfinding so villagers are less likely to turn back and retrace their steps.
* Fixed a bug with spouse death.

# 7.8.2

* We recommend backing up your world before updating.

* Internal improvements and optimisations.

## Appearance
* Sleeping villagers now stand upright in the Villager Editor preview.
* Removed two duplicate hairstyles, including the extra bald option. Both styles are now under Neutral. (7/19 png files)
* Closed Eyes is back in the Villager Editor for both players and villagers.
* Fixed the Villager Editor's Vanilla (V) button. It made players too short and gave villagers the wrong proportions.
* Fixed the Villager Editor preview keeping your custom proportions when you switched from Player to Vanilla. It now shows vanilla proportions right away.
* Fixed a bug that made some baby villagers' heads look too big.
* Dyeing hair from the Skin Library now changes only the grayscale parts. Details like flowers keep their original colors, even when you export the skin.
* Fixed a bug that could make exported skins use a different Skin Library texture from the one shown in the editor.
* Resource packs can now use a separate eye texture for Heterochromia.

## Villagers
* Set Home improvements.
* Villagers avoid shortcuts down stairs that could make them take fall damage.
* Villagers keep their home village when they travel through portals. Moving to a new village frees up their old bed and removes them from the old resident list, even across dimensions or after a village merger.
* Fixed a bug that could interrupt a villager's walk when they looked for a bed or workstation.
* The Villager Tracker no longer points to the previous villager when you switch to someone it can't locate.
* Woodcutters stop chopping when their axe breaks.
* Fixed a conflict with Lithium that could make villagers stop fleeing right after taking damage.
* Archers are better at retreating around corners and avoiding dead ends.

## Villager conversion
* Vanilla villagers keep their inventory, including food and seeds, when MCA converts them. Villagers and zombie villagers also keep their trades, trading experience and reputation.
* MCA can convert whitelisted villagers from other mods if their items fit in the first 27 slots. If any extra slot contains an item, MCA leaves the villager alone.
* MCA now lets you finish curing a vanilla zombie villager if you've already started.
* If another mod prevents an infection or cure, the villager or zombie villager no longer disappears.
* Fixed a bug that could bring dying villagers and zombies back to life during conversion.

## Families and cribs
* For pregnancies that start after this update, the family tree remembers both parents even if they remarry, turn into zombies or get cured. Restarting the server won't erase that information.
* A villager can still give birth if the other parent dies. If you resurrect both parents, the family tree links them to their child again.
* If your inventory is full, the baby stays in the crib and you'll see a message.
* You keep the crib if you can't place it.
* Fixed a bug that let players accept the same `/mca procreate` request more than once. The player who sent the request needs a free inventory slot for the baby.
* A divorce now uses just one sheet of divorce papers.

## Villages and saves
* Collected mail no longer reappears when you reopen the world.
* If MCA can't read your family tree, Civil Registry, inbox or appearance data, it won't overwrite the affected save file.
* If MCA can't read your local `mca.json`, it warns you once at startup and leaves the file untouched. MCA uses default settings until you fix the file and restart Minecraft.
* If you restart the server while summoning the Reaper, the ritual resumes when the area loads.
* Inn guests try another spot if their first choice chunk hasn't loaded yet.
* Tax chests now accept items that fit even when there's no room for the rest. MCA also skips invalid tax prices.

## Server settings and commands
* Setting `villagerMaxAgeTime` below four ticks now gives each growth stage one tick.
* If several villages share a name, the delete command now tells you how to remove the right one. Run `/mca-admin listVillages` in that dimension, then use `/mca-admin removeVillageWithId <id>`.
* Fixed ChatAI remembering recent conversations after leaving and reopening a world.
* Disabling villager actions in ChatAI now takes effect even if you're still waiting for a reply.

# 7.8.1

## Villagers
* Fixed an item duplication bug/exploit in villager trade previews.
* You can raise your shield near hostile villagers without opening dialogue.
* Potentially fixed rare occasions where raids that kept going after the last villager died.
* Villager spawning no longer stalls world pregeneration while waiting for unfinished chunks (eg fixes performance issues with Chunky).
* Villagers navigate scaffolding more reliably. Fixed villagers getting stuck after falling into water.
* Villagers no longer disappear if their chunk unloads before MCA finishes converting them.
* Converted villagers free up their old workstations and meeting places. Repeating the conversion command no longer creates a duplicate.
* The Villager Tracker shows a villager's last known dimension when they're in a different one.
* MCA clears cached skin textures when you leave a world or server.

## Families
* Pending marriage proposals no longer carry over between saves. You can't accept one after either player marries someone else or the server disables player marriage.
* Changing a spouse in the villager editor clears both former relationships. Clearing an old spouse entry no longer ends someone else's marriage.
* Villagers are widowed when their spouse dies, even if the surviving villager isn't loaded or is in another dimension. Marking someone dead with `/mca-admin` also updates their spouse without marking single villagers as widowed.
* Burials use the nearest empty grave they can fill without loading more chunks, even across a chunk border. An occupied grave no longer hides an empty one nearby.
* Placing a baby no longer adds unrelated parents to the family tree.
* `/mca procreate` tells both players if the requester has no room for the baby. A pending request no longer carries over to a new spouse.

## Villages
* Village journals now keep each dimension's history separate. When you upgrade an old world, MCA imports the shared journals into the Overworld once and leaves the original files untouched.
* Civil registry books keep their formatting and use your game's language and other improvements.
* Undelivered taxes survive a normal save and restart, even when the tax chest is full and fixed item stacking.
* Improved Village membership and bounty check handling when the daylight cycle is off.
* Changing one Blueprint setting no longer overwrites someone else's edits to another. If two players change the same setting, the last edit wins.

## Admin commands
* The villager conversion command now works from command blocks.
* When several villages share a name, the delete command asks for the village ID.

# 7.8.0-beta.6

## Player appearance
* Provide feedback if you see any weird changes.
* In Villager mode, the MCA outfit becomes part of your player skin so mods like Punchy can see it..
* Select Player or Vanilla in the Villager Editor to use your regular skin.
* If you use Punchy Expressions with Villager mode, set `bakePlayerFace` to `true` in `config/mca.json` to let Punchy animate your eyes. Without a mod to animate them, your eyes stay open. Leave the setting at `false` for MCA's usual eye semantics.
* Simplified how MCA renders player models and previews. Fixed your character moving rapidly in the background while previewing the Player or Vanilla model in the Villager Editor with certain mods.

## Villagers
* Fixed missing hair and eyes on villager map icons.
* Villagers can step sideways off hanging scaffolding and avoid trying to drop through the bottom frame.
* Panicking villagers look in more directions for a way out when they're stuck somewhere dangerous, such as a magma pit.
* Villagers are more willing to follow paths along the water's edge and less likely to cross fire and tuned some pathfinding maluses.

# 7.8.0-beta.5

* Fixed a startup crash with BadOptimizations' entity renderer cache enabled.
* Villagers can climb through closed wooden ladder hatches and use low exits when they have enough headroom, including under top slabs.
* Fixed few pathfinding issues.

# 7.8.0-beta.4

* Fixed a crash when villagers opened or closed certain modded fence gates.

# 7.8.0-beta.3

* Fixed eyes not being selectable in new worlds

# 7.8.0-beta.2

## Highlights
* Old eyes are back!
* MCA's villager and player models now use Minecraft's standard player model. This should improve compatibility with other mods, especially ones that change player models or animations.
* Added slim arms for villagers and players, including support for HD skins.
* Improved layout and spacing in the Villager Editor, with a searchable gallery for eyes, skins, hair and clothing.
* Better villager pathfinding on scaffolding and other terrain, plus fixes to sleeping and chores.
* Clearer terrain and foliage on the Blueprint Map.
* You can now write on tombstones and move villagers' remains between graves.

## Villager and player appearance

* Choose wide or slim arms for villagers and your own character in the Villager Editor. Server owners can set `slimVillagerSpawnChance` to control how often villagers spawn with slim arms.
* Brought back the old eyes
* Villager children can inherit their parents' eye colours. You can also adjust eye height in the editor.
* Removed ParCool from the default player renderer blacklist. Players with existing configurations may need to remove it manually.
* Enable `allowEveryoneToAddContentGlobally` to let players add new clothing and hairstyles to the server's library. Editing or removing existing entries still requires permission.

## Buildings and Blueprint

* The Blueprint Map has clearer terrain contours and more natural grass and shows actual tree colours. New shading makes treetops, roofs and changes in ground height easier to tell apart.

## Tombstones

* Right-click a tombstone with an empty hand to write on it. This works on empty graves too.
* Breaking an occupied tombstone normally drops a bone containing the villager's soul. Right-click an empty tombstone with the bone to bury the villager again. Its inscription is carried over if the new grave has no custom text.
* If the tombstone itself drops, such as with Silk Touch, it retains its inscription and the villager's remains. Empty graves no longer drop bones.

## Gameplay and fixes

* Villagers are better at jumping diagonally, walking down ledges and getting around doors and gates.
* Villagers climb up and down scaffolding and cross scaffolding platforms more reliably.
* Fixed villagers climbing glow berry vines towards unreachable platforms and falling.
* Villagers approach their beds more reliably. Fixed cases where they tried to sleep from unsafe or unreachable spots.
* Better fishing casts from higher banks, especially for shorter villagers.
* Archers account for their own movement speed when backing away to help them stay within firing range.
* Harvesters can now collect pumpkins and melons without breaking their stems. Datapacks can extend the `mca:harvestable_fruits` block tag.
* Woodcutters recognise more types of dirt under trees by default. If you have an existing config, you can add `#minecraft:dirt` to `validTreeSources`.
* Scythes can now receive Mending and other durability enchantments in survival.
* Improved how the No Aging trait works.
* If a baby's spawn is blocked, the villager stays pregnant and tries again. The family tree records the child after a successful birth.
* Villagers' text-to-speech voices are more consistent when using the realtime voice service.
* If you use Immersive Melodies, update it to version 0.8.5 or newer.
* Fixed MCA failing to save its configuration when the config folder was missing.

## Performance
* Improved client performance.
* Reduced unnecessary work during villager ticks, pathfinding, fishing and indoor room checks.
* Reduced network updates during tombstone resurrection and cut unnecessary work on server ticks.

# 7.8.0-beta.1

**Back up your world before updating.** MCA converts building and floor data from 7.7.36 when you load the world.

## Highlights

* Improved villager movement, pathfinding, home assignments, shelter and mourning.
* More reliable building scans and room editing, with pan and zoom controls on the Blueprint Map.
* Visible villager fishing, improved harvesting, woodcutting and hunting, and better guard and archer behaviour.
* Redesigned Family Tree, improved ChatAI and more Destiny destinations across dimensions.
* Immersive Library v3 brings better search and discovery for community-made hairstyles and clothing.
* Villagers can play instruments together with Immersive Melodies.
* Improved multiplayer permissions, save data protection, mod compatibility and performance, along with fixes to babies, villager interactions and appearance.

## Buildings and Blueprint

* Improved scanning and editing of irregular and multi-floor buildings, including rooms with stairs, doorways, porches and slab floors.
* MCA protects unreadable village save data from being overwritten and warns players when village changes cannot be saved.
* Added a Remove Floor option for empty floors and improved Main Room selection and shared building requirements.
* You can now pan the Blueprint Map and zoom towards the mouse cursor. Room tooltips show assigned residents, and floor controls have been improved.

## Villagers and movement

* Villagers navigate stairs, ladders, doors, gates, partial blocks and uneven terrain more reliably. They're also less likely to get stuck when a path fails.
* Added `villagerPathfindingDistance` to control how far villagers search for paths to places like their beds. Disable `enableVillagerCollisions` to help villagers get past each other in tight spaces.
* Villagers can use fence gates and interact with Dramatic Doors. `villagersInteractWithFenceGates` and `villagersInteractWithAnyDoor` control door and gate interactions.
* Improved home, bed, workplace and village residency assignments. More modded beds work as homes, and Set Home checks whether the villager can reach the bed.
* Inn guests free up their beds when they leave. Wandering traders visit by default; datapacks can change which mobs visit using the `mca:spawn_at_inn` entity type tag.
* Use `villagersChangeProfession` to control whether assigning a workplace can change a villager's profession.
* Villagers without a home look for nearby shelter at night and can share it.
* Villagers visit graves in smaller groups at staggered times without interrupting important activities. Use `enableMourning` to turn mourning on or off.
* Fixed temporary activity items replacing villagers' equipment after saving and loading.

## Chores and combat

* Harvesters are better at choosing which crops to pick. Fixed issues with collecting drops, managing inventory and switching jobs when harvesting or woodcutting.
* Hunters collect loot from animals they kill and leave anything they cannot carry on the ground.
* Villagers take a break from assigned chores during their scheduled rest and resume work afterwards.
* Villagers choose better fishing spots and you can now watch them cast, wait for a bite and reel in their catch. Rain and Lure can speed up bites, and Luck of the Sea affects fishing loot.
* Archers aim better at moving enemies, choose targets more reliably and find better places to shoot from on difficult terrain.
* Crossbow archers fire sooner after loading. Quick Charge still speeds up loading.
* Guards respond to threats more reliably and can keep fighting while following a player.
* Village iron golems can target hostile outlaws and alert nearby guards when attacked.
* With `archerArrowsIgnoreVillagers` enabled, MCA archers' arrows pass through friendly villagers and iron golems, but can still hit hostile outlaws.

## Family Tree, ChatAI, Destiny, and villager tools

* Redesigned the Family Tree with search, expandable ancestor and descendant branches, improved zoom and Back, Center and Fit buttons. You can also copy a recorded grave's location.
* Improved ChatAI replies and name handling. ChatAI now generates replies in the background.
* Villager interaction memories survive infection and curing. Revived villagers can also regain their previous mood and marriage.
* Baby creation checks for enough inventory space for twins. Placing a baby from an item is safer.
* Improved the Villager Editor, Tracker, whistle, and gift interactions. Added `whistleCallMakesVillagersFollow`.
* You can choose skins, clothes and hairstyles in the editor regardless of the character's gender.
* Press Enter or numpad Enter to give one gift. Right-click still works.
* Fixed the family whistle listing divorced ex-partners through shared children.
* Destiny can now find vanilla and modded villages across dimensions. You can still finish character creation if no destination is found.
* Configure Destiny's village discovery and allowed destinations with `autoDiscoverDestinyLocations`, `destinySpawnLocationBlacklist`, `destinyOverworldOnly` and `destinyDimensionBlacklist`.
* Destiny no longer repeatedly reopens over other mods' menus when joining a world. Structure searches for Destiny and villager rumours run in the background.

## Skin Library

* Updated the in-game Skin Library to Immersive Library v3 for browsing and publishing community-made hairstyles and clothing.
* Search by creator (`@username`), tag (`#tag`) or title (`~title`). Prefix a term with `-` to exclude it. Separate terms with commas.
* Sort by Hot or Popular, find similar hairstyles and clothing, or open the Immersive Library website from the game.
* Add searchable tags when publishing hairstyles or clothing. The profession picker is also searchable.
* You can open or copy the login link when signing in, and withdraw your own skin reports.
* Changing the server-wide skin pool in singleplayer no longer requires cheats.

## Multiplayer and server security

* The server checks permissions for villager editing, family whistles and village management, and validates baby naming and Destiny requests.
* Without full editor permissions, combs and needles can only change their respective appearance settings.
* Server owners can use `addContentGloballyPermissionLevel` to control who may add or remove hairstyles and clothing from the server-wide skin pool. The default permission level is 3.
* Added request limits to reduce server load from repeated Family Tree and Blueprint requests.

## Music and voices

* Villagers can play Immersive Melodies instruments while socialising, and nearby villagers can join in. Use `immersiveMelodiesChance` and `immersiveMelodiesNamespace` to configure this.
* Fixed overlapping voice lines and stale text-to-speech replies. If an audio download is interrupted, MCA discards the partial audio so it can try again.

## Other fixes

* Villagers scream less often when they panic.
* Fixed blacklisted items opening villager interactions or trades. Added `villagerTagBlacklist` to prevent conversion of villagers with specified scoreboard tags.
* VillagersPlus professions use matching MCA clothing. Improved player-model compatibility with Mowzie's Mobs, Custom Player Models, Woodwalkers, Remorphed, ParCool and Mo' Bends. Existing config files are supported.
* Reduced server load from villager bed and workplace searches, pathfinding and building scans, and reduced stalls while loading Blueprint map terrain.
* Restored intended MCA drops and fixed the root and bouquet advancements on 1.21.1.
* Fixed several baby and crib issues, including carried hitboxes, ageing, and zombie villager conversion.
* Fixed villager voice pitch, size, eye height, name tags and hitboxes during growth, after loading saved villagers and during other transitions. Fixed player size after changing dimensions.
* Fixed cases where the Villager Tracker lost locations or saved letters disappeared.
* Existing tombstones restore missing grave records when they load.
* MCA protects unreadable player and custom skin saves from being overwritten. Players get a warning when MCA cannot save changes to their player data.
* Vanilla villagers now release their bed claims when converted to MCA villagers.
* Custom clothing and skin changes now refresh cached textures and face icons.
* Fixed translated text not refreshing when changing languages or reloading resources. Updated translations.
* Fixed several dialogue issues, including parent and child interactions.

# 7.7.36
* Recommended to ***__backup__*** your world.
* This release won't be backwards compatible with 7.7.35 and below due to internal saving changes.

* More bed fixes
* Fixed baby age corruption bug
* Fixed gender potions.
* Fixed rare crash in blueprint screen

# 7.7.35-beta.3
## **IMPORTANT**
* Recommended to ***__backup__*** your world.
* This release won't be backwards compatible with 7.7.32 and below due to internal changes with how traits and personalities are saved
* This release works with 26.1.2/26.2 - >=8.1.7
* Improve mod compatibility
* Improve villager migration behaviour
* Fix bugs

# 7.7.34

* Fixed villagers being stuck and not able to move
  * sleeping should be more reliable

# 7.7.33-beta.3

* For a full changelog, look at 7.7.31-beta.1
* Fixed auto scan.

# 7.7.33

* Improved backend code for compatibility with other mods
* Added nicknames to /mca chatAI context menu so you can have roleplay names (thanks tranthienlong675!)
* Updated languages.
* Addon API:
  * Modernised trait/personality system making it easier for addons to integrate personalities/traits.
  * Personalities are no longer hardcoded by enums and have their own MCA namespace
  * Traits have their own namespace
  * Existing methods have been given a compatibility shim and marked as deprecated so addons touching it will still work.
* Archer Improvements 
  * Modded crossbows/bows are supported
    * Some of them may not be due to some modded crossbows being designed for players. 
  * Improved Archer logic
  * Archers now don't glitch out if their target disappears.
* Fixed children you are carrying disappearing on disconnect.
* Fixed compatibility with Create: Clockware Augments and potentially other mods.
* Fixed villagers being stuck in doors
* Fixed villagers getting stuck on their way to a bed

# 7.7.32-beta.2

* Generic mprovements to floor system, should be more reliable
* Change tooltip formatting
* Improved Ground Floor detection
* Fixed wrong building labelling

# 7.7.32

* Fixed Graveyard data loss issue
* Fixed bug.

# 7.7.31-beta.1

* Completely reworked MCA's building system to better support multi-floor and irregular buildings.
* Buildings can now have multiple floors and basements.
* Rooms inside the same building are now detected separately, allowing different room types throughout one building.
* Added a **Main Room** system, allowing other rooms in the same building to share building types (such as multi-floor inns).
* Improved building scanning for stairs, ladders, trapdoors, doors, fence gates, furniture, and unusual layouts.
* Buildings can now be expanded with additional floors, basements, and connected sections.
* Reworked the **Blueprint Map**.

  * Rooms and buildings now show their actual shape instead of simple rectangles.
  * Added better floor handling, highlighting, icons, and tooltips.
* Existing MCA 1.21.1 buildings are automatically migrated to the new system.
* Improved building rescanning and editing so room and floor changes are preserved more reliably.
* Lots of fixes and internal improvements to building detection.
* Please report any issues on the GitHub Issues page or Discord, and remember that backing up your world is always recommended for beta versions.

# 7.7.31

## ChatAI context

* Added a new **ChatAI Context Editor** for giving AI villagers persistent information about themselves, the player, their village, and the world.

  * Open it with `/mca chatAI context`.
  * The editor automatically targets the **nearest MCA villager** for the Villager tab and the nearest relevant village for the Village tab.
  * Changes are saved when you switch tabs or close the screen.
  * Context entries can be up to 4096 characters.
  * By default, editing requires permission level **3**. The single-player world owner can always use it.
  * Server owners can change this with `villagerChatAIContextPermissionLevel`.

### How to use the context tabs

* **Villager** - information that belongs only to the selected/nearest villager.

  * Good for personality details, history, secrets, goals, memories, habits, or a custom role.
  * Example: `You used to be a travelling cartographer. You are fascinated by ruined structures and distrust pillagers.`
  * Villagers now receive a small randomly generated background automatically if they do not already have one.

* **Player** - information AI villagers should know specifically about the player using the editor.

  * Good for roleplay identity, titles, relationships, important past events, or facts that villagers should consistently remember.
  * Example: `John is the founder of this settlement and prefers being addressed as Mayor.`

* **Village** - shared information about the current village.

  * Every AI villager in that village can use this context.
  * Good for settlement history, local rules, rivalries, landmarks, disasters, traditions, or ongoing events.
  * Example: `Oakvale was rebuilt after a raid. The old watchtower north of town is considered haunted.`

* **World** - global context and instructions shared by AI villagers everywhere.

  * Use this for information or behaviour that should apply across the entire world, rather than to one villager, player, or village.
  * Good for custom world lore, modpacks, server settings, roleplay rules, factions, historical events, or defining how villagers should generally behave.
  * Example: `This world is a frozen post-apocalyptic kingdom. Villagers treat redstone technology as ancient machinery and never mention the real world.`
  * The World tab controls MCA's global ChatAI system prompt, so anything written here can influence every AI villager.
  * For information specific to one character or location, use the **Villager**, **Player**, or **Village** tabs instead.

The effective AI context is layered together as **World → Villager → Player → Village**, alongside MCA's normal personality, traits, relationships, environment, and other conversation information.

## Villagers

* Added more varied automatically generated backgrounds for AI villagers, including personal history, skills, habits, preferences, keepsakes, goals, and beliefs.
* Improved **Villager ↔ Zombie Villager conversion**.

  * MCA identity and persistent data are preserved more reliably through infection and curing.
  * ChatAI villager context is preserved through conversion.
  * Conversion behaviour now avoids several UUID/data-transfer edge cases.

## Pathfinding

* Improved ladder/climbable pathfinding performance.
* Fixed villagers oscillating or behaving erratically while using ladders.
* Simplified ladder node handling and reduced unnecessary pathfinding work.

## Skin Library

* Fixed Library authentication in sandboxed environments.
* Improved the Library login/authentication flow.
* Improved Library Editor performance and internal loading behaviour.
* Added paging improvements for submissions and likes.
* Improved profession-name fallbacks.
* Fixed blacklist handling.

## Mod compatibility

* Fixed compatibility with **Smarter Farmers** and some other mods.
* Additional internal compatibility and cleanup work.


# 7.7.30

* Improved Ladder navigation.
* Fixed crash with archers being on horses.

# 7.7.29

* Synced patreon supporters
* Added modded villages support for Destiny Screens
  * Any structure which contains the minecraft villages tag or contains the name village is present
  * Hovering over the Destiny screen gives you the mod it's coming from! 

# 7.7.28

* Fixed villagers crowding around occupied beds / behaving weird.
  * Existing affected villagers may need Locations -> Home set again, or the affected beds broken and replaced.

# 7.7.27

* Villagers can now recognise ladder nodes and climb and descend them, even when they're following you!
  * Previously was only in the alpha version.

# 7.7.26

* Minor changes to gifts

# 7.7.25

* Bouquets (flowers) can now be treated as gifts to your partner! (Thanks tranthienlong675!)
* EMF support has been added

# 7.7.24

* Bug fixes/Internal improvements
* Port of 1.20.1 beta updates to 1.21.1
  * Iris Brightness Colour
  * Increased eye colour vividness
  * Mourning system has been overhauled, should be way more reliable
  * Fix Presets not rendering the correct comparison NPC visual snapshots.
  * Improved Fishing Task
  * Stopped defineId warning spam in logs

# 7.7.23

* Properly fixed Library preview corrupted model issue - This was a result of having Advanced Hair.
* Fixed a very specific crash in the Library.
* Added support for modded water, which broke pathfinding
* Entities properly avoid specially collision shaped blocks such as lanterns
* Entities shouldn't get stuck in doors and open them repeatedly.

# 7.7.22

* Fixed Rare Crash
* Fixed Library Preview rare corruption issue.
* Improved guard enemy reaction interval with no performance loss.

# 7.7.21

* Fixed Villagers not being able to get through doors cause of their width.

# 7.7.20

* Fixed Rumours not working and throwing an error.
* Fixed villager name changes not applying
* Fixed typo in pastries.json which caused an error

# 7.7.19

* Fixed MCA Debug Editor breaking when editing a character while it is sitting down. 

# 7.7.18

Initial Release

* Added Sirben female noises, thanks mintymacaron!
* Improved guard behavior when players attack villagers.
    * Guards now keep chasing attackers long enough to deliver their warning hits.
    * Guards now warn, attack, and pardon more consistently based on the player's warning level.
    * Guard warning dialogue no longer stacks with the normal "ouch" dialogue on the same hit.
* Improved archer guards in combat.
    * Archers now draw and fire bows more reliably.
    * Archer arrows should no longer be blocked by normal hurt immunity during fast combat.
    * Left-handed villagers still look left-handed, while bows and weapons stay in the correct hand for Minecraft's
      combat checks.
* Guards without a home village can now wander instead of standing idle.
* Villagers and guards can now visibly eat food to recover health when they are safe and out of combat.
* Improved villager movement around awkward decorative blocks such as lanterns, which could previously confuse
  pathfinding.
    * Added a new MCA pathfinding tag so modpacks and addons can mark custom blocks with unusual collision shapes.
    * Added config options for extra collision checks while villagers pathfind.
    * The broader collision-check option is off by default, but can help modpacks with many custom block shapes.
* Fixed `bountyHunterInterval <= 0` crashing
* Fixed some mods breaking lighting rituals on fire.

# 7.7.18-beta.10

* Improved smart selection filtering in the polymorph UI: the generic **House** option is automatically filtered out if
  **Big House** is also matched, preventing unnecessary choice prompts when scanning.
* Empty icons don't render as graveyard anymore, House option now has an icon.
* Improved building removal logic.

# 7.7.18-beta.9

* The **Ride Mount** button on the villager interaction screen now changes to **Dismount** if the villager is riding
  something, making it easy to get them down.
* Fixed a bug on dedicated servers where changing a villager's mood, infection, traits, personality, or relationship
  hearts in the editor wouldn't save.
* Improved how villager skins and clothing registries are loaded behind the scenes to be cleaner and more flexible.

* Added a **Music Store** building.
    * Villagers can now visit the Music Store when they are feeling sad.
    * This helps raise their happiness, similar to how the inn works.

* Improved overlapping building detection.
    * When multiple building structures overlap, you can now choose which one should be used.

* Improved villager AI performance.
    * Villagers now do less unnecessary work every tick.
    * Large villages should have fewer lag spikes and smoother server performance.
    * Guard enemy scans are now cheaper, running only for villagers actively guarding, following a player, or fighting (
      non-combat villagers skip this scan entirely to save performance).
    * Villagers are less likely to waste pathfinding work when moving around the village.
    * Villagers should no longer forget homes or jobs just because a path search briefly failed.
    * Equipment checks for guards and archers are now cached, reducing repeated work.
    * Villager health bonus updates are now cached instead of being recalculated every tick.

* Fixed an issue where some villager movement state updates were running far more often than intended.
* Fixed excessive repeated max-health modifier updates on villagers.
* Fixed some expensive villager walking logic that could retry too many times in one tick by adding a retry cooldown
  after failed attempts.

# 7.7.18-beta.8

* Villagers should stop floating in passenger seats such as boats.
* Baby nametags are correctly adjusted
* Villagers should be able to ride any entity that is rideable, including modded entities.
* Fix Mood, Infection Progress, and hearts not being editable due to recent modifications.

# 7.7.18-beta.7

* Villagers should stop having their trades reset.
* Backported pathfinding maluses and pathfinding distance fixes.
* Please report any issues on the GitHub Issues page or the Discord server, backing up your world is always recommended!

# 7.7.18-beta.6

* Removed old Head category from Destiny Screen.
* Fixed eye layers rendering when you're invisible.
* Added a NO_AGING trait ("No Aging") that prevents villagers from automatically growing up or aging over time. This
  trait has a spawn chance of 0% and is only accessible/configurable via the Villager Editor (MCA Debug Book/Item).

# 7.7.18-beta.5

* Added a configuration option to choose the headstone/grave type spawned when a villager dies.
* Fixed multiplayer issues when editing villagers and loading custom skin data.
* Internal networking changes to hopefully make multiplayer work properly.
    * As a result, generally especially in multiplayer sessions, UI changes are faster.
* Fixed library clothing previews hiding legacy hair.
* Selecting clothing generally or picking an outfit no longer hides hair.
    * This was done initially because of the new hair system, however, if the hair overlaps with your character, you can
      just select the bald hair option
      in the hair screen.
* Prevented babies, children, and non-spouse relatives from flirting, kissing, or accepting romantic items (bouquets,
  engagement rings).
* Age-locked the `Flirty` personality so it cannot be assigned to babies, toddlers, or children.
* Added personality re-randomization when villagers age up to allow true character development and natural trait
  changes.
    *
        - So children will change their personality.
* Added an INFERTILE trait, villagers now have a chance to be infertile.
    * If you'd like to remove the trait, you can do so in the MCA Debug Book.
* Experimental JourneyMap compatibility.
* Unknown trait doesn't show up anymore.
* Spouses no longer count as biologically related.
* Fixed `building_types` block tag resolution — tags like `#minecraft:candles` and `#minecraft:water` now correctly
  match blocks during building scans.
    * Previously, all data-pack block tags were silently ignored.
    * For datapacks, you can now add in all tags including fluids!

# 7.7.18-beta.4

* Backports/fixes from 26.1.2
* Guards now fight while you're following them. [BRAND NEW]
* Fixed the clothing picker in the editor crashing on a server.
* Fixed library.
* Fixed spouse lookup for online players and made villager textures render properly.
* Added configurable guards and archer equipment levels.
* Added the AI system prompt fuse option for endpoints that do not support a separate system role.
* Tombstones are now more resistant to explosions.
* Minimaps now support MCA villagers (no more empty squares).

# 7.7.18-beta.3

* Fixed player hitbox scaling.
* Player size changes now update more reliably after joining or editing a player.
* Internal improvements.

# 7.7.18-beta.2

* Fixed selecting clothes in the editor resetting hair to bald
* Small improvements.

# 7.7.18-beta.1

* Backup your world before using.
* Beta release of the 1.21.1 content backport from 26.1.2
* Added generated crib resources and datagen-backed recipes, advancements, and item models
* Added updated skin, face, hair style, layered hair, and eye customization resources
* Added generated eye texture cache clearing on resource reload
* Added player hitbox scaling based on MCA player size and width (`scalePlayerHitboxWithSizeAndWidth`, disabled by
  default)
* Added `/mca-admin overrideVillageRequirements <target> <value>` for bypassing village rank requirements
* Fixed Destiny teleportation failing silently when no valid destination is found
* Fixed Destiny teleportation using invalid or out-of-bounds destinations
* Fixed MCA player data refresh and cache handling for renderer and scaling updates
* Fixed village requirement override data being saved, loaded, and applied to rank checks

# 7.7.17

* Fixed destiny status not being saved reliably
* Fixed Hair buttons such as previous, next, or random making you bald.

# 7.7.16

* Fixed Sirben shaders.

# 7.7.15

* More pathfinding improvements, NPC's should now properly pathfind to their beds without getting stuck,
    * If they get stuck, increase villagerPathfindingDistance

# 7.7.14

* Fix pathfinding again

# 7.7.13

* Iron golems no longer attack regular MCA villagers
* Guards detect threats from further away and use entity tags such as `#minecraft:undead` for targeting
* Villagers now defend themselves when outside their village border
* Villagers no longer sleep, eat, greet, or interact while in combat
* Villagers now walk to a spot next to their bed instead of the bed block
* Added a config option to disable guide books from advancements (`giveAdvancementBooks`)
* Added a config option for villager pathfinding distance (`villagerPathfindingDistance`, default 192)

# 7.7.12

* Fixed golden apple on cure being consumed twice
* Fixed baby item sent to oblivion on drop
* Fixed adopting children not always updating parents
* Fixed doors not always getting closed
* Trades are no longer reshuffled when switching workplace but not profession
* Archers now use bows even when not on duty
* Fixed sleeping offset when using villager model
* Added textures for adventurer and cultist in Squidward mode
* Fixed various crashes
* Fixed missing names for villagers spawned by spawn egg
* Fixed cultist trades

# 7.7.11

* Fixed villager tracker search

# 7.7.10

* Improves family tree search
* Fixes mail inbox loading

# 7.7.9

* Fixed crashes

# 7.7.8

* Villagers joined via inn now have random region names
* Added Easy Anvil compat

# 7.7.7

* Synced translations
* Updated TTS server URL in config

# 7.7.6

* Fixed issues with config (Thanks pau101!)
* Synced translations
* Fixed camera eye adjustment when using the player model

# 7.7.5

* Fixed MCA AI auth

# 7.7.4

* Fixed root advancement

# 7.7.3

* Fixed a crash on dedicated servers

# 7.7.2

* Fixed crashes (Thanks alfuwu!)
* Fixed color blind shader loading

# 7.7.0

* Ported to 1.21.1

# 7.6.10

* Maybe fixed empty villages on pre-generated worlds (Thanks SlayerTheChikken!)

# 7.6.8/9

* Fixed a crash with llm command parsing

# 7.6.7

* Fixed a crash with The Aether
* Added missing tombstone loot tables and fixed particle textures
* Increased twin chance to 5%

# 7.6.6

* Allow tripplets, quadruplets, quintuplets, and beyond
* Fixed a crash in the skin editor
* Disabled guard teleportation by default again
* Added experimental support for commands via ChatAI (`villagerChatAIUseTools` in the config, will react to trading, go
  home, stay here, ...) (Thanks AdrisJ6 and Player2!)

# 7.6.5

* Fixed a crash

# 7.6.4

* Rose gold does no longer classify as gold, interfering with recipes
* Fixed some GUI crashes
* Fixed deaths counting sometimes twice (two mails, double hearts, ...)
* ChatAI related stuff:
    * Added better integration
      with [Player2](https://github.com/Luke100000/minecraft-comes-alive/wiki/GPT3-based-conversations#Player2)
    * Villager no longer starts to yap when you mention a fraction of their name
    * Villagers will now try to respond in your selected language by default
* TTS related stuff (https://github.com/Luke100000/minecraft-comes-alive/wiki/TTS):
    * Added realtime TTS (experimental, worse quality, less languages, but works together with the ChatAI)
    * Added TTS support for ElevenLabs (thanks BinaryGun951!) (Requires an ElevenLabs API key!)

# 7.6.3

* Turned villager teleportation back on by default
* Fixed spawn group causing issues with some sound mods
* Modded jobless traders now show the trade button

# 7.6.2

* Fixed crash on Turkish locale
* Fixed Cribs crashing on wood compat mods
* Fixed glowing villagers being visible
* Fixed crash when using structure tags in destiny

# 7.6.1

* Fixed crash on Forge

# 7.6.0

* Added cribs, a lot of cribs, in all colors and woods
* Some gift registry updates
* Destiny now supports structure tags
* Fixed compatibility issues with Productive Bees
* Renamed names data dir to avoid conflicts

# 7.5.22

* Fixed Library Auth once again.
* Fixed Steve skins being converted to Steve skins again.

# 7.5.21

* Fixed Library Auth when updating from older version

# 7.5.20

* Fixed Library Auth

# 7.5.19

* Fixed trait shaders
* Rose gold dust is no longer part of the gold dust group to remove conflicts
* Fixed incompatibility with Productive Bees
* Added experimental long term memory to ChatAI
* Hopefully fixed crashes
* Villagers no longer grieve at single graves
* Villager can now glow while invisible
* You can now whistle villagers when they sit in vehicles
* Height now affects Hemoglobin levels
* Villagers no longer jump in front of gates

# 7.5.18

* Updated contributor book
* Fixed ReaperSpawner eating all your CPU

# 7.5.17

* Now its compatible with Cobblemon!
* Fixed TTS again!

# 7.5.16

* Fixed issues with building jars

# 7.5.15

* Merged [Inworld integration](https://github.com/Luke100000/minecraft-comes-alive/wiki/GPT3-based-conversations)
  branch (thanks CSCMe!)
* Fixed incompatibility with Cobblemon (thanks Apion!)
* Fixed AI issues with Grim Reapers, causing him to go much higher than intended
* Fixed issues when using Arabic numerals
* Fixed crashes when using TTS
* Fixed Inn spamming adventurers
* Probably fixed deadlocks related to SpawnQueue and ReaperSpawner
* Fixed incompatibility with AutoTranslation and related mods

# 7.5.14

* TTS language is now detected automatically

# 7.5.13

* Updated chatAI to v2
    * See https://github.com/Luke100000/minecraft-comes-alive/wiki/GPT3-based-conversations
    * Older versions will no longer work, technical reasons
* Added TTS v2
    * See https://github.com/Luke100000/minecraft-comes-alive/wiki/TTS

# 7.5.12

* Fixed various smaller issues
* Personalities now have a few more phrases
* Fixed harvest task not dropping items
* Set workplace no longer messes up trades

# 7.5.11

* Fixed a crash

# 7.5.10

* Fixed data loading issues on systems with locales having non-western digits.
* Villagers no longer harvest blocks in claimed regions
* Added support for Let's Do Bakery
* Fixed root advancement to appear on world load
* Fixed villager marriage limit math
* You can no longer restrict bells or gravestones, causing them to get stuck
* Vanilla player models no longer modify your eye height
* Player eye height now automatically refreshes on world join and editor changes
* The editor now tells you if an incompatible mod disabled custom models
* Removed vanilla mechanics for turning villagers into zombie villagers as this causes undefined behavior
* Added HSV hair color option to editor
* Added loot tables in case mods rely on them and let zombie villagers drop some flesh

# 7.5.9

* Wrong procreation cooldown on new worlds

# 7.5.8

* AI performance improvements
* Dropped babies in the inventory no longer end up in the backrooms
* Inverted marriage slider as this is more what people expect
* Fixed large players receiving damage on the ceiling
* Married adventurers no longer despawn
* Added a procreation cooldown (3 in-game days by default)
* Added attack-text cooldown
* Fixed trait influenced gender preferences
* Added gender override config flag for players

# 7.5.7

* Fixed a crash

# 7.5.6

* Added missing loot tables for some headstones

# 7.5.5

* Fixed server crash

# 7.5.4

* Removed size requirements of blueprint buildings
* Restored C2ME compatibility
* Fixed drunk behavior at fence gates when smart fence AI is disabled (which it is by default)
* Fixed marriage slider not being saved
* Fixed fallback translations on 1.19.4+
* Added morph to the list of don't-render-custom-arms-when-installed list
* You can no longer squish babies on the ceiling
* Archers can now equip crossbows
* The camera height is now correct
* Added the ancient city as a rumor and starting location
* Female cultists now also wear robes
* Skin library now has...
    * Much less data transfer
    * A report system
    * Filter buttons for hair and clothing
    * Hopefully less connection issues thanks to a dedicated domain
    * Global skins now actually work

# 7.5.3

* Ported to 1.20
* Invalid skins are now hidden by default in the Skin Library
* Added even more sanity checks when uploading stuff
* Fixed father/mother at baby item not always being correct

# 7.5.2

* Removed gold dust
* Added compression to skin library networking
* Skin Editor will now reject most invalid skins
    * Existing invalid skins are marked
* Changing workspace will rebuild trades

# 7.5.1

* Fixed a critical performance issue when childrens are stuck in a wall
* Disabled smarter door AI (which can open gates) by default due to reports of villagers not closing the door
* Added a few config flags for customizing the destiny screen

# 7.5.0

* Added experimental Skin library, editor, and uploader
* Added civil registry, a log writing down all events in a village
* Added the villager tracker, a compass being able to track the last known position of villagers
* Fixed baby growth command
* Move state and infection status are no longer on the gravestone
* Fixed hugging being restricted to adults
* Decreased tombstone text render distance to tackle lag

# 7.4.9

* Added compat with Chunks fade in

# 7.4.8

* Fixed a crash
* Enabled toddler clothes
* Extended Sirben lore
* 1.19.3+ chiseled bookshelves now support MCA books
* Golden apples can now cure children
    * Using an apple on non-infected villagers will work as a gift now
* Fixed compatibility with Custom Trading Screen
* Added `fractionOfVanillaZombies` Config flag
* Added `overwriteAllZombiesWithZombieVillagers` Config flag
* Fixed a few purple uninitialized skin bois
* Fixed "monster" advancement

# 7.4.7

* Fixed villagers not spawning
* Fixed not being invisible while in destiny
* Fixed a crash when telling stories in certain modded environments
* Syned translations

# 7.4.6

* Added optional AI voice acting
* Fixed reaction when lactose intolerant
* Graveyards now print the minimum requirements correctly
* Fixed some configs not being synced properly from the server
* Improved whistle on sleeping villagers
* Restricted buildings no longer increase (visual) max population
* You can now set the home properly when changing the village
* Adventurers no longer move in
* Cooldown for being hurt messages
* Added rumors, destiny, and spawning to threads, decreasing lag and potentially fixing some timeouts
* Added Armourers Workshop compatibility

# 7.4.5

* Fixed blueprint again
* Fixed babbling babies on dedicated servers
* Fixed AI not always responding

# 7.4.4

* Fixed missing skin color on hands
* Fixed blueprint on dedicated servers

# 7.4.3

* Fixed crash when villagers have friends lol

# 7.4.2

* Fixed invalid task
* Player in destiny now become invisible instead of spectator
* Decreased village merging radius
* Graveyards with only 1 or 2 headstones are not shown on the map anymore
* Improved setting work place

# 7.4.1

* Improved AI and interaction times
* Villager will now be audible to all (nearby) players
* Villager can now speak to you while following or staying
* Improved compatibility with some datapacks
* Asking to go home now disabling following/staying
* Improved and fixed set home, restricted homes, blueprint home sync and go home
* Made all chances in the Config floats
* Added nameTagDistance to control range of name-tags
* Fixed Armor rendering issue
* Fixed server crash when trying to eat something with status effects
* Improved harvesting task
* Fixed Sirben having the voice of god
* Fixed config crash errors not being printed
* Fixed compatibility with First Person mod and co
* Fixed babies speaking fluent english

# 7.4.0

* Added AI benefits for patrons

# 7.4.0 rc 4

* Fixed placing babies

# 7.4.0 rc 3

* Fixed GPT3 AI on dedicated servers
* AI now has a sense of biome, weather and daytime
* Fixed crash on 1.19.3
* Fixed a lag spike and improved overall village performance
* Synced Patrons list
* Fixed wrong baby name when placing from creative
* Fixed 1.19.3 on Forge

# 7.4.0 rc 1, 2

* Simplified Villages
    * Villager no longer rely on a village to find a home
    * Buildings are no longer required and automatic scanning is disabled by default
        * Frees a bit of CPU
        * This can be toggled in the blueprint
        * Manual tagging is possible too for more control
    * Buildings do however grant buffs and upgrades to the community, boosting the mood and enhancing guards armor
* Added special vision for Sirbens
* Added PTG-3 based villager chat AI
    * Enable in Config
    * Speak their name once to start a conversation
* Added more phrases
    * Especially if you are a parent
* Fewer crashes when crippling the Config
* Improved dialogues
    * Player Gender
    * Added Greeting back
    * Villager no longer welcome you if you are a Mayor or Monarch
* Staff of Life now has 10 uses instead of 5
* Fixed armor texture on female players
* Fixed performance issue related to villager renderer
* Fixed Turkish locale issues again
* You can now start a village with a room (e.g. underground)
* Added more phrases
* Fixed villagers using the steve second layer
* Villager can now open gates
* Villager now prefer paths and dislike stepping on grass (potential unstable)
* Improved grieving
    * Villager will grieve when a close villager dies
    * Villager will also grieve once a week at a graveyard
* Improved taxes
    * Tax items can now be configured
* Fixed graveyards disappearing
* Villager with family or friends will now spawn a gravestone if none was found
* Updated most textures to SoyTutta
* Updated and added additional headstones
* Fixed blocked buildings
* Added rock paper scissor dialogue options for children

# 7.3.21

* Added `percentageOfVanillaVillages` as a config value to randomly keep vanilla villages
* Fixed adventurers spawning in unloaded chunk
* Fixed crash when disabling MCA player model
* Added tooltip to editor to avoid confusion when choosing vanilla model
* Fixed players also having randomly colored hair
* Several Changes to the Naming systems in MCA
    * Player Naming has been fixed and works properly, much like how /nickname systems work (If you have an existing
      custom name, MCA will use that instead)
    * It is no longer possible to have a whitespace/empty name, and multiple safeguards have been placed to prevent
      exploits.
    * The `Nameless Traveler` code has been removed in favor of the above fix.
* Added a Homosexuality Trait as a possible chance to spawn with
    * This trait cannot be inherited from past/to future generations
    * Having this trait will enforce gender restrictions in Relationship Items and Villagers entering relations with
      those of the same gender
    * Due to this trait being available, some relationship items being gifted may result in `incompatible` responses.
    * In the event of this trait being applied alongside the bisexual trait, the homosexual trait will take priority.
* Added `professionConversionsMap` as a config value, made for mod compatibility
    * Designed to be able to use clothing from another profession, if your mod does not supply any to us
    * Example: You can make a Butcher wear Armorer's clothing, or villagers wear a certain professions clothing by
      default.
    * Only Adult clothing is used in this, baby and child clothing remains unchanged.
* Added `playerRendererBlacklist` to disable certain render elements of the player model if certain mods are present
    * Supported Values: `arms`, `left_arm`, `right_arm`, `all`, `block_player`, `block_villager`
* Fixed #373 (Gamemode being switched before user finishes destiny)
    * Should also resolve the falling-through-world issue
* Fixed #239, #368 (Compatibility Fix for older Spectrum Versions)
* Added `villagerInteractionItemBlacklist` to limit certain items from being used to interact with MCA villagers
    * By default, buckets are included to resolve Issue #273
* Added command to convert vanilla villager within range
* Fixed a possible crash when trying to edit a villager with an empty name; should now give it a random name instead
* The `canBeAttractedTo` checks for a Player/Villager relationship now properly respect traits
    * IE the same logic that is used for villagers now also applies to players
* Added `shaderLocationsMap` to allow specifying custom shaders dependent on traits
    * If the camera entity has the specified trait, it'll apply the shader, and remove it when the current camera entity
      does not.
    * Requires `enablePlayerShaders` to be true to utilize this feature
* Added functionality for `Lactose Intolerance`
    * Applies a Poison effect after usage, similar to if a spider eye were consumed
* Traits that are not meant to be equipped by players will no longer be seen in the Editor or Destiny Screen
    * This can be bypassed via the `bypassTraitRestrictions` setting

# 7.3.20

* Added backwards compatibility for 1.16.5 and 1.17.1, to align with the EOL of 1.19.0 and 1.19.1
    * 1.19.0, 1.19.1, 1.17.1, and 1.16.5 are now officially considered EOL, and users should upgrade to retain support
* You can no longer set the home of a villager who is either there temporarily or does not require a home
* Fixed trades
* Fixed equipment dropping
* Fixed arms being funky in multiplayer

# 7.3.19

* Official Support has been added for the Quilt ModLoader (Requires QSL + Quilted Fabric API)
* Added `villagerDimensionBlacklist`, modded villager whitelists, and `allowedSpawnReasons` as new config options
    * Advanced Usage Only, tampering can lead to tears :(
* Multiple Build Script adjustments to align with universal packaging + full automation
* Fixed some wrong relationships on older worlds

# 7.3.18

* Fabric and Forge are now packaged as one universal jar file
* Fixed trait inheritance change
* Fixed updating villager name not reflecting change in Blueprint
* Fixed profession name in Waila etc
* Fixed outdated infection book

# 7.3.17

* Fixed an issue with the Bone Meal Check in `HarvestingTask` not taking into account modded items
* Fixed an issue relating to a mismatched slot checked when a villager is left-handed and `HarvestingTask#bonemealCrop`
  was ran
* Rewritten `HarvestingTask#plantSeed` to allow modded plants to be properly planted, if specified in
  the `villager_plantable` tag and a valid `BlockItem`
    * This also fixes pumpkin and melon seeds not properly planting, despite being in the tag
* Added a `minBuildingSize` as a counterpart to the previously implemented `maxBuildingSize` config option
    * I'm not sure why someone wanted this, but...ok.
* Editor Screen Paperdoll models will now follow your mouse, just like how the Inventory Screen behaves

# 7.3.16

* Fixed wrong pitch for babies
* Pitch slowly increases with age
* Fixed inconsistencies in relationship data with the Matchmaker's Ring
    * Resolves cases of incest + Added `canBeAttractedTo` check support
* Fixed a missing `getGender` check in creating a player's Family Tree entry
* Fixed enchantments glint on villagers
* Fixed using mca villager spawn eggs on mca villagers
* Fixed Sneak-Interactions with mca villagers
    * Should now open trades on applicable villagers
    * Villagers that are Jobless will disagree with the proper sound effect
* Fixed silent sound effect compatibility with Celebrate Sounds

# 7.3.15

* Fixed multiple rendering issues that were causing invisibility to not work on Villagers
    * Also applies to players using the custom villager model
* Added a `villagerRestockNotification` config option
    * If enabled, will notify anyone in a villager's home village when a trade restock occurs
* Undo the magical edit made to the failing villager state (ERR_EASTER_EGG_FLUKE)
* Modified the Gift Satisfaction for ranged weapons to based off the range instead of a static `15`
* Added the Angry and Celebratory Voice Lines for Villagers when using MCA voices
* Added a `showNotificationsAsChat` config option to toggle villager notification style
    * If true, the normal action bar notifications will instead show in chat.
* Added preliminary/supplementary data for 7.4.0 content
* Misc. Build Pipeline cleanups
* Fixed mail notification
* Fixed offline players not receiving letter of condolence
* Villagers are no longer pissed when killing a Zombie Villager
* Zombie Villagers without any family won't be buried
* Infected villagers being killed by a zombie no longer duplicate their inventory
* Infection now lasts longer
* Adventurers with high hearts may stay without asking
* Mood slowly change on its own, with slight tendency towards neutral
* Fixed `getGender` checks for PlayerSaveData (Now should properly be reflected!)
* Villagers have a voice pitch gene

# 7.3.14

* Fixed a crash that can occur when leaving a villager's name in the editor empty when switching tabs
* Modified a failing villager state into something more...magical ;)

# 7.3.13

* Added Support for 1.19.1
* Sneaking + Interacting with a villager with the editor item will now open their inventory!
* Added Left-Handed Trait as a possible chance to spawn with
    * This trait can be inherited from past/to future generations
    * Having this trait will change their dominant hand in most tasks to be their left hand (Known to the player as the
      off-hand slot)
    * Some examples of this include Work Tasks, EquipmentSet's, and Melee Attacks (For Equipment, if a preset already
      uses both hands, it'll remain unchanged.)
    * Given Minecraft was never intended to support this type of gameplay, further tuning may be required in a future
      update.

# 7.3.11/7.3.12

* Misc. Patches for 1.18.2 and 1.19 Dependencies (1.18.2 officially identifies as LTS now!)
* Added `innArrivalNotification` config setting, for notifying players in the village that a new traveller has arrived!
* Added a Night Owl schedule, in which Cultist's and Outlaws have a chance to use, based on the `nightOwlChance` config
  setting (Default: 50% Chance)
    * Enable `allowAnyNightOwl` to be able to apply this same chance to other professions
    * Guard's will also now use `nightOwlChance` instead of using a random boolean to determine their schedule (Meaning
      if you want more guards at night, increase `nightOwlChance`)
* Added a Bisexuality Trait as a possible chance to spawn with
    * This trait cannot be inherited from past/to future generations
    * Having this trait will bypass gender restrictions in Relationship Items and Villagers entering relations with
      those of the same gender
    * Due to this trait being available, some relationship items being gifted may result in `incompatible` responses.

# 7.3.10

* Fixed Villager Fate achievements (Happy hunting!)
* Added an achievement for dropping a baby? (There's more to this right?!)

# 7.3.9

* You can no longer trade with archers
* Fixed crash in blueprint
* Fixed villager following you after trade
* Fixed villagers not working when previously told to stay
* Fixed harvesting tasks not always harvesting
* Added phrases for working
* Villager no longer work when panicking
* Villager can heal faster when eating

# 7.3.8

* Fixed forge server
* Villager no longer make surprise sounds while trading
* Fixed staying and following commands causing high CPU usage
    * Panicking staying villagers will now run
        * They will not return to original point yet, will be fixed in guards-update
* Fixed issues when server and client have different java versions

# 7.3.7

* Fixed server crashing
* Fixed some sounds not triggering
* Enabled voices by default
* Gave sirben more personality

# 7.3.6

* Finished sounds
    * Normalized and denoised existing ones
    * Added trading, hurt, snoring, and coughing
    * Added sounds for females
* Reputation is now the sum of all hearts
    * Reputation has been renamed to hearts
* Villages with less than 3 (configurable) buildings are now considered settlements
    * They will not trigger the enter-village notification
* Children now grow up in 16 days instead of 8 (configurable)
* Babies no longer greet you
* Added rose gold dust recipe and therefore a way to obtain rose gold
    * Removed rose gold ore
* Being in a relationship helps for some interactions
* A higher villager levels decreases infection rate
* Fixed a few minor bugs
* If you hit a villager, it will no longer follow you
* Fixed armor texture on villagers

# 7.3.5

* Added potion of femininity/masculinity
* Fixed promised villager marrying
* Fixed black hair issue
* Removed duplicate jobless skins
* Adventurers no longer claim beds
* Adventurers no longer complain about too crowded places
* Adventurers now actually charge you when hiring them
* Hopefully fixed Stuck-in-spectator mode bugs
* Added fully vanilla mode to player model selection
* Added a hint to the limited `/mca editor`
* Reduced which villagers are converted to support mods (Easy Villagers)
    * E.g. Igloo will have vanilla villagers now, for technical reasons
* Less mca baby zombie villagers
* Fixed apologizing to villagers after hit
* Made interactions easier, except for stories if you are lying
* Made bounty hunters more rare

# 7.3.4

* Engagement rings now set the relationship to engaged
    * Engaged villagers won't marry someone else
* Gifting a bouquet prevents villagers from marrying other villagers
* More config for inn spawning behavior
* Added (deceased) father and mother for all spawned villagers
* Fixed compatibility issues with Origins mod
* Added rainbow trait
* Hair color now blends when color is gifted again
* 2% of villagers dye their hair (configurable)

# 7.3.3

* Parents with same gender are now properly registered

# 7.3.2

* Added support for 1.19
* Added support for advancements tied to fate
* Added Adventurers
    * Spawn twice a day at inns
    * Despawn after 2 days
    * Can trade, be hired and asked to stay
* Villager now chooses the best equipment
* Added more eye variants
* Fixed zombies not always using zombie clothing
* Villager on fire will now burn their clothes
* The Sirben cult appeared
* Added 50.000 names from 55 different countries
    * Config option available to use modern USA names only
* Destiny now sets spawn location
* The /mca editor has been replaced by a limited version (configurable) to prefer comb and needle and string items
* You can now start a village without villagers using the blueprint

# 7.3.1

* Traders now spawn in Inns
* Added comb to modify the hairstyle of villagers and players
* Added needle and thread to modify clothes of villagers and players
* Fixed advancements and book rewards
* Improved name distribution
* Marriage and Birth notifications are now only printed within the village boundaries, or when being friends
* Added config flag to disable boobs
* Added support for Immersive Weathering
* Fixed a few crashes
* Taxes are now once a week
* Fixed performance issue
* Fixed persistent zombie villagers despawning

# 7.3.0

* Updated translations
* Fixed crash on dedicated server when picking up children
* Cleaned up config, added link to config wiki
* Villager can no longer plant modded plants to remove a crash
* Fixed a few crashes

# 7.3.0 alpha 3

* Switched to an injected based player model to hopefully improve mod support
* Using the Player model now makes use of size and gender
* Females are now in average 5% shorter than males
* You can now choose between player and villager model in the destiny screen
* Fixed modded profession being naked
* Fixed massive family crashing whistle
* Fixed root advancement
* Fixed Gifting advancements
* Fixed missing riding phrase
* Fixed duplication issue when villager use bonemeal
* Fixed chore animations
* Added wandering around when no tasks have been found
* Fixed young villagers not holding tools correctly

# 7.3.0 alpha 2

* Fixed Destiny partly working on dedicated servers
* Fixed mod conflicts
* Added clothing and hair selection
* Bounty hunter no longer attack while in creative
* Gifting a golden apple to a child now properly reduces the stack
* Fixed a few wrong buttons
* Added a few more config flags to control destiny, teleportation, and editor access
* Sneaking no longer breaks the model
* Editor offers a button to select player or villager skin
* Fixed issues with resizing window while in editor

# 7.3.0 alpha 1

* Added destiny
    * You are asked to customize the player
    * Then you can choose from a set of spawn location to start your journey
* Massive dialogue overhaul with over 300 new phrases
    * Added Rumor dialogue
    * Added Time specific dialogues
* Grumpy, Gloomy, and Shy personalities

# 7.2.0

* Ported to 1.18.2
* Modded Villager professions now display properly in all mca interfaces
* Fixed incompatibility with eldritch mobs
* Villager get 5 extra hearts per level
* Added config flag to use squidward models
* Fixed sleeping
* Adjusted villager teleportation to be more configurable
* Different ages will now move at different speed
* Genes now affect speed
* Converted villagers will now retain custom nbt data and age
* Fixed inventory disappearing on convert
* Fixed marriage and family tree loss on convert
* Maximum building size and radius are now configurable
* Fixed UI Scaling issues with interaction buttons
* Fixed issues of bounty hunters spawning within villages if your y value is below its bounds
* Added Village Merging
* Fixed villagers struck by lighting
* Added electrified trait
* Increased button widths to better support different languages
* Decrease revenge aggression based on the guards' relation to you
* Added guard target list to config
* Added aborting children by unconventional means
* Updated the Blueprint Interface to appear more cohesive
* Added `/mca-admin forceBuildingType <type>` to force a building's type
* Fixed issues with Chores not working in 1.18.x
* Added modded support to `ChoppingTask` as well as several optimizations
* Mining Speed Multipliers can now effect `ChoppingTask` speed (The original 7 seconds is also configurable)
* Fixed potential crashes when villagers perform Harvesting chores (Planting seeds throwing a NPE)
* Fixed player marriage not saving
* Sneaking before interacting with a villager will now open trading

# 7.1.0

* Ported to 1.18 (And 1.18.1)
* Fixed missing chest tag
* Added baby clothes
* Fixed villagers not fully moving out of the old building

# 7.0.8

* Readded blacksmith functionality
* Fixed scaling-flickering with iguana tweaks
* Added text when trying to assign to invalid buildings
* Improved interaction layout
* Staff of Life can no longer be enchanted
* Fixed chores phrase names
* Command kill no longer counts as murder
* Added config flag to disable name tags
* Fixed log spam regarding invalid bounding boxes
* Fixed issues when assigning family in editor
* Buildings now support modded chests
* Villagers will now use your editor name
* Fixed letter author and creative mode usage
* Strengthened Grim Reaper
* Added mod support for atmospheric, autumity, berry good, buzzier bees, environmental, neopolitan, and upgrade aquatic
* Villager now recognize and estimate the value of every (modded) armor, tool, sword, bow, and food as a gift (accuracy
  not guaranteed)

# 7.0.7

* Experienced villagers no longer become guards
* The king can assign archers and guards at will
* Fixed king rank
* Can no longer pickup teens
* Fixed curing zombie villagers
* Added missing translations
* Added book of supporter
* Fixed gift desaturation not working
* Improved teleportation, especially when following the player
* Fixed the pixel gap of headstones
* Fixed sleeping villagers not waking up when moved around
* Added letter of condolence
* Fixed dimension issues with player and villager data
* Added mail system, used to notify the player about the death of family members
* Glass roofs are now supported
* Added more jobless skins
* Updated translations and fixed wrong variable syntax
* Added some admin commands
* Temporary disabled baby tracker
* You can now trade with family
* Fixed inventory duplication bug
* Fixed deadlock in relation with reaper spawner
* Villager marriages now respect player hearts
* Fixed gifting golden apple not reducing by 1
* Fixed crash when hovering over unmarried villagers marriage-symbol
* Villagers will also update baby time
* Fixed datapack crash on some system locales
* Hopefully fixed stuck-at-sleeping issues after loading world
* Adding a building will also look for graveyards to decrease player confusion

# 7.0.6

* Fixed guards aggression towards mobs
* Fixed profession change not always switching clothes
* Added Family Tree item to search
* Fixed crash
* Fixed reaper summoning on some server

# 7.0.5

* Fixed issue with natural breeding
* Blueprint will now better display vertically stacked buildings
* Villager preview in the editor is now animated
* Fixed wasting charges on already reviving villagers
* Fixed a crash
* Fixed opposite gender bug
* Fixed villager marrying relatives
* Guards now attack mca zombie villagers
* No more sliding baby zombie villagers
* Slightly enhanced village boundary determination
* Fixed uninitialized zombie villager babies
* Fixed flower pots with flowers not being recognized
* Lost babies can now be retrieved by the spouse
* Fixed crash on dedicated server when using randomized baby name
* Village will now interact with each other
* Iron golems will now slap the villager when hit accidentally and then chill
* Guards will now support their citizen and have a custom dialogue when the player is the attacker
* Improved archer AI
* Fixed villager getting stuck in doors
* Guards no longer panic when a raid happens
* A wiped-out village will only send a last, bigger bounty hunter wave
* Added all items to recipe book
* Reworked female villager model
* Fixed a bunch of marriage issues caused on death
* Spouse and parents can now be modified in the villager editor
* Fixed guard spam
* Rank Mayor can now make villagers guards or archers manually
* If the Grim Reaper summoning fails, feedback on why is given
* Villager are now silent by default, configurable
* Villages can now be renamed
* Unlocked King rank

# 7.0.4

* Fixed widow icon
* Player and villager marriage symbol now swapped
* Taxes are initially set to 0%
* Whistle recipe now requires gold instead of rose gold
* Rings are no longer usable as gold ingots
* Fixed a crash related to building detection
* Integrated community re-shaded dna icon
* Added Vegetarian trait
* Fixed missing meat gift phrase
* Replaced names by accurate database of babies born in the US in 2010
* Fixed graves text for formatted names
* Fixed reviving for villager died by height or void
* When adopting, your spouse also becomes your children's mother
* Decreased villager knockback
* Fixed incorrect amount of bounty hunters
* Added two more headstones
* Fixed crash caused by zombie villagers on dedicated servers
* Only player with merchant rank or higher will receive tax notifications
* mca-admin commands no require op permission
* Fixed smaller issues with building recognition
* Automatic building scanning can now be disabled
* Next to Buildings, you can now add more restrictive "rooms" instead in case your build is not recognized otherwise
* Buildings can no longer intersect
* If adding a building fails, a proper error message is now shown
* Updating existing, intersected buildings work now
* Fixed some villagers being confused on where they live
* Fixed outdated translation variables
* Setting the workplace makes them jobless for now, effectively causing them to look for a new job
* You use both matchmaker rings now
* Gifting cake works on every adult married villager
* Buildings can now be marked as restricted, preventing villagers from moving in
* Voice acting is now disabled by default
* Fixed guards on duty randomly looking into the sky when talking to
* Fixed at least one teleporting-away-while-following bug

# 7.0.3

* Attempting to talk to a zombie won't prevent you from performing an action
* Fixed interaction fatigue reset
* Added Interaction and gift analysis
* Overhauled gift desaturation.
    * Hearts reward will decrease, but won't drop below 0.
    * Desaturation uses a configurable exponential curve, slightly favoring awesome stuff.
    * Once a day by default, the villager forgets about the latest gift in the queue
* Fixed "datapack" crash
* Building tasks are now required to advance in ranks
* Removed bed reserving, beds are searched on demand
* Fixed villager-keep-following-you problem
* Fixed greeting AI
* Increase percentage of adult villagers
* Fixed changing clothes of unemployed villagers
* Increased frequency of marriage, births, and guard spawns

# 7.0.2

* Fixed Server crash
* Fixed crash when setting clothes or haircut when playing on a server
* Added config flag to disable voice acting
* Fixed scythe loosing its charge on non-tombstones
* Fixed staff of life charges
* You can no longer adopt adults
* Fixed grown-up message appearing after world join
* Fixed building detection on certain coordinates
* Fixed tall villagers being too tall to live
* Fixed phrases not being translated on dedicated servers
* Synced Translations

# 7.0.1

* Fixed traits syncing issues and chance math
* Fixed translation keys

# 7.0.0

* Giant initial update. This list may have missing parts.
* Added mca villager and zombie villager
* Added genetics, personality, traits, and mood
* Added dialogue engine
    * Ported classic interactions
    * Added adoption
    * Added divorce and divorce papers
* Added enhanced gifting
    * Has a saturation Queue
    * Respects villagers specific needs
* Added wedding ring and engagement ring
* Added Grim Reaper
* Added graves, resurrection, Staff of Life, and the Scythe
* Added guards and archers
* Added blueprint
    * Added village management
    * Added automatic building and village recognition
    * Added initial building types to extend village functions
    * Added rank, task system
* Added taxes
* Added chores
* Added book with enhanced visuals
* Added Advancements
* Added Architecture to support Fabric and Forge
* Added voice acting
* Added initial translations´
