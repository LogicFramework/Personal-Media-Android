# Privacy policy — Personal Media (Android)

*Draft for the store listing. Fill in the two fields marked ⟨…⟩, have it read by whoever is responsible for the app, and publish it at a public web address (Google Play requires a URL, not a file).*

Last updated: ⟨date⟩ · Contact: ⟨support email shown in the store listing⟩

## What this app is
Personal Media is a client for a **Personal Media Server that you or your administrator runs**. The developer of the app does not run a server for you, does not receive your data, and has no access to your library, your account or your viewing history.

## What the app stores on your device
- The address and name of each server you add, and the server's identifier.
- Your sign-in credentials for each server (an access token and a refresh token), encrypted with a key held in the Android Keystore. They are removed when you sign out or remove the server.
- Your email address as the server returns it, shown on the account screen.
- Cached lists, pictures and playback positions, kept per server and cleared when you sign out, remove the server or clear the app's storage.
- Your language and display choices.

Backups of this data are switched off (`allowBackup=false`).

## What the app sends, and to whom
The app talks only to the servers you add. It sends them your email address and the one-time code during sign-in, the name and platform of your device (for example "Pixel 8", "android"), the requests needed to browse and play media, and your playback position so the server can remember where you stopped. Which data a server keeps and for how long is decided by that server's administrator; ask them. The administrators of a server can read the watch history of its members (who watched what and when); the server's own documentation (`docs/PRIVACY.md` in the server repository) says what a server stores.

If a server requires a human check, sign-in continues in your web browser on the server's own page. That page may use a third-party service such as Google reCAPTCHA, under the server's and that provider's terms, not under this app.

**Casting.** If you use casting, the app uses Google's Cast framework and, on your home network, DLNA discovery. These find devices on your local network and send them the address of the stream. See Google's privacy policy for the Cast framework.

## What the app does not do
No advertising, no analytics, no crash-reporting service, no tracking, no location, no contacts, no microphone, no camera. Nothing is sold or shared with the developer.

## Network security
Servers should use HTTPS. Plain HTTP is accepted only for servers on a private home network address; the app refuses plain HTTP to a public address.

## Your choices
Sign out, remove a server, or clear the app's storage to delete everything the app holds on your device. To have the data on a server deleted, ask that server's administrator.

## Children
The app is a general media player and is not directed at children.

## Changes
Changes to this policy will be published at the same address with a new date.
