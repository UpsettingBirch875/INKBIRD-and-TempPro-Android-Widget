# INKBIRD-and-TempPro-Android-Widget
allows users to read thermometer readings from TempPro app and INKBIRD app via a single widget on home screen.

## Probe Temps

A standalone Android app plus Home screen widget that reads a ThermoPro TempSpike (TP963 and family)
and an INKBIRD ING14 / INT-14-BW directly over Bluetooth, and shows each probe's internal and grill
temperature.

- Close the Temp Pro and INKBIRD apps first: each thermometer connects to one app at a time.
- Open Probe Temps, tap **Start reading**, allow Bluetooth and notifications, then add the widget
  from your Home screen's widget list.

Build: `./gradlew :app:assembleDebug` (needs the Android SDK; set `sdk.dir` in `local.properties`).
Tests for the Bluetooth formats: `./gradlew :app:testDebugUnitTest`.
