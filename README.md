# Pocket Printer

Print photos on a Phomemo M02 Pro thermal printer from an Android phone.

## How it works

1. **Find your printer** (first run): switch the M02 Pro on, scan, tap it. The choice is remembered.
2. **Pick a photo** from the gallery.
3. **Preview**: the photo is cropped (Original or Square), resized to 576 px wide, greyed and dithered (Floyd–Steinberg). The preview shows what the paper will show.
4. **Print**: sent over Bluetooth LE in small pieces, paced at about 7 KB/s so the end of the job isn't dropped.

## Layout

```
app/src/main/kotlin/uk/tomlowndes/pocketprinter/
  MainActivity.kt        Activity and theme
  PrinterViewModel.kt    State: printer, photo, progress
  Screens.kt             Setup, pick and preview screens
  print/EscPos.kt        Dither to 1-bit rows, ESC/POS raster job
  print/PhotoPrep.kt     Decode, crop, resize, grey, preview
  print/PrinterLink.kt   BLE scan, connect, chunked write
```

The printer code is copied from ObsidianCapture (`Slip.kt` and `SlipPrinter.kt`). It does not depend on that repo.

## Build

Needs the Android SDK (platform 37, build-tools 36.0.0) and JDK 17+.

```
./gradlew :app:assembleDebug
```

The debug APK is at `app/build/outputs/apk/debug/app-debug.apk`. CI builds it on every pull request.

## Notes

- Android 12 and later ask for Nearby devices (Bluetooth scan and connect). Android 10 and 11 ask for location to scan.
- Only the M02 Pro is tested.
