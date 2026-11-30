"""Reject corrupt financial values without settling or deleting a disposable ledger."""
import json
import math
import os
from pathlib import Path
import sys
import uuid
from urllib.error import HTTPError
from urllib.request import Request, urlopen


def main():
    name = os.environ["MONGO_DATABASE"]
    uri = os.environ["MONGO_URI"]
    assert name == "hisab_ci" or name.startswith("hisab_phase")
    assert uri.startswith("mongodb://127.0.0.1:")
    sys.path.insert(0, str(Path(__file__).resolve().parents[2] / ".hisab-qa/python"))
    from pymongo import MongoClient
    db = MongoClient(uri, serverSelectionTimeoutMS=5000)[name]
    base = "http://127.0.0.1:" + os.environ["PORT"]

    def api(path, token=None, body=None, expected=200, method=None):
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        request = Request(base + path, json.dumps(body).encode() if body is not None else None, headers, method=method)
        try:
            response = urlopen(request, timeout=20)
        except HTTPError as error:
            response = error
        with response:
            raw = response.read()
            assert response.status == expected, (path, response.status, expected, raw[:150])
            return json.loads(raw) if raw else None

    policy = api("/privacy/policy")["version"]
    owner = api("/auth/register", body=dict(name="Integrity QA", email=uuid.uuid4().hex + "@example.invalid",
        password="Disposable-integrity-password-42!", privacyPolicyVersion=policy), expected=201)
    actor, token = owner["user"]["id"], owner["token"]
    other = str(uuid.uuid4())
    group = api("/groups", token, dict(name="Integrity fixture", members=[actor]), expected=201)["id"]
    db.hisabGroupDocument.update_one({"_id": group}, {"$set": {"members": [actor, other]}})
    entry_id = str(uuid.uuid4())
    entry = dict(_id=entry_id, groupId=group, debtorId=actor, creditorId=other,
        description="Corrupt-value fixture", timestamp=1, type="EXPENSE")
    cases = [("null", None), ("missing", None), ("text", "broken"), ("numeric text", "1.000"),
             ("object", {}), ("NaN", math.nan), ("infinity", math.inf), ("negative infinity", -math.inf),
             ("negative", -1.0), ("zero", 0.0), ("out of range", 1_000_000_001.0)]
    for label, amount in cases:
        record = dict(entry)
        if label != "missing":
            record["amount"] = amount
        db.hisabEntryDocument.replace_one({"_id": entry_id}, record, upsert=True)
        api(f"/v2/groups/{group}/overview", token, expected=409)
        api("/v2/dashboard/summary", token, expected=409)
        api(f"/entries/group/{group}", token, expected=409, method="DELETE")
        assert db.hisabEntryDocument.count_documents({"_id": entry_id}) == 1
        print("PASS corrupt", label, "cannot become a balance or be cleared", flush=True)
    db.hisabEntryDocument.replace_one({"_id": entry_id}, dict(entry, amount=0.0005))
    assert api("/v2/dashboard/summary", token)["totalDebt"] == "0.001"
    assert api(f"/v2/groups/{group}/overview", token)["settled"] is False
    print("PASS valid legacy fractions retain authoritative HALF_UP rounding", flush=True)


if __name__ == "__main__":
    main()
