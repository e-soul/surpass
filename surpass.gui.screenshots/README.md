# surpass.gui.screenshots

Takes the screenshots for the GitHub Pages site (`docs/`) automatically. The tour starts the real GUI, clicks through every
screen shown in the gallery and captures each one with `java.awt.Robot`. It is meant to run locally on a desktop, not in CI.

## Usage

```powershell
# 1. Capture the screens into surpass.gui.screenshots/build/screenshots, e.g. loaded-1.6.webp
gradle :surpass.gui.screenshots:screenshots "-Pversion=1.6"

# 2. Review them, then copy them into docs/img, delete the previous versions there and update docs/index.html
gradle :surpass.gui.screenshots:updateSiteScreenshots "-Pversion=1.6"
```

Quote `-P` arguments in PowerShell, otherwise the version is split at the dot.

While the tour runs (about 30 seconds), don't use the mouse or keyboard. The app window is placed in the centre of the main
screen in front of a backdrop. Each screen is captured twice, once on white and once on black, and the difference gives the
transparency. That way the area outside the rounded window corners is transparent.

## Options

| Property              | Default           | Meaning                                           |
|-----------------------|-------------------|---------------------------------------------------|
| `-Pversion`           | `latest.snapshot` | Release version in the image file names           |
| `-PscreenshotDataDir` | `~/.surpass`      | Directory with the `secrets` file to show         |
| `-PsiteDir`           | `docs`            | Site directory updated by `updateSiteScreenshots` |

## Notes

- The window size (731x581 logical pixels) is a constant in `ScreenshotTour` and matches the `width`/`height` attributes
  in `docs/index.html`. On HiDPI displays the screens are captured at full resolution and then scaled down to that size.
- Converting to WebP needs `ffmpeg` (with libwebp) on `PATH`.
