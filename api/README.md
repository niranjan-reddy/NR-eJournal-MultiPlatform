# NR eJournal API

FastAPI service for shared identity, isolated journal data, and server-side cloud-drive authorization.

Current API version: **5.1.5**.

## Local development

Requires Python 3.11+.

```powershell
cd api
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt
python -m app.keys
Copy-Item .env.example .env
```

Paste the two generated key values into `.env`, then add any configured provider credentials. Keep `.env` private and out of source control. Start the API with:

```powershell
python -m uvicorn app.main:app --env-file .env --reload --host 127.0.0.1 --port 8000
```

Swagger UI is at `http://127.0.0.1:8000/docs`. `DATABASE_URL` defaults to a local SQLite database. The example uses `COOKIE_SECURE=false` for local HTTP only. Use managed PostgreSQL in production, configure HTTPS, set `COOKIE_SECURE=true`, and supply persistent, independently generated secrets. For cross-site web/API domains, use `COOKIE_SAMESITE=none` with HTTPS and a narrowly configured CORS origin. Back up the database and retain the same encryption keys across restarts. Losing `JOURNAL_DATA_KEY` or `TOKEN_ENCRYPTION_KEY` makes stored content or drive credentials unrecoverable.

## Identity and isolation

Registration and login use an email address plus a password of at least 12 characters with uppercase, lowercase, a digit, and a symbol. Passwords are Argon2id hashes. Email uniqueness is case-insensitive. Login creates a server-side opaque session with a nine-day expiry; every successful login revalidates the password and creates a fresh session. Web sessions use an HttpOnly cookie; Windows and Android receive the opaque session token and must store it with OS-protected storage. Logout revokes the server session.

Every journal query is constrained by the authenticated account ID. Entry payloads and cloud OAuth tokens are encrypted at rest using separate Fernet keys. Cross-account reads and writes return 404. API transport must use HTTPS in deployment. This is application-level isolation, not end-to-end encryption: the API service can decrypt content to serve it and create drive backups.

## Drive authorization

The authenticated client requests `POST /oauth/{google-drive|onedrive|dropbox}/authorize`, then opens the returned URL in a system browser. OAuth `state` is random, single-use, expires after ten minutes, and binds the callback to the initiating account. Tokens are encrypted in the API database and refreshed server-side. The service writes a per-account `nr-ejournal-backup.json` in Google Drive appDataFolder, OneDrive appRoot, or Dropbox app folder. The API database remains the shared source of truth across platforms; cloud backups are secondary copies and no cloud-to-database restore is implemented yet. Failed backups are reported without rolling back a saved journal entry. Provider copies contain readable journal data protected by the cloud provider's account security; server-side encryption is not end-to-end encryption.

Create separate provider OAuth applications and configure the callback URL exactly as registered. Required scopes are restricted to provider app-folder access. Google may require enabling Drive API and consent-screen verification. Microsoft needs delegated app-folder permissions. Dropbox needs an app-folder app. Provider approval, production registration, HTTPS hostnames, quotas, and credentials are deployment prerequisites; until configured, the API returns 503 for drive authorization.

Production web/API deployments on different sites need `COOKIE_SAMESITE=none`, `COOKIE_SECURE=true`, and exact CORS origins. Configure reverse-proxy and application access logs to redact `/oauth/callback` query strings, which contain short-lived authorization codes and state values.

## API shape

* `POST /auth/register`, `POST /auth/login` — `{ "email", "password", "platform": "web|windows|android" }`
* `GET /auth/me`, `POST /auth/logout`
* `GET /entries`, `PUT /entries/{uuid}`, `DELETE /entries/{uuid}`
* `GET /drive/status`, `POST /oauth/{provider}/authorize` (JSON: `{"platform":"web|windows|android"}`), `GET /oauth/callback`

The entry payload has `occurredOn`, `dateEntered`, `subject`, `journal`, and `attachments` (`name`, `type`, `size`, `dataUrl`).
