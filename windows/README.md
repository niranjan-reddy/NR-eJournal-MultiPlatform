# Windows WPF client

NR eJournal for Windows is version **5.1.5**, targeting `net9.0-windows`. Open `NRJournal.Windows.csproj` in Visual Studio with the .NET desktop development workload to build and run. The API base URL defaults to `http://localhost:8000`; set the `NR_JOURNAL_API` environment variable to the deployed HTTPS API URL before launching.

The client uses shared email/password API accounts and server-synchronized journal entries. Its nine-day opaque API session token is protected with Windows DPAPI for the current Windows user. OAuth authorization opens the system browser; after approval, return to the app and refresh drive status. Provider tokens remain on the API server.

Set the backend's provider app credentials and callback URLs as described in `../api/README.md`. The local development API URL uses HTTP; use HTTPS in deployed builds.

## Installer and uninstaller

On Windows, install the .NET 9 SDK and Inno Setup 6, then run `.\Build-Installer.ps1` from this directory. The script publishes a self-contained single-file `win-x64` app and compiles `installer\NR-eJournal.iss`. The offline setup executable is written to `publish\installer\NR-eJournal-Setup-5.1.5-x64.exe`; the installer and its generated uninstaller do not require Inno Setup or a separately installed .NET runtime.

The wizard presents `..\EULA.txt`, requires acceptance, allows custom install path selection, creates a Start Menu shortcut, and offers an optional desktop shortcut. Setup requires administrator approval. Installing over an older registered release silently uninstalls that release before installing 5.1.5; rerunning 5.1.5 overwrites the installed program files as a repair. User data in `%LOCALAPPDATA%\NR-eJournal` is outside the install directory and is retained during upgrade, repair, and uninstall. Newer releases are not downgraded. Setup and uninstall work offline, but journal authentication and synchronization still require the configured API. Builds are unsigned; Authenticode-sign the setup executable before distribution.
