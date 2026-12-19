# INKBIRD-and-TempPro-Android-Widget
allows users to read thermometer readings from TempPro app and INKBIRD app via a single widget on home screen.

## Probe Temps widget

A Home screen widget that shows the probe temps from an INKBIRD ING14 / INT-14-BW (left, all 4 hub
slots) and ThermoPro thermometers (right, "TempPro", in orange), while the TempPro and INKBIRD apps
keep working as usual. Only probe (food) temps are shown; the grill readings are left out.

How it works:
- The widget never connects to a thermometer itself. When Temp Pro or INKBIRD connects, Android shares
  that Bluetooth connection, and the widget reads along on it.
- It only listens and reads; it never sends anything to a thermometer, so it can't disturb the apps.
- Every 30 seconds it steps out and rejoins only if the brand's app is still connected, so it never
  keeps a thermometer to itself and the apps can always find their thermometer.
- Its background reader starts by itself when either app connects to a thermometer, and stops after
  15 minutes with neither connected.
- Probes newly paired in the INKBIRD app show up on their own (the hub reports which slots are in use).
- ThermoPro models are told apart by their Bluetooth service, not their name, so new models of a known
  family work without changes: the TempSpike family (TP963, TP962, TP970...) and the TP920 family
  (TP938, TP25, TP920, TP930...). Several ThermoPro thermometers at once share the TempPro column.
- TempPro reconnects by address without searching, so Android may not know a thermometer's name. The
  widget then checks the connection for a ThermoPro service, and remembers the address for next time.

Setup: install, open the Probe Debug icon once to allow Nearby devices, then add the widget from your
Home screen's widget list. Tapping a thermometer on the widget opens its app.

The **Probe Debug** app icon opens a screen with the same probe temps, a **Debug** button (connections
seen, what was joined, messages received and the last raw data) and a settings gear. Settings: the
temperature unit, each column's name and colour, and each probe's name and icon. Each TempPro
thermometer the widget has read gets its own section: a nickname, and a name, icon and alarm per probe.

TempPro alarms: the TempPro app keeps alarm settings itself and sends them to the thermometer; the
thermometer doesn't report them back on its own. The widget picks up any alarm setting the thermometer
does report (ThermoPro TP920 family: 0x23/0x24/0x32 messages), and you can also enter an alarm in
Settings. The widget shows it next to the probe and turns the temp red once it's reached. This is
display only; it never changes the alarm in the TempPro app.

Build: `./gradlew :app:assembleDebug` (needs the Android SDK; set `sdk.dir` in `local.properties`).
Tests for the data formats: `./gradlew :app:testDebugUnitTest`.
