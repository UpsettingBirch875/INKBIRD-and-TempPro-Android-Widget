# Changelog

Each version's APK, from 2.6 on, is in the [apk folder](apk/).
The version number is shown in the widget's bottom-left corner and next to the Probe Debug title.

## 2.7
- More INKBIRD models: INT-14P, INT-14S, INT-22, INT-54, INT-51, INT-12, INT-12E, INT-12P, INT-31,
  INT-21, INT-11C, INT-11S, IBT-2X and IBT-4XS, alongside the ING14. Worked out from the INKBIRD app;
  only the ING14 has been tried with a real device.
- Several INKBIRD devices at once, such as a second ING14 hub. They share the INKBIRD column, and each
  gets its own section in Settings (nickname, probe names and icons, Remove). Your existing ING14 probe
  names and icons move to your current hub.
- Up to 8 probes per column (INKBIRD and TempPro). The widget shows 4 rows until a column needs more,
  then up to 8 with smaller text. Make the widget taller for 7-8 rows.

## 2.6
- Version number shown on the widget (bottom left) and in the Probe Debug app (next to the title).

## 2.5
- Fix: the widget could keep the INKBIRD hub from reconnecting (in 2.3 it rejoined 3 seconds after
  stepping out, while Android was still keeping the link up). Every connection is now released on a
  schedule, and the widget rejoins only once the link has stayed up 15 seconds without it.
- The widget keeps showing the last temps during those short gaps.

## 2.4
- The widget joins as a ride-along ("opportunistic") Bluetooth client that never holds the connection,
  so a thermometer is free the moment its app lets go. The app now targets Android 11 for this.
- Waits 15 seconds after an app connects before joining, so the app's own setup is never disturbed.
- No more timed reads: TempPro thermometers are listen-only; the INKBIRD hub is read only if it stops
  sending temps by itself.
- Settings: "Widget reading" switch to leave the thermometers completely to their apps.

## 2.3
- TempPro probe alarms shown next to each probe ("⏰ 203°"); the temp turns red and the clock becomes a
  bell once the alarm is reached. Alarms are picked up when the thermometer reports them, or entered in
  Settings (display only; never changes the TempPro app's alarms).
- Each TempPro thermometer gets its own settings: nickname, probe names, icons and alarms, and a Remove
  button. Several thermometers share the TempPro column.
- Debug readout lists every kind of message received.

## 2.2
- Probe Debug app icon: probe temps, a Debug button and Settings.
- Settings: temperature unit; each column's name and colour; each probe's name and icon.

## 2.1
- TempPro column works with the ThermoPro TP938 (TP920 family) as well as the TempSpike family, chosen
  by the thermometer's Bluetooth service rather than its name.
- Right column renamed TempPro.

## 2.0 (second build)
- New look: INKBIRD on the left with all 4 probes, TempSpike on the right in orange, probe temps only.
- Finds a thermometer whose name Android has lost; status readout for troubleshooting.

## 2.0
- Widget only: reads along on the connections the TempPro and INKBIRD apps open, so both apps keep
  working.

## 1.1
- Pause button for pairing new probes in the INKBIRD app; TempSpike pushed readings.

## 1.0
- First version: app and Home screen widget connecting to the thermometers directly.
