# NR eJournal

NR eJournal is a multi-platform journal with separate projects for Angular web, Windows WPF, and Android (phone and tablet), backed by a shared Python API.

Current release: **5.1.5**.

## Projects

| Directory | Project |
|---|---|
| `web/` | Angular standalone application |
| `windows/` | .NET WPF desktop application |
| `android/` | Native Kotlin Android application |
| `api/` | FastAPI identity, journal, and cloud-drive OAuth service |

The clients use the API as the shared source of truth: an entry has an ID, occurrence date, creation date, subject, long-form journal text, and zero or more file attachments. API authorization scopes every read and write to the authenticated user. Once an account is used on multiple platforms, the same server-side journal is visible on each.

## Current implementation status

The API implements email/password accounts, server-side nine-day sessions, account-isolated encrypted journal records, and provider OAuth authorization/token refresh for Google Drive, OneDrive, and Dropbox. It creates a per-account backup file in the selected provider's app folder. The database is the shared source of truth; cloud-drive copies are secondary backups. Angular, Windows WPF, and Android clients use the same authentication and journal APIs.

No client IDs, secrets, or tokens are included. Before enabling a provider, create its OAuth application, configure the API callback URL and minimum required scopes, and set credentials in the API environment. The API uses Google Drive's app-data area, Microsoft's application folder, and Dropbox's app folder to avoid access to unrelated user files.

### Security and operations

The API hashes passwords with Argon2id, stores web sessions in HttpOnly cookies, and encrypts journal payloads and provider tokens at rest with separate server-side keys. Windows and Android must store their opaque API session token with OS-protected storage. TLS is required in deployment. The service can decrypt journal data, so this is not end-to-end encryption. The deployment operator must secure the database, keys, backups, logs, network, and provider app credentials.

## Run the API

See [`api/README.md`](api/README.md) for Python setup, key generation, provider OAuth app registration, database configuration, and deployment settings. Configure API and provider credentials before expecting drive authorization to work.

## Run the web app

Requirements: Node.js and npm.

```powershell
cd web
npm install
npm start
```

Open the localhost URL printed by Angular CLI. The web API URL defaults to `http://localhost:8000` in `web/src/index.html`; change the `api-base` meta value for a deployment. Configure the API CORS origin to match the web origin.

## Build native projects

* **Windows:** Open `windows/NRJournal.Windows.csproj` in Visual Studio with the .NET desktop development workload and a Windows target pack, then build and run. Set the API base URL as documented in its README.
* **Android:** Open `android/` in Android Studio with the Android SDK and Gradle support installed. Run on a phone or tablet emulator/device. Set the API base URL as documented in its README.

The Windows project requires the Windows Desktop .NET workload. The Android project requires Android Studio/SDK; those toolchains are not assumed to be installed in every development environment.

### Windows installer

On a Windows build machine with the .NET 9 SDK and Inno Setup 6 installed, run:

```powershell
cd windows
.\Build-Installer.ps1
```

This publishes a self-contained, single-file x64 WPF app and creates `windows/publish/installer/NR-eJournal-Setup-5.1.5-x64.exe`. The installer includes the runtime and EULA, asks for agreement, allows a custom destination, creates a Start Menu shortcut, and offers an optional desktop shortcut. Setup and uninstall can run without network access or a separately installed .NET runtime; using the journal still requires access to the configured API. Re-running the same version replaces app files (repair); installing an older version automatically uninstalls the registered previous version first. User session data under Local AppData is kept. Newer installed versions cannot be downgraded by this installer. Windows installation and uninstallation require administrator approval. The build does not sign the installer; Authenticode-sign it with the publisher's certificate before distribution.

The generated installer contains the self-contained Windows publish. `ISCC.exe` from Inno Setup 6 is required only to build the installer, not to install or uninstall it.

## Data and session notes

* User accounts use email and passwords; passwords require at least 12 characters with uppercase, lowercase, a digit, and a symbol.
* Server sessions expire after nine days. Web sessions are HttpOnly cookies; native clients use protected local token storage. A valid session is restored automatically; logout revokes it.
* Journal data is encrypted in the service database and scoped per user. Configure database backup and retain the encryption keys for recovery.
* Attachments are limited to 5 MB each and 10 per entry. Drive backups are attempted after changes; a failed cloud upload does not undo a saved entry.
* Email ownership verification, password reset/recovery, rate limiting, database migrations, and end-to-end encryption are not implemented. Add them before production deployment.

## Legal documents

`EULA.txt` is a general template, not legal advice and not a guarantee of protection in every jurisdiction. Have counsel review and customize it before distribution. `LICENSE.txt` grants free non-commercial use and circulation subject to its conditions.
