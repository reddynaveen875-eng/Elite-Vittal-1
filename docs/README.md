# Elite Vittal — Complete Android Source Bundle for Cursor & GitHub Actions

This ZIP contains **all 11 Kotlin source files**, `AndroidManifest.xml`, adaptive temple-navy + metallic-gold launcher icon XMLs, `build.sh`, and `.github/workflows/build-apk.yml`.

## Identity
- **App Name:** Elite Vittal
- **Package ID:** `com.example.ttdpicker`

## Included Kotlin Files (`java/com/example/ttdpicker/`)
1. `MainActivity.kt` (setup UI, dropTime, waitSeconds, temple, date, tickets, seva, emergency stop, scan report)
2. `PickerService.kt` (AccessibilityService wired to BookingEngine + DropdownSelectionEngine)
3. `FloatingBubbleService.kt` (navy/gold floating bubble, accessibility toggle, Emergency Stop)
4. `DetailsAutofillService.kt` (text + list autofill with exact Male/Female guard)
5. `PickerTileService.kt` (Quick Settings tile: `Elite Vittal Fill`)
6. `PickStore.kt` (FormStore, PickStore, Report, ClipUtil, A11y)
7. `DropdownCategory.kt`
8. `DropdownOption.kt`
9. `DropdownSelectionEngine.kt`
10. `BookingState.kt`
11. `BookingEngine.kt`

## How to Build the APK with Cursor
1. Unzip this file into your Cursor workspace folder.
2. In Cursor (Agent mode), commit & push to GitHub, then run **Actions -> Build Elite Vittal APK**.
3. Download the signed **`Elite-Vittal-signed.apk`** from the workflow **Artifacts**.
