"""Verify private, ownership-checked conversion of available legacy uploads on disposable data."""
import json
import os
from pathlib import Path
import sys
import uuid
from urllib.error import HTTPError
from urllib.request import Request, urlopen


def main():
    name, uri = os.environ["MONGO_DATABASE"], os.environ["MONGO_URI"]
    assert name == "hisab_ci" or name.startswith("hisab_phase")
    assert uri.startswith("mongodb://127.0.0.1:")
    sys.path.insert(0, str(Path(__file__).resolve().parents[2] / ".hisab-qa/python"))
    from pymongo import MongoClient
    db = MongoClient(uri, serverSelectionTimeoutMS=5000)[name]
    base = "http://127.0.0.1:" + os.environ["PORT"]
    directory = Path(os.environ["UPLOAD_DIR"]).resolve()
    assert directory.is_dir()

    def api(path, token=None, body=None, expected=200, method=None):
        request = Request(base + path, json.dumps(body).encode() if body is not None else None,
            {"Content-Type": "application/json", **({"Authorization": "Bearer " + token} if token else {})}, method=method)
        try:
            response = urlopen(request, timeout=30)
        except HTTPError as error:
            response = error
        with response:
            raw = response.read()
            assert response.status == expected, (path, response.status, expected, raw[:120])
            if response.headers.get("Content-Type", "").startswith("image/"):
                assert response.headers["Cache-Control"].startswith("private,")
                assert response.headers["Vary"] == "Authorization"
                return raw
            return json.loads(raw) if raw else None

    policy = api("/privacy/policy")["version"]
    password = "Disposable-legacy-media-password-42!"

    def account():
        return api("/auth/register", body=dict(name="Legacy media QA", email=uuid.uuid4().hex + "@example.invalid",
            password=password, privacyPolicyVersion=policy), expected=201)

    alice, bob, outsider = account(), account(), account()
    aid, bid = alice["user"]["id"], bob["user"]["id"]
    at, bt, ot = alice["token"], bob["token"], outsider["token"]
    group = api("/groups", at, dict(name="Legacy image fixture", members=[aid]), expected=201)["id"]
    invitation = api("/requests", at, dict(groupId=group, receiverUniqueId=bob["user"]["uniqueId"]), expected=201)
    api("/requests/" + invitation["id"], bt, dict(status="accepted"), method="PATCH")
    filename = str(uuid.uuid4()) + ".png"
    target = directory / filename
    target.write_bytes(Path("hisab-server/src/main/resources/static/default_profile.png").read_bytes())
    path = "/static/uploads/" + filename
    db.userDocument.update_one({"_id": aid}, {"$set": {"profilePicUrl": path}})
    db.userDocument.update_one({"_id": outsider["user"]["id"]}, {"$set": {"profilePicUrl": path}})
    db.personal_files.insert_one(dict(_id=str(uuid.uuid4()), ownerId=aid, fileName=filename))
    second = directory / (str(uuid.uuid4()) + ".png")
    try:
        api(path, expected=401)
        api("/media/legacy/" + filename, ot, expected=404)
        api("/media/legacy/../" + filename, at, expected=404)
        assert db.media_assets.count_documents({"legacyKey": aid + ":" + filename}) == 0
        promoted = api("/media/legacy/" + filename, bt)["url"]
        assert promoted.startswith("/media/")
        image = api(promoted, bt)
        assert image.startswith(b"\xff\xd8")
        assert api(path, at) == image
        assert api("/media/legacy/" + filename, at)["url"] == promoted
        assert db.userDocument.find_one({"_id": aid})["profilePicUrl"] == promoted
        assert db.media_assets.count_documents({"legacyKey": aid + ":" + filename}) == 1
        target.unlink()
        assert api("/media/legacy/" + filename, bt)["url"] == promoted
        assert api(promoted, bt) == image
        print("PASS legacy uploads require authentication, preserve verified ownership and survive source-file loss", flush=True)
        second.write_bytes(Path("hisab-server/src/main/resources/static/default_profile.png").read_bytes())
        second_path = "/static/uploads/" + second.name
        db.userDocument.update_one({"_id": aid}, {"$set": {"profilePicUrl": second_path}})
        db.personal_files.insert_one(dict(_id=str(uuid.uuid4()), ownerId=aid, fileName=second.name))
        api("/groups/" + group, bt, method="DELETE")
        historical = api("/media/legacy/" + second.name, bt)["url"]
        assert api(historical, bt) == image
        api(historical, ot, expected=404)
        archive = db.hard_copy_of_user_data.find_one({"ownerId": bid, "originalGroupId": group})
        row = db.archived_hisab_records.find_one({"snapshotId": archive["_id"], "kind": "member", "originalId": aid})
        assert row["profilePicUrl"] == historical
        assert api("/media/legacy/" + second.name, bt)["url"] == historical
        api("/account/data/delete-account", at, dict(accountId=aid, password=password), expected=204)
        api(promoted, bt, expected=404)
        api(historical, bt, expected=404)
        print("PASS historical picture access remains private and account deletion removes migrated personal bytes", flush=True)
    finally:
        if target.exists():
            target.unlink()
        if second.exists():
            second.unlink()


if __name__ == "__main__":
    main()
