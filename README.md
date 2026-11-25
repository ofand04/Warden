# Warden

Anti-theft alarm for a phone that is charging in a public place.

Arm it while plugged in. If the cable is pulled, Warden:

- locks the screen and turns fingerprint/face unlock off until the alarm ends,
- plays a hard-clipped siren on the alarm stream at maximum volume, through the built-in speaker, and puts the volume back to maximum ten times a second so the volume keys cannot lower it,
- keeps going when the charger is plugged back in. It only stops once the phone is unlocked with its PIN, pattern or password,
- optionally takes a photo with the front and the back camera about once a second and sends them to your Telegram contact.

Turning Warden off while it is armed also asks for the phone password.

The siren is synthesized at runtime by `Siren.kt`; the project does not contain a separate WAV, MP3 or other siren audio file.

## Sending the photos

| Channel | How it works |
|---------|--------------|
| Telegram | The only supported delivery channel. Photos are sent automatically through your Telegram bot as an album and are never written to disk. |

Telegram setup: talk to `@BotFather`, create a bot, copy the token, open the bot, press Start, paste the token in Warden and tap **Find my chat**. **Send test selfies** runs the whole path once.

## First launch

Warden asks for camera access, notification permission and device admin, one after the other. Camera access and Telegram are optional for the core alarm: without them, charger removal still activates the siren and screen lock, but no photos are captured or delivered. A screen lock and device-admin access are required. The checklist also shows battery optimisation and Do Not Disturb access.

While armed, Warden keeps a partial CPU wake lock so charger monitoring continues with the display off, and stores the last charger state so a sticky-service restart can detect a cable removal that happened while the process was being recreated. This uses more battery while armed. Exempt Warden from battery optimisation and allow background/autostart activity in the phone manufacturer's battery settings for best reliability.

## Known limits

- Android has no "camera always" permission. Warden needs the camera granted, and a service that started while the app was on screen. After a reboot the siren and lock still work, but photos resume only after you open Warden once.
- Many phones cannot run both cameras at once. Where that is the case the two shots are taken one after the other, so the real interval is a bit above one second.
- Smart Lock (trusted places or devices) can unlock the phone without the password. Turn it off for full protection.
- Powering the phone off, or putting it in airplane mode from the lock screen, cannot be blocked by an app.

## Build

Open the folder in Android Studio (JDK 17), or run `gradle :app:assembleRelease` with Gradle 8.10+.

## Releases

Push a tag such as `v1.0.0` (or run the **Release** workflow by hand) and GitHub Actions builds a signed APK and publishes it to Releases together with a SHA-256 file.

Add these repository secrets to keep the same signing key between releases: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. Without them the workflow signs with a throwaway key, which installs fine but cannot update a previous install.

## Author

[github.com/ofand04](https://github.com/ofand04)
