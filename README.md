# fooprint

An Android print service and a small application for printers their makers
left without a real driver. The first one: the PeriPage / Munbyn **A40**
thermal A4 printer, plugged into the phone's USB port or paired over
Bluetooth.

- Any application prints to it through Android's own **Print** menu, once the
  service is turned on (Settings, Connected devices, Printing).
- The application prints a test page, an image or a PDF, chosen or shared from
  another application, and sets the darkness (0 to 5, 4 by default).
- No network permission, no dependency but Kotlin's: nothing printed leaves
  the phone but to the printer. Bluetooth printers are those paired in the
  system's settings: no scanning, no location.

The protocol is the printer's own, "XPP", as reverse engineered and verified
for the CUPS driver: [printer-driver-peripage-a40](https://codeberg.org/djibian/printer-driver-peripage-a40),
`XPP-protocol.md`.

## Building

A JDK 17 or newer and the Android SDK (platform 36).

```sh
./gradlew :app:testDebugUnitTest   # the protocol and the dithering, no phone needed
./gradlew :app:assembleDebug       # org.foopgp.fooprint.dev, debug key
./gradlew :app:bundleRelease       # for Google Play, with keystore.properties
```

A trial build takes a suffix: `-Ptry=d1` gives `0.1.0d1`.

## Licence

GPL-3.0-only.
