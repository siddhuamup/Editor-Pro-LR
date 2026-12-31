# Design Component Specs

## DarkroomTokenPalette
- **variants**: pure-black canvas (`bg`), dark surface (`surface`), elevated control (`surface-elevated`)
- **states**: default, modified-dot (`accent`), disabled (`text-subtle` at reduced alpha)
- **a11y**: WCAG 2.2 AA checked via `contrast.py` (all body text >= 4.5:1, UI controls >= 3:1)

## RampedSlider (`RampedSlider.kt`)
- **variants**: centered (`Exposure`, `Highlights`), zero-to-max (`Clarity`, `Saturation`), rainbow (`Hue`), bipolar (`Temp`, `Tint`)
- **sizes**: track 4dp, thumb 18dp (active 22dp), row height 44dp
- **states**: default, dragging (vertical distance precision scaling), double-tap reset, disabled
- **used on**: S08, S09, S10, S11, S12, S17

## InteractiveHistogram (`InteractiveHistogram.kt`)
- **variants**: RGB channels + luma overlay, Shadow/Highlight clipping triangles
- **states**: live drag scrubbing (`Exposure`/`Whites`/`Blacks`), hidden, clipping-active
- **used on**: S07, S08

## ThreeWayColorWheel (`ColorGradingWheel.kt`)
- **variants**: Shadows, Midtones, Highlights, Global + combined 3-up view
- **states**: idle, fine-drag (Shift/vertical lock), luminance-slider
- **used on**: S08

## MediaTimelineScrubber (Video & Reels)
- **variants**: single-clip trim bar + frame strip, multi-clip reel track
- **states**: playing, paused, scrubbing, trimming-handles, exporting-progress
- **used on**: S17, S18

## PtpImportGrid (USB DSLR Tethering)
- **variants**: thumbnail + RAW badge + EXIF summary
- **states**: waiting-usb, permission-prompt, browsing, batch-importing, complete
- **used on**: S19

## ProfileNavigationDrawer (`LibraryNavigationDrawerContent`)
- **variants**: mobile-modal (`304dp`, `#1D1D1D` surface, `0dp` outer radius)
- **structure**: 58dp circular geometric avatar + name/email block + hairline divider (`#343439`) + 9 clean monochrome flat rows (`Account`, `Premium Features`, `Early access`, `Preferences`, `What's New`, `About StudioRAW`, `Local storage`, `Help & Support`, `Rate StudioRAW` gold star) + 3-icon social bar (`Facebook`, `Instagram`, `X`)
- **states**: signed-out-local, signed-in-cloud, drive-connected, item-pressed
- **used on**: S06

## FullScreenSubDrawer (`ProfileSubDrawerScaffold`)
- **variants**: `surface-blocks-on-black` (`#000000` gaps between `#1D1D1D` full-bleed cards: `Preferences`, `Help & Support`) and `uniform-dark` (`#1D1D1D` canvas: `About`, `Local storage`) and `account-cards` (`#1D1D1D` top bar + header, `#000000`/`#141414` bordered `#3A3A3A` sections: `Account`, `Premium Features`)
- **top bar**: `56dp` height, `#1D1D1D`, left `←` Back chevron, `19sp` regular `#EBEBEB` title, intercepts system `BackHandler`
- **used on**: S06a, S06b, S06c, S06d (+ S06d-1..S06d-7), S06e, S06f, S06g, S06h (+ S06h-1..S06h-3), S06i

## SubDrawerGroupedRow (`PreferenceNavRow` / `PreferenceToggleRow` / `StorageDetailsRow`)
- **variants**: nav-with-value-chevron (`Off >`), switch-with-helper-caption, dropdown-outlined (`1dp #6A6A6A`, `4dp` radius), bordered-plan-card (`1dp #3A3A3A`, `6dp` radius), outlined-pill-action (`CircleShape`)
- **sizes**: min row height `52dp`, horizontal padding `20dp`, switch `38×22dp`
- **used on**: S06a–S06i

## ProfilesLandscapeGrid (`ProfilesLandscapeAdjustmentPanel`)
- **variants**: 2-column image preview grid with top-right favorite star, bottom selection accent bar, and horizontal divider bars between groups
- **used on**: S08 (Landscape)
