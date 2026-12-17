import os
import tempfile

os.environ["COOKIE_SECURE"] = "false"
os.environ["TOKEN_ENCRYPTION_KEY"] = "NLLiHNFowu0qRUZVLtXQVOyEYNOBt05E1tNVHAml9pA="
os.environ["JOURNAL_DATA_KEY"] = "NLLiHNFowu0qRUZVLtXQVOyEYNOBt05E1tNVHAml9pA="
_db_file = tempfile.NamedTemporaryFile(suffix=".db", delete=False)
_db_file.close()
os.environ["DATABASE_URL"] = f"sqlite:///{_db_file.name}"

from fastapi.testclient import TestClient

from app.main import app


client = TestClient(app)
PASSWORD = "SecurePass123!"


def register(email: str, platform: str = "web") -> TestClient:
    account = TestClient(app)
    response = account.post(
        "/auth/register",
        json={"email": email, "password": PASSWORD, "platform": platform},
    )
    assert response.status_code == 201
    return account


def test_registration_login_and_nine_day_session():
    account = register("First@example.com", "android")
    response = account.post(
        "/auth/login",
        json={"email": "first@example.com", "password": PASSWORD, "platform": "android"},
    )
    assert response.status_code == 200
    assert response.json()["expires_in"] == 9 * 24 * 60 * 60
    assert account.get("/auth/me", headers={"Authorization": f"Bearer {response.json()['session_token']}"}).status_code == 200


def test_password_policy_and_duplicate_email():
    response = client.post(
        "/auth/register",
        json={"email": "weak@example.test", "password": "short"},
    )
    assert response.status_code == 422
    register("unique@example.com")
    duplicate = client.post(
        "/auth/register",
        json={"email": "UNIQUE@example.com", "password": PASSWORD},
    )
    assert duplicate.status_code == 409


def test_entries_are_isolated_between_accounts():
    alice = register("alice@example.com")
    bob = register("bob@example.com")
    entry_id = "ed6b3b76-a74c-4ae3-9599-0f47e2bc75fa"
    payload = {
        "occurredOn": "2026-12-17",
        "dateEntered": "2026-12-17T10:00:00Z",
        "subject": "Private",
        "journal": "Alice's private entry",
        "attachments": [{
            "name": "note.txt",
            "type": "text/plain",
            "size": 2,
            "dataUrl": "data:text/plain;base64,SGk=",
        }],
    }
    assert alice.put(f"/entries/{entry_id}", json=payload).status_code == 200
    saved = alice.get("/entries").json()[0]
    assert saved["journal"] == "Alice's private entry"
    assert saved["attachments"][0]["dataUrl"] == payload["attachments"][0]["dataUrl"]
    assert bob.get("/entries").json() == []
    assert bob.put(f"/entries/{entry_id}", json=payload).status_code == 404
    assert bob.delete(f"/entries/{entry_id}").status_code == 404


def test_web_session_is_http_only_and_logout_revokes_it():
    account = register("cookie@example.com")
    cookie = account.cookies.get("nr_session")
    assert cookie
    cookie_metadata = next(cookie for cookie in account.cookies.jar if cookie.name == "nr_session")
    assert "HttpOnly" in cookie_metadata._rest
    assert account.get("/auth/me").status_code == 200
    assert account.post("/auth/logout").status_code == 204
    assert account.get("/auth/me").status_code == 401
