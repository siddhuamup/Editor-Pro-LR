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
