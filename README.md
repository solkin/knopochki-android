# Knopochki

A complete **Material 3 UI toolkit that renders on a single `Canvas`.** The whole
interface is a flat tree of lightweight nodes drawn by hand — **pixel-accurate
down to the ripples, state layers and micro-animations** — and to the platform it
collapses to **one `View`**, not a deep hierarchy of nested `ViewGroup`s. Because
it is nothing but `Canvas` drawing, you can host it **anywhere you have a
`Canvas`** — a normal app, a game's frame loop, a custom surface — and it adds
**kilobytes, not megabytes**, with zero dependencies.

[![CI](https://github.com/solkin/knopochki-android/actions/workflows/ci.yml/badge.svg)](https://github.com/solkin/knopochki-android/actions/workflows/ci.yml)
[![JitPack](https://jitpack.io/v/solkin/knopochki-android.svg)](https://jitpack.io/#solkin/knopochki-android)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![minSdk](https://img.shields.io/badge/minSdk-24-brightgreen.svg)](#)

<p align="center">
  <img src="docs/home.png" width="30%" alt="Landing screen with sections">
  &nbsp;
  <img src="docs/components-light.png" width="30%" alt="Buttons, chips and icon buttons">
  &nbsp;
  <img src="docs/lists.png" width="30%" alt="Virtualized list with granular edits">
</p>

<p align="center"><sub>A demo built entirely on Knopochki: a landing screen, a
component catalog, and a virtualized list of 10,000 rows.</sub></p>

## In short

- **🖌️ One `Canvas`, drawn by hand.** The whole UI is procedural drawing on one
  hardware-accelerated `Canvas` — no Views, no Compose, no XML, no drawables.
- **📐 Flat, not nested.** To the platform the entire interface is a single
  `View`: no tree of `ViewGroup`s to measure, lay out and composite, and none of
  the per-view overhead that deep layouts pay. One `measure`/`layout`/`draw` pass
  over plain nodes.
- **🔌 Embed anywhere.** Rendering is nothing but `Canvas` calls, so the widget
  tree can be driven onto any `Canvas` — a game's frame loop, a `SurfaceView`, a
  custom target. The bundled `KnopochkiView` host adds system text input and
  accessibility when you want them.
- **🎯 Pixel-accurate Material 3.** Ripples, tonal elevation, two-layer shadows,
  state layers and motion — hand-drawn and calibrated against the platform, down
  to the micro-animations.
- **🪶 Featherweight.** The entire demo is ~110 KB with zero runtime
  dependencies. Adding Knopochki barely moves your APK.
- **🎨 Skins are data.** The whole look is 78 numbers — 312 bytes — swappable at
  runtime and morphable frame by frame.

## Why Knopochki

Everything above — the flat tree, the tiny footprint, the pixel accuracy — comes
from one decision: draw it all yourself. That decision also turns the theme into
plain data, which is the one thing nothing else on Android does out of the box.

### The skin is data, not resources

The complete appearance is a palette of **78 numbers — 312 bytes**. You can
download it, swap it at runtime, and **morph from one palette into another frame
by frame**. Neither the View system nor Compose gives you that as a primitive:
in Views the theme is compiled resources (a change means recreating the
Activity); Compose can animate individual colors, but "the whole skin is one
file you swap and everything morphs coherently" is something you'd have to build.
Here it is built in — and **Material You falls out for free**, because the model
_is_ "the system handed us a palette at runtime."

<p align="center">
  <img src="docs/components-light.png" width="31%" alt="Light scheme">
  &nbsp;&nbsp;
  <img src="docs/components-dark.png" width="31%" alt="Dark scheme">
</p>

<p align="center"><sub>The same screen, light and dark. The engine morphs
between any two palettes purely on the frame clock.</sub></p>

### Honest boundaries

This is not a Compose replacement for a mainstream app. It ships **~85% of the
M3 component catalog**, it is maintained by one person, and it has no tooling,
no preview, and no ecosystem. If you need the breadth and backing of Compose,
use Compose. Knopochki wins in the niches below.

## Who it's for

- **Theme-centric apps** — messengers, white-label products, theme stores.
  Appearance as a downloadable, morphing file is a first-class primitive. (This
  is the project's lineage: its ancestor was the UI toolkit of a messenger.)
- **Size- and resource-constrained apps** — low-end markets, embedded/kiosk/POS,
  AOSP builds, set-top boxes, wearables, instant experiences. Zero dependencies
  means a tiny method count and no Compose runtime to warm up.
- **Learning and reference** — ~11k readable lines implementing a real UI
  toolkit end to end: a measure/layout/draw engine, list virtualization, an
  accessibility bridge, a system text-input bridge, and shadow calibration. A
  good place to see how a toolkit works under the hood.

It also happens to fit **UI embedded in an SDK**, where you can't drag Compose
into the host app — but the three audiences above are the primary target.

## Install

Releases are built by [JitPack](https://jitpack.io/#solkin/knopochki-android)
from a Git tag.

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}
```

```kotlin
// app/build.gradle.kts
dependencies {
    implementation("com.github.solkin.knopochki-android:knopochki:0.1.0")
}
```

Sources are attached to the published artifact, so you can step into the toolkit
from your IDE.

## Quick start

```kotlin
val view = KnopochkiView(this)

val screen = Column()
    .add(TopAppBar("Hello", navigationIcon = Icons.MENU))
    .addFilling(
        Scroll(Insets(
            Column(spacingDp = 16f, paddingDp = 20f)
                .add(Switch("Notifications", checked = true))
                .add(TextField("Name"))
                .add(Button("Tap me", ButtonStyle.FILLED) { /* ... */ })
        ))
    )

// Navigator gives a screen stack with swipe-back for free.
view.root = Navigator(screen)
setContentView(view)

// Adopt the user's Material You palette, morphing into it.
SystemPalette.read(this)?.let { view.setSkin(it, animated = true) }
```

The whole tree is plain `Node` objects: separate `measure` / `layout` / `draw`
phases, one hardware-accelerated `onDraw`, no recomposition and no view
hierarchy.

## Components

29 families from the M3 catalog (about 85%):

```
Buttons (5 styles) · Icon button (4) · FAB (3 sizes) · Extended FAB
Segmented button · Chip (assist, filter, input, suggestion) · Card · Divider
Switch · Checkbox · Radio · Slider · Text field (filled and outlined) · Search bar
List item + virtualized list · Menu · Tooltip · Badge
Top app bar · Bottom app bar · Navigation bar · Navigation rail
Navigation drawer · Tabs · Pull to refresh
Dialog · Bottom sheet · Snackbar · Progress (linear and circular)
```

Not yet: Carousel, Side sheet, Date picker, Time picker, docked/floating toolbars.

**Measured, not eyeballed.** Every component above is checked against the real
Material Components widget: `ReferenceProbeActivity` renders both to bitmaps and
a script reads container bounds, stroke widths, baselines and colors out of the
pixels. Chips, the filled text field, the extended FAB, the navigation rail and
the bottom app bar match the original to the pixel; the segmented button is
within 1px on one divider. See [docs/parity.md](docs/parity.md).

## Under the hood

**Theme.** Tonal palettes (6 rows × 13 tones), 37 M3 roles, light and dark
schemes, Material You, frame-by-frame skin morphing, and a `.tth` file format.

**Rendering.** Shapes, tonal elevation, state layers, ripple, and two-layer
shadows with a cache and nine-patch stretching — calibrated by measurement
against the platform, since Material's web alphas render about four times too
dark on Android. Plus motion tokens and vector icons with a hand-written
path-data parser.

**Core.** Separate measure / layout / draw. `Column` and `Row` with weights and
cross-axis alignment, `Box`, `FlowRow`, `Spacer`, `Anchor`, `Insets`, `Frame`,
`Scroll`, `LazyColumn` / `LazyRow` / `LazyGrid` / `Pager`, `Navigator`, `Popup`,
nested scrolling, edge-to-edge.

**Lists.** Real virtualization: 10,000 rows live on **16 nodes**. Nodes cycle
through a pool; row extents are cached by index; granular inserts/removes/moves
and stable-id data changes keep the scroll anchored.

**Navigation.** A screen stack, a parallax transition, swipe-back from the edge,
and the system back button via `OnBackInvokedCallback`.

**Accessibility.** A virtual tree over the `Node` tree: touch exploration, focus,
actions, and events. A finished control is one node, not a scatter of labels.
Modal layers seal off what's underneath.

**Keyboard.** Tab and D-pad with geometric search, Enter, arrow-key steps on the
slider. Focus is drawn by each component in its own shape — a state layer over
the button's container, a ring around the checkbox, a border on the text field —
the way the platform does it.

**Text input.** The node draws the frame; a real system `EditText` drives the
text, caret, selection, autocorrect, and clipboard.

**RTL.** Containers and every widget mirror.

**Localization.** The only human-language strings the toolkit emits are for
accessibility. They default to English and are swappable — assign
`Strings.current` a subclass with your translations:

```kotlin
Strings.current = object : Strings() {
    override val bottomSheet get() = "Bottom sheet"
    override fun sliderValue(value: CharSequence, max: CharSequence) = "$value of $max"
}
```

## By the numbers

```
Release demo APK        ~120 KB
Library sources         74 files, ~20k lines of Kotlin
Runtime dependencies    none — only android.jar
Skin                    78 numbers · 312 bytes
10,000-row list         16 live nodes
Unit tests              37
minSdk                  24 (Android 7.0)
```

## Known assumptions

- Tonal rows are built in CIELAB, not CAM16/HCT. Mid-tones match exactly;
  saturated blues and extreme tones drift. The seam is isolated in
  `ColorMath.lchToArgb`.
- Some icons are canonical, some are drawn after the originals; `SETTINGS` is
  from scratch. Marked in the `Icons` KDoc.
- `LazyColumn` needs a bounded height — inside another scroll it expands all rows.
- `Navigator` measures every screen in the stack, not just the top two.

## Building

```bash
./gradlew :demo:assembleDebug          # build the demo app
./gradlew :knopochki:testDebugUnitTest # run the unit tests
./gradlew :knopochki:assembleRelease   # build the library AAR
```

## Lineage

Knopochki is the heir to [TCUILite](https://github.com/solkin/tcuilitelib), a
J2ME toolkit from 2012 whose theme fit in 727 bytes and could morph smoothly into
another theme. Same idea, but the default skin is clean Material 3.

## License

[MIT](LICENSE) © Igor Solkin
