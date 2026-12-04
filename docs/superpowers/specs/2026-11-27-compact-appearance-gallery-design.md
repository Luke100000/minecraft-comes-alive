# Compact Appearance Gallery — Design

Date: 2026-11-27

Status: Option A selected by the user on 2026-11-27. Layout details below are proposed for review before implementation.

## Intent

Make the Minecraft Comes Alive 1.21.1 villager appearance selector feel closer to `dev/1.21.1`: compact, individually readable character portraits, sensible spacing, and understandable navigation. The existing six-column gallery's large dark squares dominate the screen, while its page and preview arrows are easy to confuse.

The affected screen is `VillagerEditorScreen`, with shared calculations in `VillagerEditorGalleryPolicy`. `SkinLibraryScreen` is a separate editor and is outside this change.

## Goals and visual contract

- Show **up to eight borderless portraits in each of two rows** at ordinary GUI widths. Centre each row, including incomplete final rows. Keep a consistent column pitch and an even gap between rows.
- Remove the permanent square/card backgrounds and outlines from clothing, hair, skin, and eye-catalogue choices. The villager models remain the focus.
- Identify selection using a narrow gold underline beneath the selected portrait. Use a restrained neutral underline for hover. Leave unselected, unhovered portraits unframed. Eye portraits use the full preview area without item numbers.
- Keep the search box above a centred `All / Neutral / Female / Male` filter row. Preserve filtering, disabled unavailable filters, current selection, and per-category Back/Library destinations.
- Put the five preview controls on their own centred row, with the same button proportions and spacing as `dev/1.21.1` and descriptive tooltips. Place the clothing-lock control independently, centred above Library.
- Keep one consistent bottom navigation row: **Back | previous / Page N / M / next | Library**. Library appears only for clothing and hair. Page arrows must be visibly distinguishable from rotation arrows.
- On resize or a same-category widget refresh, retain search text, the active filter, and a valid page index; clamp the page after filtering or a change in page capacity. On entering a different category, retain the existing category-initialization behavior.
- Use identical geometry for previews, hover treatment, and clicking. Gallery selection requires a left click in the current item bounds; clicking search, filters, preview controls, or footer must never select a stale hovered item.

## Geometry and responsive behaviour

All measurements are **logical Minecraft GUI pixels**. The policy owns the layout. The screen consumes its positions during `init()` and rendering.

| Region | Proposed dimensions and rhythm |
| --- | --- |
| Outer horizontal inset | 12 px, with centred content |
| Search | Up to 300 px wide, 18 px tall; 8 px top on ordinary-height screens |
| Gender filters | 20 px tall, 8 px below search, with 4 px between buttons |
| Portrait area | Begins 6 px below filters and ends 6 px before preview controls |
| Columns | 8 when width >= 344, 6 when width >= 264, otherwise 4 |
| Horizontal portrait pitch | Up to 40 px, reduced to fit the available width and outer insets |
| Portrait rows | 2 if a pair of at least 40 px rows plus an 8 px gap fits; otherwise 1 |
| Portrait bounds | Up to 36 px wide and 80 px tall, scaled to the reserved row height; no forced stagger |
| Preview controls | Five 24 × 20 px buttons with 2 px gaps, centred at `height - 58`; the 20 × 20 px clothing lock is centred over Library |
| Footer | 20 px tall at `height - 34`; compact widths for buttons when screen width is below 264 px |

Each portrait's rendered model is fitted to its bounds using the current dimension-aware scaling method. The entire gallery block is centred vertically in the available portrait area if spare height remains. Row centres and slot rectangles come from one layout calculation; there must be no overlapping rows or hitboxes.

For eye portraits, use the full slot for the preview and selection underline. For short screens, the one-row fallback reduces items per page and keeps the search, filters, preview controls, and footer accessible. Verify reachable small-window/GUI-scale combinations before further compact modes are added.

Visual hierarchy at a typical logical width of approximately 400 px:

```text
                  [ Search appearances... ]
                 [All] [Neutral] [Female] [Male]

           ◇   ◇   ◇   ◇   ◇   ◇   ◇   ◇
           ◇   ◇   ◇   ◇   ◇   ◇   ◇   ◇
                           ━               selected

                 [-] [<] [mouse] [>] [+]        [lock*]
         [Back]        [<] [Page 1 / 8] [>]   [Library*]
```

`*` Clothing lock appears for clothing. Library appears for clothing and hair.

## Scope and constraints

The four unified appearance galleries (`clothing`, `hair`, `skin`, `eyes_catalog`) receive the redesign. Preserve layered-hair subpages' specialised previews, data selection, networking, sync, selection callbacks, and the Skin Library screen. Continue to use existing widget classes, translations, preview scaling, and filter logic. Add English keys for any new control labels/tooltips, using vanilla translation fallbacks for other locales until translated.

Work in the existing `feature/1.21.1-eye-system` checkout. Preserve the restored original `addEyeTextureChanger` quick selector alongside the eye catalogue button in `VillagerEditorScreen.java`. No WSL, new worktree, checkout, dependency, or unrelated refactor.

## Alternatives considered

1. **Option A — compact, borderless portraits (selected).** Restores the density and lightness of `dev/1.21.1`, retaining newer filtering and eye-catalogue behaviour. Requires a shared layout and hit-test update.
2. **Option B — smaller soft cards.** Easier to adapt from the current grid, but retains card-heavy visual weight and is less faithful to the requested dev appearance.

## Acceptance and verification

- At a typical 400-by-230-ish logical screen, the gallery displays eight compact columns, up to two rows, no permanent rectangles, a visible selection marker, aligned filters, and two clearly different control groups.
- At narrower widths (320 and 240 px) and short usable heights, every widget stays inside the viewport, rows do not collide with controls, and pagination reflects actual capacity.
- Empty results, one result, a partially filled last page, large/small villager models, and eye portraits have correctly placed previews and non-overlapping hitboxes.
- With a previous portrait hovered, clicking Back, a page arrow, a filter, the search field, or a preview control does not select that portrait. Right click does not select an appearance.
- Changing filter/search, pressing navigation arrows, toggling mouse-follow, and resizing preserve or reset state according to the contract above.
- Focused JUnit geometry/hit-test checks, relevant common tests, Fabric and NeoForge compilation, and a real 1.21.1 client visual/input check establish completion. Automated tests alone cannot establish visual quality.
