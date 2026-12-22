"""Unit tests for Zero-PII guard using real rows from revenue_assurance.sqlite."""

from __future__ import annotations

import json
import os
import sqlite3
import sys
from pathlib import Path

import pytest

AI_DIR = Path(__file__).resolve().parent.parent
REPO_ROOT = AI_DIR.parent
if str(AI_DIR) not in sys.path:
    sys.path.insert(0, str(AI_DIR))

from app.pii_guard import (  # noqa: E402
    TOKEN_ACCOUNT,
    TOKEN_ADDRESS,
    TOKEN_BUYER_NAME,
    TOKEN_EMAIL,
    TOKEN_MERCHANT_NAME,
    TOKEN_PHONE,
    TOKEN_TAX_ID,
    assert_zero_pii,
    find_pii_leaks,
    mask_pii,
)

DEFAULT_SQLITE_PATH = (
    REPO_ROOT.parent
    / "data"
    / "H4B S1_Round 2_Topic 2_dataset"
    / "ai-merchant-revenue-assurance"
    / "data"
    / "revenue_assurance.sqlite"
)


def _resolve_sqlite_path() -> Path:
    env_path = os.getenv("SQLITE_DB_PATH") or os.getenv("SOURCE_DB_PATH")
    return Path(env_path).expanduser() if env_path else DEFAULT_SQLITE_PATH


@pytest.fixture(scope="module")
def db_conn() -> sqlite3.Connection:
    sqlite_path = _resolve_sqlite_path()
    if not sqlite_path.exists():
        pytest.skip(f"Local SQLite dataset not present at {sqlite_path}")
    conn = sqlite3.connect(f"file:{sqlite_path}?mode=ro", uri=True)
    conn.row_factory = sqlite3.Row
    yield conn
    conn.close()


def test_mask_sales_orders_from_sqlite(db_conn: sqlite3.Connection) -> None:
    rows = [
        dict(r)
        for r in db_conn.execute(
            "SELECT order_id, merchant_id, customer_name, customer_phone_masked, ship_city, note, gmv_vnd "
            "FROM sales_orders LIMIT 10"
        )
    ]
    assert len(rows) == 10
    masked = mask_pii(rows)
    dumped = json.dumps(masked, ensure_ascii=False)

    for orig, m in zip(rows, masked):
        assert m["customer_name"] == TOKEN_BUYER_NAME
        assert m["customer_phone_masked"] == TOKEN_PHONE
        assert m["ship_city"] == TOKEN_ADDRESS
        assert m["order_id"] == orig["order_id"]
        assert m["gmv_vnd"] == orig["gmv_vnd"]
        assert orig["customer_name"] not in dumped
        assert orig["customer_phone_masked"] not in dumped

    assert_zero_pii(masked)


def test_mask_payments_from_sqlite(db_conn: sqlite3.Connection) -> None:
    rows = [
        dict(r)
        for r in db_conn.execute(
            "SELECT payment_id, order_id, provider_code, payer_name, description, amount_vnd, net_vnd "
            "FROM payments WHERE payer_name IS NOT NULL AND payer_name != '' LIMIT 10"
        )
    ]
    assert len(rows) == 10
    masked = mask_pii(rows)
    dumped = json.dumps(masked, ensure_ascii=False)

    for orig, m in zip(rows, masked):
        assert m["payer_name"] == TOKEN_BUYER_NAME
        assert m["payment_id"] == orig["payment_id"]
        assert m["amount_vnd"] == orig["amount_vnd"]
        assert orig["payer_name"] not in dumped

    assert_zero_pii(masked)


def test_mask_merchants_from_sqlite(db_conn: sqlite3.Connection) -> None:
    rows = [
        dict(r)
        for r in db_conn.execute(
            "SELECT merchant_id, legal_name, trade_name, mst, address, district, "
            "bank_account_no, bank_account_name, contact_email, size_band "
            "FROM merchants LIMIT 10"
        )
    ]
    assert len(rows) == 10
    masked = mask_pii(rows)
    dumped = json.dumps(masked, ensure_ascii=False)

    for orig, m in zip(rows, masked):
        assert m["legal_name"] == TOKEN_MERCHANT_NAME
        assert m["trade_name"] == TOKEN_MERCHANT_NAME
        assert m["bank_account_name"] == TOKEN_MERCHANT_NAME
        assert m["mst"] == TOKEN_TAX_ID
        assert m["address"] == TOKEN_ADDRESS
        assert m["district"] == TOKEN_ADDRESS
        assert m["bank_account_no"] == TOKEN_ACCOUNT
        assert m["contact_email"] == TOKEN_EMAIL
        assert m["merchant_id"] == orig["merchant_id"]
        assert orig["mst"] not in dumped
        assert orig["bank_account_no"] not in dumped
        assert orig["contact_email"] not in dumped

    assert_zero_pii(masked)


def test_mask_bank_accounts_from_sqlite(db_conn: sqlite3.Connection) -> None:
    rows = [
        dict(r)
        for r in db_conn.execute(
            "SELECT merchant_id, bank_name, account_no, account_name, opening_balance_vnd "
            "FROM bank_accounts LIMIT 10"
        )
    ]
    assert len(rows) == 10
    masked = mask_pii(rows)
    dumped = json.dumps(masked, ensure_ascii=False)

    for orig, m in zip(rows, masked):
        assert m["account_no"] == TOKEN_ACCOUNT
        assert m["account_name"] == TOKEN_MERCHANT_NAME
        assert m["bank_name"] == orig["bank_name"]
        assert orig["account_no"] not in dumped

    assert_zero_pii(masked)


def test_mask_bank_statement_personal_ck_and_preserve_orgs(db_conn: sqlite3.Connection) -> None:
    personal_rows = [
        dict(r)
        for r in db_conn.execute(
            "SELECT statement_line_id, account_no, counterparty, description, amount_vnd "
            "FROM bank_statement WHERE description LIKE '% CK' LIMIT 10"
        )
    ]
    org_rows = [
        dict(r)
        for r in db_conn.execute(
            "SELECT statement_line_id, account_no, counterparty, description, amount_vnd "
            "FROM bank_statement WHERE counterparty IN ('Vietcombank', 'VNPAY', 'ONEPAY', 'MOMO', 'SHOPEE') LIMIT 10"
        )
    ]
    assert len(personal_rows) > 0
    assert len(org_rows) > 0

    masked_personal = mask_pii(personal_rows)
    dumped_personal = json.dumps(masked_personal, ensure_ascii=False)
    for orig, m in zip(personal_rows, masked_personal):
        assert m["account_no"] == TOKEN_ACCOUNT
        assert m["counterparty"] == TOKEN_BUYER_NAME
        assert TOKEN_BUYER_NAME in m["description"]
        assert orig["counterparty"] not in dumped_personal
        assert orig["account_no"] not in dumped_personal

    masked_org = mask_pii(org_rows)
    for orig, m in zip(org_rows, masked_org):
        assert m["account_no"] == TOKEN_ACCOUNT
        assert m["counterparty"] == orig["counterparty"]
        assert m["description"] == orig["description"]

    assert_zero_pii(masked_personal)
    assert_zero_pii(masked_org)


def test_mask_free_text_phone_variants() -> None:
    samples = [
        "Khach goi tu 0912345678 hoi don",
        "Lien he +84987654321 gap gap",
        "So da che 098***123 va 09x-xxx-xxxx",
        "So co khoang trang 091 234 5678",
    ]
    masked = mask_pii(samples)
    for m in masked:
        assert TOKEN_PHONE in m
        assert "0912345678" not in m
        assert "84987654321" not in m
        assert "098***123" not in m
        assert "091 234 5678" not in m
    assert_zero_pii(masked)


def test_mask_free_text_email_account_cccd_address() -> None:
    text = (
        "Email: owner@shop.vn, STK 190012345678 tai Vietcombank, "
        "CCCD: 001099012345, giao tai Số 21, Hoàn Kiếm, Hà Nội."
    )
    masked = mask_pii(text)
    assert TOKEN_EMAIL in masked
    assert TOKEN_ACCOUNT in masked
    assert TOKEN_TAX_ID in masked
    assert TOKEN_ADDRESS in masked
    assert "Vietcombank" in masked
    assert "owner@shop.vn" not in masked
    assert "190012345678" not in masked
    assert "001099012345" not in masked
    assert_zero_pii(masked)


def test_preserve_order_codes_and_currency_amounts() -> None:
    payload = {
        "order_id": "ORD-00373",
        "provider_txn_id": "POS00000974",
        "settlement_id": "STL-00012",
        "open_exposure_vnd": -1500000,
        "note": "PAYOUT VNPAY STL-00012 so tien 15000000 VND",
    }
    masked = mask_pii(payload)
    assert masked["order_id"] == "ORD-00373"
    assert masked["provider_txn_id"] == "POS00000974"
    assert masked["settlement_id"] == "STL-00012"
    assert masked["open_exposure_vnd"] == -1500000
    assert "VNPAY" in masked["note"]
    assert "15000000 VND" in masked["note"]
    assert_zero_pii(masked)


def test_recursive_nested_structures_and_immutability() -> None:
    original = {
        "merchant": {"merchant_id": "MCH-001", "mst": "0101234567"},
        "orders": [{"customer_name": "Nguyen Minh Khang", "nested": ("098***123",)}],
    }
    snapshot = json.dumps(original, ensure_ascii=False)
    masked = mask_pii(original)

    assert json.dumps(original, ensure_ascii=False) == snapshot
    assert masked["merchant"]["mst"] == TOKEN_TAX_ID
    assert masked["orders"][0]["customer_name"] == TOKEN_BUYER_NAME
    assert masked["orders"][0]["nested"] == (TOKEN_PHONE,)
    assert_zero_pii(masked)


def test_fail_closed_detector_catches_unmasked_pii() -> None:
    dirty_payload = {
        "customer_name": "Nguyen Van A",
        "note": "Call 0912345678 or test@example.com",
        "counterparty": "TRAN HOANG NAM",
    }
    leaks = find_pii_leaks(dirty_payload)
    assert len(leaks) >= 4
    with pytest.raises(ValueError, match="Zero-PII violation"):
        assert_zero_pii(dirty_payload)



def test_preserve_numeric_marketplace_channel_order_ref_and_tracking_no() -> None:
    payload = {
        "channel_order_ref": "94991899126326",
        "channelOrderRef": "546904889398463106",
        "trackingNo": "849102938471",
        "bank_account": "19036281928374",
        "buyer_phone": "0912345678",
    }
    masked = mask_pii(payload)
    assert masked["channel_order_ref"] == "94991899126326"
    assert masked["channelOrderRef"] == "546904889398463106"
    assert masked["trackingNo"] == "849102938471"
    assert masked["bank_account"] == "[ACCOUNT_MASKED]"
    assert masked["buyer_phone"] == "[PHONE_MASKED]"
    assert_zero_pii(masked)
