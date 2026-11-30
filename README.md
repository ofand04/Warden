# Warden

Anti-theft alarm for a phone that is charging in a public place. Turn it on while plugged in. If the cable is pulled:

- the screen locks and fingerprint/face unlock is switched off until the alarm ends,
- a siren sounds on the alarm stream at maximum volume through the built-in speaker; the volume is forced back to maximum on every change, so the volume keys cannot lower it,
- plugging the charger back in does **not** stop it. The alarm ends only when the phone is unlocked with its PIN, pattern or password,
- both cameras take a photo about once a second and the photos are sent to your Telegram chat.

Turning Warden off while it is on also asks for the phone password.

## Telegram setup

Photos are sent through a Telegram bot, which is the only fully automatic channel (WhatsApp and Signal have no silent send). Talk to `@BotFather`, create a bot and copy the token. Open your bot and press Start. In Warden go to Settings, paste the token, tap **Find my chat**, then **Send test selfies** to try the whole path.

## First launch

Warden asks for camera access, then device admin. The notification permission is requested when you turn it on. A card on the main screen lists anything still missing.

## Diagnostics

Settings has a **Test siren** button and an **Event log** that records every power broadcast, each alarm step and the camera and Telegram results. It holds technical events only: no tokens, chat ids or photos.

## Known limits

- Android has no "camera always" permission. Photos need camera access and a service that was started while the app was on screen. After a reboot the siren and lock still work; photos resume once you open Warden.
- Many phones cannot run both cameras at once; then the two shots are taken one after the other and the interval is a little over a second.
- Smart Lock can unlock a phone without the password. Turn it off for full protection.
- Powering off the phone, or airplane mode from the lock screen, cannot be blocked by an app.
- Set battery to Unrestricted and allow autostart in your phone maker's settings. Some brands stop background services otherwise.

## Build

Open in Android Studio (JDK 21) or run `./gradlew assembleRelease`.

## Releases

Push a tag such as `v1.0.0` (or run the **Release** workflow by hand) and GitHub Actions builds a signed APK and publishes it to Releases. Run `tools/make_keystore.sh` once and add the printed values as repository secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) so every release can update the previous install. Without them a throwaway key is used, and you must uninstall first (turn off Warden's device admin before that).

## Credits and license

Warden's charger-watching service, arming flow and siren playback follow the design of the open-source app Stay Put by Y20K, which is MIT licensed. The license text, including that copyright notice, is in `LICENSE.md`.

Author: [github.com/ofand04](https://github.com/ofand04)
