# INKBIRD-and-TempPro-Android-Widget
allows users to read thermometer readings from TempPro app and INKBIRD app via a single widget on home screen.

## Probe Temps widget

**Download:** the APKs are in the [apk folder](apk/) (newest: [ProbeTemps-v2.7.apk](apk/ProbeTemps-v2.7.apk)).
What changed in each version: [CHANGELOG.md](CHANGELOG.md).

A Home screen widget that shows the probe temps from INKBIRD hubs and thermometers (left) and
ThermoPro thermometers (right, "TempPro", in orange), while the TempPro and INKBIRD apps keep working
as usual. Only probe (food) temps are shown; the grill readings are left out. Each column shows up to
8 probes from any number of devices, for example two ING14 hubs; with more than 4 the text gets smaller.

How it works (built so the TempPro and INKBIRD apps work exactly as without it):
- The widget never connects to a thermometer itself. When TempPro or INKBIRD connects, Android shares
  that Bluetooth connection, and the widget reads along on it.
- It joins as Android's "opportunistic" client: it never holds the connection, so the moment the app's
  connection ends the thermometer is free again and the app can always reconnect. (Android only allows
  this for apps targeting Android 11, which is why `targetSdk` is 30.)
- Safety net: it steps out of every connection regularly (ride-along every 60 s; a normal client, on
  phones that refuse ride-along, every 30 s) and rejoins only once the link has stayed up 15 seconds
  without it, i.e. an app really holds it. Otherwise the link drops and the app can find its thermometer.
- It waits 15 seconds after an app connects before joining, so the app's own setup is never disturbed.
- TempPro thermometers: it only listens, never reads or writes. INKBIRD hub: one read on joining, and
  after that a read only if the hub stops sending temps by itself (at most every 30 seconds).
- Settings has a switch to turn the widget's reading off entirely.
- Its background reader starts by itself when either app connects to a thermometer, and stops after
  15 minutes with neither connected.
- Probes newly paired in the INKBIRD app show up on their own (the hub reports which slots are in use).
- INKBIRD models, worked out from the INKBIRD app (all send temps on characteristic FF01 of service
  FF00; they differ in probe count, bytes per probe and unit). Only the ING14 has been tried with a
  real device:

  | Model | Bluetooth names | Probes |
  |---|---|---|
  | ING14 / INT-14-BW | ING14, INT-14-BW, INT-14-BW_WH | 4 |
  | INT-14P | INT-14P-BW | 4 |
  | INT-14S | INT-14S-BW, ING14S | 4 |
  | INT-22 | INT-22-BW, INT-22-BW-P, INT-22I-BW, ING22, GB22 | 4 |
  | INT-54 | INT-54-BW, ING54 | 4 |
  | INT-51 | INT-51-B, INT-51E-B, ING51 | 1 |
  | INT-12 | INT-12-BW, INT-12I-BW | 2 |
  | INT-12E | INT-12E-BW | 2 |
  | INT-12P | INT-12P-BW, ING12P | 2 |
  | INT-31 | INT-31-BW, INT-31-RW, INT-31E-RW, ING31R | 1 |
  | INT-21 | INT-21-B | 1 |
  | INT-11C | INT-11C-B | 1 |
  | INT-11S | INT-11S-B | 1 |
  | IBT-2X | Inkbird@IBT-2X-B | 2 |
  | IBT-4XS | INKBIRD@IBT-4XB | 4 |

  Not covered: models the INKBIRD app finds by other means than their name (IBT-4RT, IBT-24S), the
  Wi-Fi-first IBT-26S, BBQ-4BW and IBT-4WB, the INT-33, INT-11I and INT-11P, and smoker controllers.
- ThermoPro models are told apart by their Bluetooth service, not their name, so new models of a known
  family work without changes: the TempSpike family (TP963, TP962, TP970...) and the TP920 family
  (TP938, TP25, TP920, TP930...). Several ThermoPro thermometers at once share the TempPro column.
- TempPro reconnects by address without searching, so Android may not know a thermometer's name. The
  widget then checks the connection for a ThermoPro service, and remembers the address for next time.

Setup: install, open the Probe Debug icon once to allow Nearby devices, then add the widget from your
Home screen's widget list. Tapping a thermometer on the widget opens its app.

The **Probe Debug** app icon opens a screen with the same probe temps, a **Debug** button (connections
seen, what was joined, messages received and the last raw data) and a settings gear. Settings: the
temperature unit and each column's name and colour. Each INKBIRD hub or thermometer and each TempPro
thermometer the widget has read gets its own section: a nickname, and a name and icon per probe (plus
an alarm for TempPro probes). With two devices of the same model, unnamed probes show as "ING14 1 P1"
and "ING14 2 P1" until you give the devices nicknames.

TempPro alarms: the TempPro app keeps alarm settings itself and sends them to the thermometer; the
thermometer doesn't report them back on its own. The widget picks up any alarm setting the thermometer
does report (ThermoPro TP920 family: 0x23/0x24/0x32 messages), and you can also enter an alarm in
Settings. The widget shows it next to the probe and turns the temp red once it's reached. This is
display only; it never changes the alarm in the TempPro app.

Build: `./gradlew :app:assembleDebug` (needs the Android SDK; set `sdk.dir` in `local.properties`).
Tests for the data formats: `./gradlew :app:testDebugUnitTest`.
