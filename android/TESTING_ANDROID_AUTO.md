# Testing Android Auto

How to verify TTS audio reaches Android Auto (issue #13) without a car, using
Google's Desktop Head Unit (DHU) emulator.

Not to be confused with **Android Automotive OS (AAOS)** system images in the
SDK - those emulate a full in-car OS for native automotive apps. This plugin
runs in a regular phone app projected *to* Android Auto, so DHU is the right
tool.

## Setup

1. Install the DHU package:
   ```
   sdkmanager "extras;google;auto"
   ```
   It lands in `$ANDROID_HOME/extras/google/auto/`.

2. On the phone (physical device, or a normal - not Automotive - emulator),
   open the **Android Auto** app and tap the version number in its settings
   10 times to unlock developer settings.

3. In those developer settings, enable **Unknown sources** and
   **Start head unit server**.

4. Connect the phone via USB and forward the port:
   ```
   adb forward tcp:5277 tcp:5277
   ```

5. Run the emulator:
   ```
   $ANDROID_HOME/extras/google/auto/desktop-head-unit
   ```
   A window simulating the car display opens.

## Verifying the fix

Run the example app with the TTS plugin and call `speak()`. Audio should come
out of the desktop speakers through the DHU window. Before the `MediaSession`
fix in `AudioFocusController.kt`, the car's media player would duck/resume on
schedule but no sound would actually play.
