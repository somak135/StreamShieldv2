# App icon and logo

`StreamShield-SonicFlow-SolarFlare.svg` (and its 1024 px PNG) is the app's logo since
2026-12-21: a rounded play symbol between sound bars, in a yellow–orange–coral–pink–violet
gradient, on a near-black (`#121116`) rounded square. The app's icons are drawn from the SVG as
Android vector drawables, so they are sharp at every size:

| File (in `app/src/main/res/`) | Used for |
|---|---|
| `drawable/ic_launcher_foreground.xml` | Adaptive icon (Android 8+): the play symbol and bars. The SVG's 180-unit square is drawn at 0.4 dp per unit, so it fills the 72 dp a launcher shows of the 108 dp layer, in the logo's proportions; everything stays inside the 66 dp safe zone |
| `drawable/ic_launcher_background.xml` | Adaptive icon background: `#121116` |
| `drawable/ic_launcher_monochrome.xml` | Themed icons (Android 13+): the same shape in one colour |
| `mipmap-anydpi-v26/ic_launcher*.xml` | Combine the three layers |
| `drawable/header_logo.xml` | The app's top bars: the play symbol and bars alone (no square), cropped to the drawing |
| `mipmap-*/ic_launcher.png`, `ic_launcher_round.png` | Android 7.x launchers: the PNG at 11/12 of the icon size, and a round version |

The vector drawables repeat the SVG's shapes as one path (its rounded bars written as arcs) with
the gradient from x = 27 to 160. If the SVG changes, change the path and the gradient stops there.

The Android 7 icons are made with FFmpeg (`S` = 48, 72, 96, 144, 192 for mdpi to xxxhdpi,
`I` = S × 11 / 12, `P` = (S − I) / 2):

```sh
# Round version of the logo first (a circle cut from the square):
ffmpeg -i tools/icons/StreamShield-SonicFlow-SolarFlare.png \
  -vf "format=rgba,geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='if(lte(hypot(X-511.5,Y-511.5),512),alpha(X,Y),0)'" round.png
# Then, for each density, from the PNG (ic_launcher.png) and from round.png (ic_launcher_round.png):
ffmpeg -i tools/icons/StreamShield-SonicFlow-SolarFlare.png \
  -vf "format=rgba,scale=I:I:flags=lanczos,pad=S:S:P:P:color=black@0" app/src/main/res/mipmap-mdpi/ic_launcher.png
```

`previous/` holds the earlier logo (a red shield on a navy square) and the script that built
raster icons from it.
