from datetime import datetime, timedelta, timezone

from sqlalchemy import select

from test_v07_shopping import headers, state
from app import security
from app.models import HouseholdInvitation
from app.routers import households


def test_short_code_joins_once_and_expires_after_thirty_minutes(state, monkeypatch):
    client, _, ids = state
    assert client.post(f"/api/v1/households/{ids['home']}/invitations", headers=headers("member")).status_code == 403
    assert client.post(f"/api/v1/households/{ids['home']}/leave", headers=headers("member")).status_code == 204
    invite_url = f"/api/v1/households/{ids['other_home']}/invitations"
    join_url = "/api/v1/households/join"
    issued_at = datetime.now(timezone.utc)
    monkeypatch.setattr(households, "now_utc", lambda: issued_at)
    invite = client.post(invite_url, headers=headers("outsider"))
    assert invite.status_code == 201, invite.text
    code = invite.json()["invite_code"]
    assert len(code) == 8 and set(code) <= set("ABCDEFGHJKLMNPQRSTUVWXYZ23456789")
    assert any(c.isdigit() for c in code) and any(c.isalpha() for c in code)
    expires_at = datetime.fromisoformat(invite.json()["expires_at"])
    assert expires_at == issued_at + timedelta(minutes=30)
    unused = client.post(invite_url, headers=headers("outsider")).json()["invite_code"]

    monkeypatch.setattr(security, "now_utc", lambda: expires_at - timedelta(seconds=1))
    joined = client.post(join_url, json={"invite_code": code.lower()}, headers=headers("member"))
    assert joined.status_code == 200, joined.text
    assert (joined.json()["id"], joined.json()["my_role"]) == (str(ids["other_home"]), "member")
    assert client.post(join_url, json={"invite_code": code}, headers=headers("member")).status_code == 400
    monkeypatch.setattr(security, "now_utc", lambda: expires_at)
    assert client.post(join_url, json={"invite_code": unused}, headers=headers("member")).status_code == 400


def test_issue_retries_a_collision_and_keeps_both_households_codes(state, monkeypatch):
    client, Session, ids = state
    codes = iter(["ABC23DEF", "ABC23DEF", "QRS45TUV"])
    monkeypatch.setattr(households, "make_invitation_code", lambda: next(codes))
    for household, actor, expected in [("home", "owner", "ABC23DEF"), ("other_home", "outsider", "QRS45TUV")]:
        response = client.post(f"/api/v1/households/{ids[household]}/invitations", headers=headers(actor))
        assert response.status_code == 201, response.text
        assert response.json()["invite_code"] == expected
    with Session() as db:
        assert dict(db.execute(select(HouseholdInvitation.code_hash, HouseholdInvitation.household_id)).all()) == {
            security.digest_token("ABC23DEF"): ids["home"],
            security.digest_token("QRS45TUV"): ids["other_home"],
        }


def test_unexpired_legacy_code_still_joins_case_sensitively(state):
    client, Session, ids = state
    legacy = "Legacy_case-sensitive-token-123"
    with Session.begin() as db:
        db.add(HouseholdInvitation(
            household_id=ids["other_home"], created_by_user_id=ids["outsider"],
            code_hash=security.digest_token(legacy), expires_at=security.now_utc() + timedelta(minutes=10),
        ))
    assert client.post(f"/api/v1/households/{ids['home']}/leave", headers=headers("member")).status_code == 204
    join_url = "/api/v1/households/join"
    assert client.post(join_url, json={"invite_code": legacy.upper()}, headers=headers("member")).status_code == 400
    joined = client.post(join_url, json={"invite_code": legacy}, headers=headers("member"))
    assert joined.status_code == 200 and joined.json()["id"] == str(ids["other_home"])
