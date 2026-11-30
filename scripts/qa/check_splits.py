"""Verify authoritative large expense splits and atomic replay/rollback on disposable data."""
import hashlib
import json
import os
from pathlib import Path
import sys
import uuid
from decimal import Decimal
from urllib.error import HTTPError
from urllib.request import Request, urlopen


def java_uuid(value):
    return str(uuid.UUID(bytes=hashlib.md5(value.encode()).digest(), version=3))


def membership(members):
    return hashlib.sha256(json.dumps(sorted(set(members)), separators=(",", ":")).encode()).hexdigest()


def main():
    name, uri = os.environ["MONGO_DATABASE"], os.environ["MONGO_URI"]
    assert name == "hisab_ci" or name.startswith("hisab_phase")
    assert uri.startswith("mongodb://127.0.0.1:")
    sys.path.insert(0, str(Path(__file__).resolve().parents[2] / ".hisab-qa/python"))
    from pymongo import MongoClient
    db = MongoClient(uri, serverSelectionTimeoutMS=5000)[name]
    base = "http://127.0.0.1:" + os.environ["PORT"]

    def api(path, token=None, body=None, expected=200, actor=None, method=None):
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        if actor:
            headers["X-Hisab-Account"] = actor
        request = Request(base + path, json.dumps(body).encode() if body is not None else None, headers, method=method)
        try:
            response = urlopen(request, timeout=45)
        except HTTPError as error:
            response = error
        with response:
            raw = response.read()
            assert response.status == expected, (path, response.status, expected, raw[:150])
            return json.loads(raw) if raw else None

    policy = api("/privacy/policy")["version"]
    password = "Disposable-split-password-42!"
    owner = api("/auth/register", body=dict(name="Split QA", email=uuid.uuid4().hex + "@example.invalid",
        password=password, privacyPolicyVersion=policy), expected=201)
    actor, token = owner["user"]["id"], owner["token"]
    api("/v2/dashboard/summary", token, expected=409, actor=str(uuid.uuid4()))
    members = [actor] + [str(uuid.uuid4()) for _ in range(1001)]
    db.userDocument.insert_many([dict(_id=member, name="Split fixture member", email=uuid.uuid4().hex + "@example.invalid",
        passwordHash="unusable-test-only-hash", uniqueId=str(800000000000 + index), profilePicUrl="", createdAt=1,
        updatedAt=1) for index, member in enumerate(members[1:])])

    def group():
        key = api("/groups", token, dict(name="Large split fixture", members=[actor]), expected=201)["id"]
        db.hisabGroupDocument.update_one({"_id": key}, {"$set": {"members": members}})
        return key

    gid = group()
    payload = dict(groupId=gid, amount=1002.001, description="Exact large split", clientOperationId=str(uuid.uuid4()),
        membershipHash=membership(members))
    api("/entries/split", token, payload, expected=409, actor=str(uuid.uuid4()))
    result = api("/entries/split", token, payload, expected=201, actor=actor)
    assert result["entryCount"] == 1001
    entries = list(db.hisabEntryDocument.find({"groupId": gid}))
    assert len(entries) == 1001
    assert all(row["creditorId"] == actor and row["debtorId"] != actor and Decimal(str(row["amount"])) == 1 for row in entries)
    assert sum(Decimal(str(row["amount"])) for row in entries) == Decimal("1001.000")
    assert db.notification_outbox.count_documents({"groupId": gid, "kind": "DEBT"}) == 1001
    assert api("/entries/split", token, payload, expected=201, actor=actor) == result
    api("/entries/split", token, {**payload, "amount": 2000}, expected=409, actor=actor)
    db.hisabGroupDocument.update_one({"_id": gid}, {"$push": {"members": str(uuid.uuid4())}})
    assert api("/entries/split", token, payload, expected=201, actor=actor) == result
    api("/entries/split", token, {**payload, "clientOperationId": str(uuid.uuid4())}, expected=409, actor=actor)
    assert db.hisabEntryDocument.count_documents({"groupId": gid}) == 1001
    assert api("/v2/dashboard/summary", token)["totalReceive"] == "1001.000"
    print("PASS 1,002-member split, exact payer share, one atomic event per record, replay and changed-membership rejection", flush=True)

    payments = dict(groupId=gid, creditorId=actor, amounts={payer: 1.0 for payer in members[1:]},
        description="Large repayment command", clientOperationId=str(uuid.uuid4()))
    overpaid = dict(payments["amounts"])
    overpaid[max(overpaid)] = 2.0
    api("/entries/repayments", token, {**payments, "amounts": overpaid}, expected=409, actor=actor)
    assert db.hisabEntryDocument.count_documents({"groupId": gid}) == 1001
    assert db.notification_outbox.count_documents({"groupId": gid, "kind": "PAYMENT"}) == 0
    paid = api("/entries/repayments", token, payments, expected=201, actor=actor)
    assert paid["entryCount"] == 1001
    assert api("/entries/repayments", token, payments, expected=201, actor=actor) == paid
    assert db.hisabEntryDocument.count_documents({"groupId": gid}) == 2002
    assert db.notification_outbox.count_documents({"groupId": gid, "kind": "PAYMENT"}) == 1001
    assert all("0.000" in row["body"] for row in db.notification_outbox.find({"groupId": gid, "kind": "PAYMENT"}))
    assert api("/v2/dashboard/summary", token)["totalReceive"] == "0.000"
    print("PASS 1,001 repayments, authoritative remaining balances, replay and rollback on a late overpayment", flush=True)

    rollback = group()
    operation = str(uuid.uuid4())
    collision = java_uuid(actor + ":" + java_uuid(operation + ":" + members[700]))
    db.hisabEntryDocument.insert_one(dict(_id=collision, groupId=rollback, debtorId=members[700], creditorId=actor,
        amount=2.0, description="Collision fixture", type="EXPENSE", timestamp=1))
    api("/entries/split", token, {**payload, "groupId": rollback, "clientOperationId": operation}, expected=409, actor=actor)
    assert db.hisabEntryDocument.count_documents({"groupId": rollback}) == 1
    assert db.notification_outbox.count_documents({"groupId": rollback}) == 0
    assert db.ledger_command_receipts.count_documents({"groupId": rollback}) == 0
    api("/entries/split", token, {**payload, "groupId": rollback, "clientOperationId": str(uuid.uuid4()), "amount": 0.001}, expected=400, actor=actor)
    print("PASS failure after an earlier write batch rolls back all new entries, notifications and receipts", flush=True)

    assert db.ledger_command_receipts.count_documents({"ownerId": actor}) == 2
    api("/account/data/delete-account", token, dict(accountId=actor, password=password), expected=204)
    assert db.ledger_command_receipts.count_documents({"ownerId": actor}) == 0
    print("PASS permanent deletion removes the submitter's operation receipts", flush=True)


if __name__ == "__main__":
    main()
