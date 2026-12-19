# INKBIRD-and-TempPro-Android-Widget
allows users to read thermometer readings from TempPro app and INKBIRD app via a single widget on home screen.

## Probe Temps widget

A Home screen widget that shows the probe temps from an INKBIRD ING14 / INT-14-BW (left, all 4 hub
slots) and a ThermoPro TempSpike (TP963 and family; right, in orange), while the Temp Pro and INKBIRD
apps keep working as usual. Only probe (food) temps are shown; the grill readings are left out.

How it works:
- The widget never connects to a thermometer itself. When Temp Pro or INKBIRD connects, Android shares
  that Bluetooth connection, and the widget reads along on it.
- It only listens and reads; it never sends anything to a thermometer, so it can't disturb the apps.
- Every 30 seconds it steps out and rejoins only if the brand's app is still connected, so it never
  keeps a thermometer to itself and the apps can always find their thermometer.
- Its background reader starts by itself when either app connects to a thermometer, and stops after
  15 minutes with neither connected.
- Probes newly paired in the INKBIRD app show up on their own (the hub reports which slots are in use).
- Temp Pro reconnects by address without searching, so Android may not know the TempSpike's name. The
  widget then recognises it by its Bluetooth service, and remembers its address for next time.

Setup: install, open the Probe Temps icon once to allow Nearby devices, then add the widget from your
Home screen's widget list. Tapping a thermometer on the widget opens its app. Opening the Probe Temps
icon later shows a status readout (connections seen, messages received) for troubleshooting.

Build: `./gradlew :app:assembleDebug` (needs the Android SDK; set `sdk.dir` in `local.properties`).
Tests for the data formats: `./gradlew :app:testDebugUnitTest`.
