# Android client

Current app version: **5.1.5** (`versionCode` 50105).

Open this directory in Android Studio (Android SDK 35, JDK 17+, Gradle plugin downloaded by Android Studio) and run the `app` configuration. Compose layouts adapt to narrow and wide screens. The API URL defaults to `http://10.0.2.2:8000` for an Android emulator. Override it with `-PnrApiBase=https://your-api-host` for a deployment.

The app uses shared email/password API accounts and server-synchronized journal entries. Its nine-day opaque API session token is encrypted using Android Keystore-backed AES-GCM. OAuth opens the system browser and the app refreshes drive status when resumed. Provider tokens remain on the API server. Attachments are uploaded with the encrypted journal payload and subject to the API's 5 MB per-file and 10-per-entry limits.

The manifest allows cleartext traffic to support local emulator development. Do not ship that setting in a production build: use an HTTPS API endpoint and disable cleartext traffic for release variants. Set provider OAuth credentials and callback URLs on the API as described in `../api/README.md`.
