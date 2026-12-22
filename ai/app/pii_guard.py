"""Zero-PII masking and fail-closed leak detection for AI Merchant Revenue Assurance."""

from __future__ import annotations

import copy
import re
from typing import Any

# Standard masked replacement tokens
TOKEN_BUYER_NAME = "[BUYER_NAME_MASKED]"
TOKEN_MERCHANT_NAME = "[MERCHANT_NAME_MASKED]"
TOKEN_PHONE = "[PHONE_MASKED]"
TOKEN_ADDRESS = "[ADDRESS_MASKED]"
TOKEN_EMAIL = "[EMAIL_MASKED]"
TOKEN_ACCOUNT = "[ACCOUNT_MASKED]"
TOKEN_TAX_ID = "[TAX_ID_MASKED]"

# Known non-PII organizations, banks, payment gateways, and logistics providers
KNOWN_ENTITIES: frozenset[str] = frozenset(
    {
        "vietcombank",
        "techcombank",
        "mb bank",
        "mbbank",
        "acb",
        "vpbank",
        "bidv",
        "vietinbank",
        "tpbank",
        "sacombank",
        "agribank",
        "hdbank",
        "vib",
        "shb",
        "ocb",
        "msb",
        "seabank",
        "eximbank",
        "vnpay",
        "onepay",
        "momo",
        "zalopay",
        "vietqr",
        "napas",
        "grabfood",
        "grab",
        "shopeefood",
        "shopee",
        "tiktok",
        "tiktokshop",
        "lazada",
        "tiki",
        "sendo",
        "ghtk",
        "ghn",
        "jnt",
        "j&t",
        "viettelpost",
        "vnpost",
        "ninjavan",
        "ahamove",
        "bank_transfer",
        "chuyen khoan",
        "cod",
    }
)

# Non-person uppercase prefixes/phrases in bank_statement descriptions
NON_PERSON_UPPER_WORDS: frozenset[str] = frozenset(
    {
        "PAYOUT",
        "CHARGEBACK",
        "REFUND",
        "SETTLEMENT",
        "PHI",
        "DICH",
        "VU",
        "TAI",
        "KHOAN",
        "TRA",
        "LAI",
        "TIEN",
        "GUI",
        "GOP",
        "VON",
        "ADJUSTMENT",
        "VIETCOMBANK",
        "TECHCOMBANK",
        "VPBANK",
        "VIETINBANK",
        "SACOMBANK",
        "VNPAY",
        "ONEPAY",
        "MOMO",
        "ZALOPAY",
        "VIETQR",
        "SHOPEE",
        "SHOPEEFOOD",
        "GRABFOOD",
        "TIKTOK",
        "LAZADA",
        "GHTK",
        "GHN",
        "JNT",
        "STL",
        "ORD",
        "POS",
        "WEB",
    }
)

NON_PERSON_PHRASES: frozenset[str] = frozenset(
    {
        "QUANG CAO",
        "PHI DICH VU",
        "TRA LAI",
        "TIEN GUI",
        "TAI KHOAN",
        "GOP VON",
    }
)
# Field-level PII mapping (normalized lowercase key without underscores -> replacement token)
EXACT_KEY_TOKEN_MAP: dict[str, str] = {
    "customername": TOKEN_BUYER_NAME,
    "payername": TOKEN_BUYER_NAME,
    "recipientname": TOKEN_BUYER_NAME,
    "buyername": TOKEN_BUYER_NAME,
    "buyernamemasked": TOKEN_BUYER_NAME,
    "legalname": TOKEN_MERCHANT_NAME,
    "tradename": TOKEN_MERCHANT_NAME,
    "bankaccountname": TOKEN_MERCHANT_NAME,
    "accountname": TOKEN_MERCHANT_NAME,
    "customerphone": TOKEN_PHONE,
    "customerphonemasked": TOKEN_PHONE,
    "buyerphonemasked": TOKEN_PHONE,
    "phone": TOKEN_PHONE,
    "phonenumber": TOKEN_PHONE,
    "mobile": TOKEN_PHONE,
    "address": TOKEN_ADDRESS,
    "shipaddress": TOKEN_ADDRESS,
    "shipaddressmasked": TOKEN_ADDRESS,
    "deliveryaddress": TOKEN_ADDRESS,
    "shipcity": TOKEN_ADDRESS,
    "district": TOKEN_ADDRESS,
    "email": TOKEN_EMAIL,
    "customeremail": TOKEN_EMAIL,
    "contactemail": TOKEN_EMAIL,
    "accountno": TOKEN_ACCOUNT,
    "accountmasked": TOKEN_ACCOUNT,
    "bankaccountno": TOKEN_ACCOUNT,
    "payeraccountno": TOKEN_ACCOUNT,
    "cardno": TOKEN_ACCOUNT,
    "mst": TOKEN_TAX_ID,
    "taxid": TOKEN_TAX_ID,
    "cccd": TOKEN_TAX_ID,
    "cmnd": TOKEN_TAX_ID,
}


def _normalize_key(key: str) -> str:
    return key.lower().replace("_", "")

# Compiled regex patterns for free-text PII detection & masking
RE_EMAIL = re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")
RE_PHONE_FULL = re.compile(r"(?<!\d)(?:\+84|84|0)(?:3|5|7|8|9)\d{8}(?!\d)")
RE_PHONE_PARTIAL = re.compile(r"(?<!\d)0\d{1,2}[*\-xX]{2,5}(?:[*\-xX]{2,5}|\d{3,4})(?!\d)")
RE_PHONE_SPACED = re.compile(r"(?<!\d)(?:\+84|0)(?:3|5|7|8|9)\d[\s.-]\d{3}[\s.-]\d{3,4}(?!\d)")
RE_BANK_ACCOUNT = re.compile(r"\b\d{8,16}\b(?!\s*(?:VND|vnd|đ|d)\b)")
RE_PERSONAL_CK = re.compile(
    r"\b([A-Z]{2,}(?:\s+[A-Z]{2,}){1,4})\s+(CK|CHUYEN KHOAN|CHUYEN TIEN)\b"
)
RE_ADDRESS_LINE = re.compile(
    r"\b(?:Số|So)\s+\d+[A-Za-z0-9/\s\u00C0-\u1EF9]*(?:,\s*[A-Za-z0-9\s.\u00C0-\u1EF9]+){1,3}"
)
RE_CCCD_LABELED = re.compile(
    r"\b(?:CCCD|CMND|MST)\s*[:#-]?\s*\d{9,13}\b", re.IGNORECASE
)


def _is_known_entity(value: str) -> bool:
    normalized = " ".join(value.strip().lower().split())
    if normalized in KNOWN_ENTITIES:
        return True
    for entity in KNOWN_ENTITIES:
        if entity in normalized and len(normalized) <= len(entity) + 12:
            return True
    return False


def _looks_like_person_name(value: str) -> bool:
    cleaned = " ".join(value.strip().split())
    if not cleaned or _is_known_entity(cleaned):
        return False
    # Reject strings with digits or known operational codes
    if any(ch.isdigit() for ch in cleaned):
        return False
    upper_cleaned = cleaned.upper()
    if any(phrase in upper_cleaned for phrase in NON_PERSON_PHRASES):
        return False
    tokens = cleaned.split()
    if not (2 <= len(tokens) <= 5):
        return False
    if any(tok.upper() in NON_PERSON_UPPER_WORDS for tok in tokens):
        return False
    # All tokens must be alphabetic (including Vietnamese diacritics)
    return all(re.fullmatch(r"[A-Za-z\u00C0-\u1EF9]+", tok) for tok in tokens)


def _mask_personal_ck(match: re.Match[str]) -> str:
    candidate_name = match.group(1)
    suffix = match.group(2)
    tokens = candidate_name.split()
    if (
        any(tok in NON_PERSON_UPPER_WORDS for tok in tokens)
        or any(phrase in candidate_name for phrase in NON_PERSON_PHRASES)
        or _is_known_entity(candidate_name)
    ):
        return match.group(0)
    return f"{TOKEN_BUYER_NAME} {suffix}"


NON_ACCOUNT_REF_KEYS: frozenset[str] = frozenset(
    {"channelorderref", "orderid", "providertxnid", "trackingno"}
)


def _mask_free_text(text: str, mask_account: bool = True) -> str:
    masked = text
    masked = RE_EMAIL.sub(TOKEN_EMAIL, masked)
    masked = RE_CCCD_LABELED.sub(TOKEN_TAX_ID, masked)
    masked = RE_PHONE_FULL.sub(TOKEN_PHONE, masked)
    masked = RE_PHONE_PARTIAL.sub(TOKEN_PHONE, masked)
    masked = RE_PHONE_SPACED.sub(TOKEN_PHONE, masked)
    masked = RE_ADDRESS_LINE.sub(TOKEN_ADDRESS, masked)
    masked = RE_PERSONAL_CK.sub(_mask_personal_ck, masked)
    if mask_account:
        masked = RE_BANK_ACCOUNT.sub(TOKEN_ACCOUNT, masked)
    return masked


def _mask_value(value: Any, key: str | None = None) -> Any:
    if isinstance(value, dict):
        return {k: _mask_value(v, key=str(k)) for k, v in value.items()}
    if isinstance(value, list):
        return [_mask_value(item, key=key) for item in value]
    if isinstance(value, tuple):
        return tuple(_mask_value(item, key=key) for item in value)

    if value is None or isinstance(value, (bool, int, float)):
        # Numeric account/tax fields stored as ints should still be masked
        if isinstance(value, int) and not isinstance(value, bool) and key:
            norm_key = _normalize_key(key)
            if norm_key in EXACT_KEY_TOKEN_MAP:
                return EXACT_KEY_TOKEN_MAP[norm_key]
        return value

    if isinstance(value, str):
        if not value.strip():
            return value
        if key is not None:
            norm_key = _normalize_key(key)
            if norm_key in EXACT_KEY_TOKEN_MAP:
                return EXACT_KEY_TOKEN_MAP[norm_key]
            if norm_key in NON_ACCOUNT_REF_KEYS:
                return _mask_free_text(value, mask_account=False)
            if norm_key == "counterparty":
                if _is_known_entity(value):
                    return value
                if _looks_like_person_name(value):
                    return TOKEN_BUYER_NAME
                return _mask_free_text(value)
        return _mask_free_text(value)

    return copy.deepcopy(value)


def mask_pii(payload: Any) -> Any:
    """Recursively mask all PII in a dict, list, tuple, or string without mutating input."""
    return _mask_value(payload, key=None)


def find_pii_leaks(payload: Any, path: str = "$") -> list[str]:
    """Fail-closed scanner returning paths/reasons if any raw PII pattern remains."""
    leaks: list[str] = []

    if isinstance(payload, dict):
        for k, v in payload.items():
            leaks.extend(find_pii_leaks(v, f"{path}.{k}"))
        return leaks

    if isinstance(payload, (list, tuple)):
        for idx, item in enumerate(payload):
            leaks.extend(find_pii_leaks(item, f"{path}[{idx}]"))
        return leaks

    if isinstance(payload, str):
        last_key = _normalize_key(path.rsplit(".", 1)[-1].split("[")[0])
        # Skip already-masked tokens
        if RE_EMAIL.search(payload):
            leaks.append(f"{path}: email_detected")
        if RE_PHONE_FULL.search(payload) or RE_PHONE_PARTIAL.search(payload) or RE_PHONE_SPACED.search(payload):
            leaks.append(f"{path}: phone_detected")
        if last_key not in NON_ACCOUNT_REF_KEYS and RE_BANK_ACCOUNT.search(payload):
            leaks.append(f"{path}: account_number_detected")
        if RE_CCCD_LABELED.search(payload):
            leaks.append(f"{path}: tax_or_id_detected")
        if RE_ADDRESS_LINE.search(payload):
            leaks.append(f"{path}: address_detected")
        for m in RE_PERSONAL_CK.finditer(payload):
            if _mask_personal_ck(m) != m.group(0):
                leaks.append(f"{path}: personal_ck_name_detected")
        # Check if an exact PII key still has an unmasked non-empty value
        if last_key in EXACT_KEY_TOKEN_MAP and payload.strip() and not payload.strip().endswith("_MASKED]"):
            leaks.append(f"{path}: unmasked_pii_field({last_key})")
        if last_key == "counterparty" and _looks_like_person_name(payload):
            leaks.append(f"{path}: unmasked_person_counterparty")

    return leaks


def assert_zero_pii(payload: Any) -> None:
    """Raise ValueError if any PII leak is detected (fail-closed guard before LLM call)."""
    leaks = find_pii_leaks(payload)
    if leaks:
        raise ValueError(f"Fail-closed Zero-PII violation: {'; '.join(leaks)}")
