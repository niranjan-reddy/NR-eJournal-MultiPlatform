from __future__ import annotations

import base64
import hashlib
import json
import os
import secrets
from datetime import date, datetime, timedelta, timezone
from typing import Any, Literal
from urllib.parse import urlencode
from uuid import UUID, uuid4

import httpx
from cryptography.fernet import Fernet, InvalidToken
from fastapi import Depends, FastAPI, HTTPException, Request, Response
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import HTMLResponse, RedirectResponse
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import BaseModel, ConfigDict, EmailStr, Field, field_validator
from pwdlib import PasswordHash
from sqlalchemy import DateTime, ForeignKey, String, Text, create_engine, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import DeclarativeBase, Mapped, Session, mapped_column, sessionmaker


def required_key(name: str) -> bytes:
    value = os.getenv(name)
    if not value:
        raise RuntimeError(f"{name} must be set. Generate keys with: python -m app.keys")
    return value.encode()


TOKEN_CIPHER = Fernet(required_key("TOKEN_ENCRYPTION_KEY"))
DATA_CIPHER = Fernet(required_key("JOURNAL_DATA_KEY"))
DATABASE_URL = os.getenv("DATABASE_URL", "sqlite:///./nr_ejournal.db")
FRONTEND_ORIGIN = os.getenv("APP_REDIRECT_ORIGIN", "http://localhost:4200").rstrip("/")
COOKIE_SECURE = os.getenv("COOKIE_SECURE", "true").lower() == "true"
COOKIE_SAMESITE = os.getenv("COOKIE_SAMESITE", "lax").lower()
if COOKIE_SAMESITE not in {"lax", "strict", "none"}:
    raise RuntimeError("COOKIE_SAMESITE must be lax, strict, or none.")

engine = create_engine(
    DATABASE_URL,
    connect_args={"check_same_thread": False} if DATABASE_URL.startswith("sqlite") else {},
)
SessionLocal = sessionmaker(bind=engine, expire_on_commit=False)
password_hash = PasswordHash.recommended()
bearer = HTTPBearer(auto_error=False)
SESSION_DAYS = 9
MAX_ATTACHMENT_BYTES = 5 * 1024 * 1024
MAX_ATTACHMENT_COUNT = 10
PROVIDERS = {"google-drive", "onedrive", "dropbox"}


class Base(DeclarativeBase):
    pass


class User(Base):
    __tablename__ = "users"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=lambda: str(uuid4()))
    email: Mapped[str] = mapped_column(String(320), unique=True, index=True)
    password_hash: Mapped[str] = mapped_column(String(512))
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=lambda: datetime.now(timezone.utc))


class LoginSession(Base):
    __tablename__ = "login_sessions"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=lambda: str(uuid4()))
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True)
    token_hash: Mapped[str] = mapped_column(String(64), unique=True, index=True)
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), index=True)


class JournalRecord(Base):
    __tablename__ = "journal_entries"
    id: Mapped[str] = mapped_column(String(36), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True)
    occurred_on: Mapped[str] = mapped_column(String(10), index=True)
    encrypted_content: Mapped[str] = mapped_column(Text)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=lambda: datetime.now(timezone.utc))


class DriveConnection(Base):
    __tablename__ = "drive_connections"
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), primary_key=True)
    provider: Mapped[str] = mapped_column(String(32))
    encrypted_access_token: Mapped[str] = mapped_column(Text)
    encrypted_refresh_token: Mapped[str | None] = mapped_column(Text, nullable=True)
    expires_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    backup_file_id: Mapped[str | None] = mapped_column(String(512), nullable=True)
    sync_error: Mapped[str | None] = mapped_column(Text, nullable=True)


class OAuthAttempt(Base):
    __tablename__ = "oauth_attempts"
    state_hash: Mapped[str] = mapped_column(String(64), primary_key=True)
    user_id: Mapped[str] = mapped_column(ForeignKey("users.id", ondelete="CASCADE"), index=True)
    provider: Mapped[str] = mapped_column(String(32))
    platform: Mapped[str] = mapped_column(String(16), default="web")
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), index=True)


Base.metadata.create_all(engine)


class Credentials(BaseModel):
    email: EmailStr
    password: str = Field(min_length=12, max_length=128)
    platform: Literal["web", "windows", "android"] = "web"

    @field_validator("password")
    @classmethod
    def secure_password(cls, value: str) -> str:
        if not any(char.islower() for char in value) or not any(char.isupper() for char in value):
            raise ValueError("Password must contain an uppercase and a lowercase letter.")
        if not any(char.isdigit() for char in value) or not any(not char.isalnum() for char in value):
            raise ValueError("Password must contain a number and a symbol.")
        return value


class EntryAttachment(BaseModel):
    name: str = Field(min_length=1, max_length=255)
    type: str = Field(default="application/octet-stream", max_length=255)
    size: int = Field(ge=0, le=MAX_ATTACHMENT_BYTES)
    dataUrl: str = Field(max_length=7_500_000)

    @field_validator("dataUrl")
    @classmethod
    def validate_data_url(cls, value: str, info: Any) -> str:
        if not value.startswith("data:") or "," not in value:
            raise ValueError("Attachment must be encoded as a data URL.")
        try:
            payload = base64.b64decode(value.split(",", 1)[1], validate=True)
        except (ValueError, base64.binascii.Error) as error:
            raise ValueError("Attachment data is invalid.") from error
        if len(payload) > MAX_ATTACHMENT_BYTES:
            raise ValueError("Each attachment must be 5 MB or smaller.")
        if "size" in info.data and info.data["size"] != len(payload):
            raise ValueError("Attachment size does not match its content.")
        return value


class JournalEntryInput(BaseModel):
    model_config = ConfigDict(populate_by_name=True)
    occurred_on: date = Field(alias="occurredOn")
    date_entered: datetime = Field(alias="dateEntered")
    subject: str = Field(default="", max_length=160)
    journal: str = Field(min_length=1, max_length=1_000_000)
    attachments: list[EntryAttachment] = Field(default_factory=list, max_length=MAX_ATTACHMENT_COUNT)


class OAuthStart(BaseModel):
    platform: Literal["web", "windows", "android"] = "web"


def get_db():
    db = SessionLocal()
    try:
        yield db
    finally:
        db.close()


def digest(value: str) -> str:
    return hashlib.sha256(value.encode()).hexdigest()


def session_token() -> str:
    return secrets.token_urlsafe(48)


def cookie_settings() -> dict[str, Any]:
    return {
        "httponly": True,
        "secure": COOKIE_SECURE,
        "samesite": COOKIE_SAMESITE,
        "max_age": SESSION_DAYS * 24 * 60 * 60,
        "path": "/",
    }


def issue_session(db: Session, user: User, platform: str, response: Response) -> dict[str, Any]:
    token = session_token()
    db.add(LoginSession(
        user_id=user.id,
        token_hash=digest(token),
        expires_at=datetime.now(timezone.utc) + timedelta(days=SESSION_DAYS),
    ))
    db.commit()
    response.set_cookie("nr_session", token, **cookie_settings())
    result: dict[str, Any] = {"user": {"id": user.id, "email": user.email}, "expires_in": SESSION_DAYS * 86400}
    if platform != "web":
        result["session_token"] = token
    return result


def current_user(
    request: Request,
    credentials: HTTPAuthorizationCredentials | None = Depends(bearer),
    db: Session = Depends(get_db),
) -> User:
    token = credentials.credentials if credentials else request.cookies.get("nr_session")
    if not token:
        raise HTTPException(status_code=401, detail="Authentication required.")
    login = db.scalar(select(LoginSession).where(LoginSession.token_hash == digest(token)))
    if login is None:
        raise HTTPException(status_code=401, detail="Session is invalid.")
    expires_at = login.expires_at
    if expires_at.tzinfo is None:
        expires_at = expires_at.replace(tzinfo=timezone.utc)
    if expires_at <= datetime.now(timezone.utc):
        db.delete(login)
        db.commit()
        raise HTTPException(status_code=401, detail="Session expired. Log in again.")
    user = db.get(User, login.user_id)
    if user is None:
        raise HTTPException(status_code=401, detail="Account no longer exists.")
    return user


def normalize_email(email: str) -> str:
    return email.strip().casefold()


def provider_config(provider: str) -> dict[str, str]:
    if provider == "google-drive":
        config = {
            "client_id": os.getenv("GOOGLE_CLIENT_ID", ""),
            "client_secret": os.getenv("GOOGLE_CLIENT_SECRET", ""),
            "redirect_uri": os.getenv("GOOGLE_REDIRECT_URI", ""),
            "authorize_url": "https://accounts.google.com/o/oauth2/v2/auth",
            "token_url": "https://oauth2.googleapis.com/token",
        }
    elif provider == "onedrive":
        tenant = os.getenv("MICROSOFT_TENANT", "common")
        base = f"https://login.microsoftonline.com/{tenant}/oauth2/v2.0"
        config = {
            "client_id": os.getenv("MICROSOFT_CLIENT_ID", ""),
            "client_secret": os.getenv("MICROSOFT_CLIENT_SECRET", ""),
            "redirect_uri": os.getenv("MICROSOFT_REDIRECT_URI", ""),
            "authorize_url": f"{base}/authorize",
            "token_url": f"{base}/token",
        }
    elif provider == "dropbox":
        config = {
            "client_id": os.getenv("DROPBOX_CLIENT_ID", ""),
            "client_secret": os.getenv("DROPBOX_CLIENT_SECRET", ""),
            "redirect_uri": os.getenv("DROPBOX_REDIRECT_URI", ""),
            "authorize_url": "https://www.dropbox.com/oauth2/authorize",
            "token_url": "https://api.dropboxapi.com/oauth2/token",
        }
    else:
        raise HTTPException(status_code=404, detail="Unsupported cloud drive.")
    if not config["client_id"] or not config["client_secret"] or not config["redirect_uri"]:
        raise HTTPException(status_code=503, detail=f"{provider} OAuth is not configured on this server.")
    return config


def oauth_scopes(provider: str) -> str:
    if provider == "google-drive":
        return "https://www.googleapis.com/auth/drive.appdata"
    if provider == "onedrive":
        return "offline_access Files.ReadWrite.AppFolder"
    return "files.content.read files.content.write"


async def exchange_code(provider: str, code: str, config: dict[str, str]) -> dict[str, Any]:
    data: dict[str, str] = {
        "code": code,
        "grant_type": "authorization_code",
        "redirect_uri": config["redirect_uri"],
        "client_id": config["client_id"],
        "client_secret": config["client_secret"],
    }
    async with httpx.AsyncClient(timeout=20) as client:
        response = await client.post(config["token_url"], data=data)
    if response.is_error:
        raise HTTPException(status_code=502, detail="Cloud provider token exchange failed.")
    return response.json()


def decrypt(value: str) -> str:
    try:
        return TOKEN_CIPHER.decrypt(value.encode()).decode()
    except (InvalidToken, ValueError) as error:
        raise HTTPException(status_code=500, detail="Stored cloud authorization cannot be decrypted.") from error


async def valid_access_token(db: Session, connection: DriveConnection) -> str:
    expires_at = connection.expires_at
    if expires_at and expires_at.tzinfo is None:
        expires_at = expires_at.replace(tzinfo=timezone.utc)
    if expires_at is None or expires_at > datetime.now(timezone.utc) + timedelta(minutes=2):
        return decrypt(connection.encrypted_access_token)
    if not connection.encrypted_refresh_token:
        raise HTTPException(status_code=409, detail="Cloud authorization expired. Reconnect the drive.")
    provider = connection.provider
    config = provider_config(provider)
    data = {
        "grant_type": "refresh_token",
        "refresh_token": decrypt(connection.encrypted_refresh_token),
        "client_id": config["client_id"],
        "client_secret": config["client_secret"],
    }
    async with httpx.AsyncClient(timeout=20) as client:
        response = await client.post(config["token_url"], data=data)
    if response.is_error:
        raise HTTPException(status_code=409, detail="Cloud authorization expired. Reconnect the drive.")
    tokens = response.json()
    connection.encrypted_access_token = TOKEN_CIPHER.encrypt(tokens["access_token"].encode()).decode()
    if tokens.get("refresh_token"):
        connection.encrypted_refresh_token = TOKEN_CIPHER.encrypt(tokens["refresh_token"].encode()).decode()
    connection.expires_at = datetime.now(timezone.utc) + timedelta(seconds=int(tokens.get("expires_in", 3600)))
    db.commit()
    return tokens["access_token"]


async def write_drive_backup(db: Session, user: User, connection: DriveConnection) -> None:
    rows = db.scalars(select(JournalRecord).where(JournalRecord.user_id == user.id)).all()
    entries = [json.loads(DATA_CIPHER.decrypt(row.encrypted_content.encode())) for row in rows]
    payload = json.dumps({"schema": 1, "entries": entries}, ensure_ascii=False).encode()
    token = await valid_access_token(db, connection)
    headers = {"Authorization": f"Bearer {token}"}
    async with httpx.AsyncClient(timeout=45) as client:
        if connection.provider == "google-drive":
            metadata: dict[str, Any] = {"name": "nr-ejournal-backup.json"}
            upload_url = "https://www.googleapis.com/upload/drive/v3/files"
            if connection.backup_file_id:
                upload_url = f"{upload_url}/{connection.backup_file_id}"
                initiate = await client.patch(
                    upload_url,
                    params={"uploadType": "resumable"},
                    headers={
                        **headers,
                        "Content-Type": "application/json; charset=UTF-8",
                        "X-Upload-Content-Type": "application/json",
                        "X-Upload-Content-Length": str(len(payload)),
                    },
                    json=metadata,
                )
            else:
                metadata["parents"] = ["appDataFolder"]
                initiate = await client.post(
                    upload_url,
                    params={"uploadType": "resumable", "fields": "id"},
                    headers={
                        **headers,
                        "Content-Type": "application/json; charset=UTF-8",
                        "X-Upload-Content-Type": "application/json",
                        "X-Upload-Content-Length": str(len(payload)),
                    },
                    json=metadata,
                )
            resumable_url = initiate.headers.get("Location", "")
            if initiate.is_error:
                response = initiate
            elif not resumable_url.startswith("https://www.googleapis.com/upload/drive/"):
                connection.sync_error = "Google Drive did not return a valid resumable upload URL."
                db.commit()
                raise HTTPException(status_code=502, detail="Cloud-drive backup could not be started.")
            else:
                response = await client.put(
                    resumable_url,
                    headers={**headers, "Content-Type": "application/json"},
                    content=payload,
                )
                if response.is_success and response.json().get("id"):
                    connection.backup_file_id = response.json()["id"]
        elif connection.provider == "onedrive":
            response = await client.put(
                "https://graph.microsoft.com/v1.0/me/drive/special/approot:/nr-ejournal-backup.json:/content",
                headers={**headers, "Content-Type": "application/json"},
                content=payload,
            )
            if response.is_success:
                connection.backup_file_id = response.json().get("id")
        else:
            response = await client.post(
                "https://content.dropboxapi.com/2/files/upload",
                headers={
                    **headers,
                    "Dropbox-API-Arg": json.dumps({"path": "/nr-ejournal-backup.json", "mode": "overwrite", "autorename": False}),
                    "Content-Type": "application/octet-stream",
                },
                content=payload,
            )
            if response.is_success:
                connection.backup_file_id = response.json().get("id")
    if response.is_error:
        connection.sync_error = f"Provider returned HTTP {response.status_code}."
        db.commit()
        raise HTTPException(status_code=502, detail="Entry was saved, but cloud-drive backup failed.")
    connection.sync_error = None
    db.commit()


def entry_payload(row: JournalRecord) -> dict[str, Any]:
    try:
        return json.loads(DATA_CIPHER.decrypt(row.encrypted_content.encode()))
    except (InvalidToken, ValueError) as error:
        raise HTTPException(status_code=500, detail="Journal content could not be decrypted.") from error


def create_app() -> FastAPI:
    application = FastAPI(title="NR eJournal API", version="5.1.5")
    origins = [origin.strip() for origin in os.getenv("CORS_ORIGINS", FRONTEND_ORIGIN).split(",") if origin.strip()]
    application.add_middleware(
        CORSMiddleware,
        allow_origins=origins,
        allow_credentials=True,
        allow_methods=["GET", "POST", "PUT", "DELETE", "OPTIONS"],
        allow_headers=["Authorization", "Content-Type"],
    )

    @application.get("/health")
    def health():
        return {"status": "ok"}

    @application.post("/auth/register", status_code=201)
    def register(body: Credentials, response: Response, db: Session = Depends(get_db)):
        email = normalize_email(str(body.email))
        if db.scalar(select(User.id).where(User.email == email)):
            raise HTTPException(status_code=409, detail="An account with this email already exists.")
        user = User(email=email, password_hash=password_hash.hash(body.password))
        db.add(user)
        try:
            db.commit()
        except IntegrityError as error:
            db.rollback()
            raise HTTPException(status_code=409, detail="An account with this email already exists.") from error
        db.refresh(user)
        return issue_session(db, user, body.platform, response)

    @application.post("/auth/login")
    def login(body: Credentials, response: Response, db: Session = Depends(get_db)):
        user = db.scalar(select(User).where(User.email == normalize_email(str(body.email))))
        if user is None or not password_hash.verify(body.password, user.password_hash):
            raise HTTPException(status_code=401, detail="Email or password is incorrect.")
        return issue_session(db, user, body.platform, response)

    @application.get("/auth/me")
    def me(user: User = Depends(current_user)):
        return {"id": user.id, "email": user.email}

    @application.post("/auth/logout", status_code=204)
    def logout(
        request: Request,
        response: Response,
        credentials: HTTPAuthorizationCredentials | None = Depends(bearer),
        db: Session = Depends(get_db),
    ):
        token = credentials.credentials if credentials else request.cookies.get("nr_session")
        if token:
            session = db.scalar(select(LoginSession).where(LoginSession.token_hash == digest(token)))
            if session:
                db.delete(session)
                db.commit()
        response.delete_cookie("nr_session", path="/", secure=COOKIE_SECURE, httponly=True, samesite=COOKIE_SAMESITE)
        response.status_code = 204
        return response

    @application.get("/entries")
    def list_entries(user: User = Depends(current_user), db: Session = Depends(get_db)):
        rows = db.scalars(
            select(JournalRecord).where(JournalRecord.user_id == user.id).order_by(JournalRecord.occurred_on)
        ).all()
        return [entry_payload(row) for row in rows]

    @application.put("/entries/{entry_id}")
    async def put_entry(
        entry_id: UUID,
        body: JournalEntryInput,
        user: User = Depends(current_user),
        db: Session = Depends(get_db),
    ):
        row = db.get(JournalRecord, str(entry_id))
        if row is not None and row.user_id != user.id:
            raise HTTPException(status_code=404, detail="Journal entry not found.")
        content = body.model_dump(by_alias=True, mode="json")
        encrypted = DATA_CIPHER.encrypt(json.dumps(content, ensure_ascii=False).encode()).decode()
        if row is None:
            row = JournalRecord(id=str(entry_id), user_id=user.id, occurred_on=body.occurred_on.isoformat(), encrypted_content=encrypted)
            db.add(row)
        else:
            row.occurred_on = body.occurred_on.isoformat()
            row.encrypted_content = encrypted
            row.updated_at = datetime.now(timezone.utc)
        db.commit()
        connection = db.get(DriveConnection, user.id)
        if connection:
            await write_drive_backup(db, user, connection)
        return content

    @application.delete("/entries/{entry_id}", status_code=204)
    async def delete_entry(
        entry_id: UUID,
        user: User = Depends(current_user),
        db: Session = Depends(get_db),
    ):
        row = db.get(JournalRecord, str(entry_id))
        if row is not None and row.user_id != user.id:
            raise HTTPException(status_code=404, detail="Journal entry not found.")
        if row is not None:
            db.delete(row)
            db.commit()
            connection = db.get(DriveConnection, user.id)
            if connection:
                await write_drive_backup(db, user, connection)
        return Response(status_code=204)

    @application.get("/drive/status")
    def drive_status(user: User = Depends(current_user), db: Session = Depends(get_db)):
        connection = db.get(DriveConnection, user.id)
        if not connection:
            return {"connected": False, "provider": None, "sync_error": None}
        return {"connected": True, "provider": connection.provider, "sync_error": connection.sync_error}

    @application.post("/oauth/{provider}/authorize")
    def oauth_authorize(
        provider: str,
        body: OAuthStart,
        user: User = Depends(current_user),
        db: Session = Depends(get_db),
    ):
        if provider not in PROVIDERS:
            raise HTTPException(status_code=404, detail="Unsupported cloud drive.")
        config = provider_config(provider)
        state = secrets.token_urlsafe(32)
        db.add(OAuthAttempt(
            state_hash=digest(state),
            user_id=user.id,
            provider=provider,
            platform=body.platform,
            expires_at=datetime.now(timezone.utc) + timedelta(minutes=10),
        ))
        db.commit()
        query = {
            "client_id": config["client_id"],
            "redirect_uri": config["redirect_uri"],
            "response_type": "code",
            "scope": oauth_scopes(provider),
            "state": state,
        }
        if provider == "google-drive":
            query.update({"access_type": "offline", "include_granted_scopes": "true", "prompt": "consent"})
        elif provider == "onedrive":
            query["response_mode"] = "query"
        elif provider == "dropbox":
            query["token_access_type"] = "offline"
        return {"authorization_url": config["authorize_url"] + "?" + urlencode(query)}

    @application.get("/oauth/callback", response_class=HTMLResponse)
    async def oauth_callback(
        state: str,
        code: str | None = None,
        error: str | None = None,
        db: Session = Depends(get_db),
    ):
        attempt = db.scalar(select(OAuthAttempt).where(OAuthAttempt.state_hash == digest(state)))
        if attempt is None:
            return HTMLResponse("<h2>Authorization expired</h2><p>Return to NR eJournal and try connecting again.</p>", status_code=400)
        expires_at = attempt.expires_at
        if expires_at.tzinfo is None:
            expires_at = expires_at.replace(tzinfo=timezone.utc)
        platform = attempt.platform
        db.delete(attempt)
        if expires_at <= datetime.now(timezone.utc) or error or not code:
            db.commit()
            if platform == "web":
                return RedirectResponse(f"{FRONTEND_ORIGIN}/?drive=error")
            return HTMLResponse("<h2>Drive authorization was not completed</h2><p>Return to NR eJournal to retry.</p>", status_code=400)
        provider = attempt.provider
        user_id = attempt.user_id
        config = provider_config(provider)
        try:
            tokens = await exchange_code(provider, code, config)
        except HTTPException:
            db.commit()
            raise
        access = tokens.get("access_token")
        if not access:
            db.commit()
            raise HTTPException(status_code=502, detail="Cloud provider did not return an access token.")
        connection = db.get(DriveConnection, user_id)
        if connection is None:
            connection = DriveConnection(user_id=user_id, provider=provider, encrypted_access_token="")
            db.add(connection)
        connection.provider = provider
        connection.encrypted_access_token = TOKEN_CIPHER.encrypt(access.encode()).decode()
        if tokens.get("refresh_token"):
            connection.encrypted_refresh_token = TOKEN_CIPHER.encrypt(tokens["refresh_token"].encode()).decode()
        connection.expires_at = datetime.now(timezone.utc) + timedelta(seconds=int(tokens.get("expires_in", 3600)))
        connection.backup_file_id = None
        connection.sync_error = None
        db.commit()
        user = db.get(User, user_id)
        if user:
            try:
                await write_drive_backup(db, user, connection)
            except HTTPException:
                pass
        if platform == "web":
            return RedirectResponse(f"{FRONTEND_ORIGIN}/?drive=connected")
        return HTMLResponse(
            "<!doctype html><meta name='viewport' content='width=device-width'><title>Drive connected</title>"
            "<main style='font:16px sans-serif;max-width:34rem;margin:10vh auto;padding:1rem'>"
            "<h2>Cloud drive connected</h2><p>Switch back to NR eJournal. The app will refresh its drive status.</p></main>"
        )

    return application


app = create_app()
