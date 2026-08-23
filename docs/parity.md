# Pixel parity with Material Components

Every component is checked against the real widget from
`com.google.android.material:material:1.12.0` — not against the written spec.
The spec states intent; what lands on screen is what the library actually drew,
with its own pixel rounding, its own button insets and its own
`includeFontPadding`. A one- or two-pixel drift is invisible to the spec and
obvious side by side.

## How the check runs

`ReferenceProbeActivity` (debug build of the demo) builds both sides, renders
each to a `Bitmap` and writes them to `files/probe` as `ref_*.png` / `our_*.png`.
A script then reads container bounds, stroke widths, text baselines and colors
out of the pixels.

```bash
adb shell am start -n com.tomclaw.knopochki.demo/.ReferenceProbeActivity
adb shell run-as com.tomclaw.knopochki.demo ls files/probe
```

Two details matter for the numbers to mean anything:

- **The snapshot is taken from a live widget**, a frame after the tree is on
  screen. Half of an M3 component's appearance arrives on attach: the floating
  label of a populated text field, the selected segment's `drawableState`, the
  navigation rail's indicator. A bitmap taken right after `measure`/`layout`
  shows a text field with its label sitting on top of its value.
- **Both sides use the same baseline palette** (seed `#6750A4`), with dynamic
  color off. Otherwise the comparison is between two different Material You
  themes, not between two components.

Reference measurements below were taken at density 2.0 (1dp = 2px exactly), so
every number is a whole pixel.

## Results

| Component | Max deviation | What it is |
|---|---|---|
| Chip — all four families | **0** on width and every slot | — |
| Chip — filter check mark | 1dp | Our check is a three-point stroke, Material ships a drawable. The chip's width and the label position match exactly; only the glyph inside the 18dp box differs. |
| Text field — filled | 0 on the label and the value; 0.5dp on height | Our node fixes the height at the spec's 56dp. The original computes it from the font (24dp padding + line height + 10dp), landing on 55.5dp with the default font. |
| Extended FAB — with icon | **0** on width, icon, label and trailing padding | — |
| Extended FAB — no icon | 2dp on the label | Only when the label is shorter than the 120dp minimum width and the content gets centered in the slack. |
| Segmented button | 0 on the first divider, 0.5dp on the second | Rounding of the equal split: 640px over three segments. Container height matches at 40dp. |
| Navigation rail | **0** on the indicator, every icon and every label | — |
| Bottom app bar | **0** on every action icon | — |

Colors sit within a few units of the original everywhere. That gap is not new
and not in these components: tonal rows are built in CIELAB rather than
CAM16/HCT, so `secondaryContainer` comes out `#E9DEFB` against Material's
`#E8DEF8`. See "Known assumptions" in the README.

## What the comparison found

Two of the fixes below came out of the pixels and would not have come out of the
spec.

**Letter spacing was missing everywhere.** M3 sets tracking on most type roles —
`LabelLarge` carries `0.00714286em`. Without it a chip label is narrower than the
platform's by exactly the accumulated tracking: 1dp on "Suggestion", half of that
on "Input". The value now lives in `TextStyle` and is applied through
`TextStyle.applyTo`, one call that sets size, weight and tracking together, so
the next role added cannot quietly miss one of the three.

**The filter chip's icon gap was 8dp instead of 6dp.** Material's `iconEndPadding`
is `-2dp` there — the check mark sits closer to the label than the sum of the
paddings suggests. The negative value is now carried in `ChipStyle` as-is rather
than folded into a rounded constant.

Two deviations are deliberate and stay:

- **The segmented button draws a check mark on the selected segment.** Material
  Components does not; the M3 spec and Compose's `SegmentedButton` do, and
  selection should not be readable by color alone. When the segments are too
  narrow to fit label and check together, the label wins and the check is
  dropped — a bare check mark says that something is selected but not what.
- **The navigation rail's item pitch is 65dp, not the 64dp the tokens add up
  to.** The platform item distributes leftover height by gravity instead of
  summing paddings, and the leftover depends on font metrics. Summing tokens
  accumulates error: by the third item the icon is off by 2dp.
