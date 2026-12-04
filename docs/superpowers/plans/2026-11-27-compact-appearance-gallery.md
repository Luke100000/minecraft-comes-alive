# Compact Appearance Gallery Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. No subagents or worktrees are authorized by this plan.

**Goal:** Replace the large boxed appearance gallery with a compact, dev-inspired portrait selector whose spacing, hitboxes, and controls remain clear at different Minecraft GUI scales.

**Architecture:** Keep screen widgets, rendering, and selection in `VillagerEditorScreen`. Centralise scaled GUI geometry and hit testing in the existing pure `VillagerEditorGalleryPolicy`, so drawn portraits and click targets cannot diverge. Reuse existing preview scaling, appearance data, callbacks, and widget classes.

**Tech Stack:** Java 21, Minecraft 1.21.1, MCA `common/`, Fabric and NeoForge, existing JUnit Jupiter, Gradle wrapper. No new dependency.

**Spec:** [Compact appearance gallery design](../specs/2026-11-27-compact-appearance-gallery-design.md).

## Global Constraints

- Current checkout `C:/Users/mikol/IdeaProjects/minecraft-comes-alive-1.21.1-eye-system`, branch `feature/1.21.1-eye-system`. Recheck Git status before work.
- Preserve the original `addEyeTextureChanger` quick selector alongside the eye catalogue button in `VillagerEditorScreen.java`.
- Do not create a checkout/worktree, use WSL, add dependencies, or change unrelated screens.
- Scope is `clothing`, `hair`, `skin`, and `eyes_catalog`; layered-hair subpages keep their existing layout and callbacks.
- Use logical GUI pixels. At widths >= 344 use 8 columns, at 264–343 use 6, otherwise use 4; column pitch <= 40 px. Use two rows where both can be at least 40 px tall with an 8 px gap, otherwise one row.
- All portrait drawing and mouse hit-testing must share the same slot rectangles. Left-click item selection only. No permanent card fill or outline.
- Keep search, four gender filters, selected indicator, Back/Library destinations, zoom, rotation, mouse-follow, clothing lock, and all selection callbacks. Remove the numbers beneath eye portraits.
- Run Gradle tasks serially with the repository wrapper and `--no-daemon --no-parallel`. Client inspection is mandatory for visual acceptance. Do not commit, push, or deploy automatically.

## Review Focus

1. Page capacity changes after resize or filter must clamp `clothingPage` before calculating item indexes. Exercise in Task 2.
2. A stale hovered portrait must never steal a click on controls or receive right-click selection. Exercise in Task 2.
3. Short GUI heights must reserve complete, separate portrait, preview, and footer regions. Exercise in Task 1.
4. An incomplete final row, one result, and zero results must stay centred and selectable only inside valid slot bounds. Exercise in Task 1.
5. Eye portraits and villager models of extreme visual sizes must remain within their slots, without covering the selection underline. Exercise in Task 2 client checks.

## File and ownership map

- Modify `common/src/main/java/net/conczin/mca/client/gui/VillagerEditorGalleryPolicy.java` for responsive portrait, footer, and hit-test geometry.
- Modify `common/src/main/java/net/conczin/mca/client/gui/VillagerEditorScreen.java` for rendering, input, focus/filter preservation, and navigation widget placement.
- Create `common/src/test/java/net/conczin/mca/client/gui/VillagerEditorGalleryPolicyTest.java` for geometry, item capacity, and direct-pointer hit tests.
- Modify `common/src/main/resources/assets/mca/lang/en_us.json` for the new preview label and accessible rotation/zoom tooltips, after checking existing keys.

## Task 1 — Shared compact gallery geometry

**Files:** Modify `VillagerEditorGalleryPolicy.java`. Create `VillagerEditorGalleryPolicyTest.java`.

**Interfaces:** Preserve `layout(int width, int height) -> GalleryLayout` and its existing search/filter/preview/footer accessors and `itemsPerPage()`. Replace card-radius fields with `columns()`, `rows()`, `spacing()`, `slotWidth()`, `slotHeight()`, and row/region coordinates. Add a nested `SlotBounds(int left, int top, int right, int bottom)` record, `slotBounds(GalleryLayout layout, int screenWidth, int indexOnPage, int visibleCount) -> SlotBounds`, and `hitIndex(GalleryLayout layout, int screenWidth, int visibleCount, double mouseX, double mouseY) -> int` (index on this page or `-1`). Keep `fitPreviewScale` and `filterOptions` available to existing callers. Add `navigation(int width) -> NavigationLayout` for Back, previous, page label, next, and Library rectangles; sizes adjust below 264 px width.

- [ ] **Step 1 — Write failing geometry tests.** In `VillagerEditorGalleryPolicyTest`, assert 400×230 produces 8 columns, 2 rows and 16 items per page; 320×230 produces 6×2; 240×230 produces 4×2; 400×190 produces 8×1. Assert search/filter/slot/preview/footer vertical intervals are strictly separated.
- [ ] **Step 2 — Write failing slot and input tests.** For 16, 9, 1, and 0 visible items, assert slot bounds stay on screen, partial rows are centred, slots do not overlap, a slot-centre hit returns its index, gaps return `-1`, and right-side empty space cannot select an item. Assert all navigation rectangles fit a 240 px width without overlaps.
- [ ] **Step 3 — Run RED tests.** `./gradlew.bat :common:test --tests 'net.conczin.mca.client.gui.VillagerEditorGalleryPolicyTest' --no-daemon --no-parallel`. Expect failures for the missing/new geometry contract, with the test lane compiling correctly.
- [ ] **Step 4 — Implement the policy.** Use 12 px horizontal inset, 40 px maximum column pitch, 8 px row gap, portrait width <= 36 px and height <= 80 px. Reserve 6 px above preview controls and below filters. Centre the occupied rows vertically and centre each partially filled row horizontally; avoid forced staggering. Use the same slot builder for hit testing.
- [ ] **Step 5 — Run GREEN tests.** Repeat the focused command; all new assertions pass. Review the policy's public record components against existing `VillagerEditorScreen` callers.

## Task 2 — Borderless portraits and correct clicks

**Files:** Modify `VillagerEditorScreen.java`. Extend `VillagerEditorGalleryPolicyTest.java` if a new policy regression emerges.

**Interfaces:** Consume Task 1 `layout(...)`, `slotBounds(...)`, and `hitIndex(...)` from the four unified gallery pages. Preserve `getSelectionItemsPerPage()`, `getFilteredSelectionIdentifier(int)`, `renderPreviewEntity(...)`, and existing selection/callback paths.

- [ ] **Step 1 — Capture the behaviour regression.** Extend `hitIndex` tests to show that the click coordinates, not a previously hovered index, determine the selected slot. Verify the click gap and pagination/control bands return `-1`. Run the focused test RED if an assertion exposes a missing case.
- [ ] **Step 2 — Replace card rendering.** In the `isSelectionPage()` render block, derive gallery model/scissor/hover bounds from `slotBounds`. Remove the unified gallery `context.fill(...)` and `context.renderOutline(...)` cards. Render a narrow gold underline for the selected item and a neutral underline for hover. Use the full portrait area for eyes. Keep the layered-hair branch unchanged.
- [ ] **Step 3 — Route gallery clicks through current pointer geometry.** In `mouseClicked(...)`, let mounted widgets handle clicks in their real bounds, then select only when `button == 0` and `hitIndex(...)` returns a visible item. Convert the page-local index to `clothingPage * itemsPerPage + indexOnPage`. Keep the existing `setPage`, appearance update, and callback semantics for each category. Leave layered-hair selection behaviour intact.
- [ ] **Step 4 — Maintain correct pagination.** Recompute `itemsPerPage` when dimensions change, clamp `clothingPage`, and ensure the visible-count and selected-item lookup match the policy's capacity. Keep eye previews' paired colour and dimensions-aware fit scale.
- [ ] **Step 5 — Verify.** Run focused policy tests and `:common:compileJava` with `--no-daemon --no-parallel`. In a client, verify selection, right-click, control-click with an old hover, empty results, a partial last page, unnumbered eye portraits, and large/small villager models.

## Task 3 — Navigation, spacing, state, and client acceptance

**Files:** Modify `VillagerEditorScreen.java`, `VillagerEditorGalleryPolicy.java` only if responsive footer placement requires it, and `en_us.json`. Add navigation assertions to `VillagerEditorGalleryPolicyTest.java`.

**Interfaces:** Consume Task 1 `navigation(int width)` and existing `addPreviewControlRow(...)`, `addSelectionGenderFilterWidgets(int)`, `updateClothingPageWidget()`, and `setPage(String)`.

- [ ] **Step 1 — Extend navigation layout tests.** Check the 400, 320, 264, and 240 px footer rectangles remain within the screen, do not overlap, and keep the page cluster centred. Verify filter-button capacity at the same widths.
- [ ] **Step 2 — Implement the centred preview row.** Reuse zoom, mouse-follow, and rotation in five equal 24 × 20 px buttons with 2 px gaps. Preserve the rotation and zoom tooltips. Centre the separate clothing-lock button above Library. Preserve the original quick eye selector alongside the catalogue button.
- [ ] **Step 3 — Implement the footer.** Position Back, centred previous/page/next, and conditional Library using policy navigation bounds. Use `gui.villager_editor.page` for a `Page N / M` label, and preserve the disabled-first/last-page behavior. Keep preview controls on the row at `height - 58` and footer at `height - 34`.
- [ ] **Step 4 — Preserve state through rebuilds.** Initialise search/filter/page when changing gallery category, restore existing search string and filter when `setPage(page)` rebuilds the same category (including resize and mouse-follow toggles), and retain the search field's value/focus when feasible. Clamp a stale page after the filter or capacity changes.
- [ ] **Step 5 — Run automated checks.** Run focused `VillagerEditorGalleryPolicyTest`, then `:common:test`, `:fabric:compileJava`, and `:neoforge:compileJava` serially with `./gradlew.bat` and `--no-daemon --no-parallel`. Address failures caused by these changes; record unrelated baseline failures separately.
- [ ] **Step 6 — Visually verify a real 1.21.1 client.** Capture the four galleries at normal/large GUI scales and a smaller usable window, with search/filter active, selections and a partial last page. Check that spacing is even, no heavy squares appear, labels and arrows are readable, buttons stay accessible, and click/hover bounds match the portraits. Verify Library and Back destinations, preview controls, and unchanged layered-hair pages. Adjust within the agreed design and rerun the relevant tests.

## Completion criteria

The updated gallery matches the spec in a real NeoForge or Fabric client, the new geometry/hit tests and applicable builds pass, and all four gallery categories preserve selection behaviour. Report any unverified runtime/loader or screen-size cases explicitly. Review the editor diff before finalising to ensure the eye quick selector remains intact.
