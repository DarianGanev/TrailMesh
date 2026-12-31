"""Signing, canonical encoding and admission of public reports."""

from __future__ import annotations

import base64
import hashlib
import json
import math
import re
from dataclasses import dataclass
from enum import Enum
from pathlib import Path
from typing import Any

import rfc8785
from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives.asymmetric.ed25519 import (
    Ed25519PrivateKey,
    Ed25519PublicKey,
)

CORE_DOMAIN = b"TrailMesh/core/v1\n"
ID_DOMAIN = b"TrailMesh/id/v1\n"
_BASE64URL_RE = re.compile(r"^[A-Za-z0-9_-]*$")


def b64url_encode(value: bytes) -> str:
    """Encode bytes as unpadded Base64URL."""

    return base64.urlsafe_b64encode(value).rstrip(b"=").decode("ascii")


def b64url_decode(value: str) -> bytes:
    """Decode strict, unpadded Base64URL and reject ambiguous input."""

    if not isinstance(value, str) or "=" in value or not _BASE64URL_RE.fullmatch(value):
        raise ValueError("value must be unpadded Base64URL")
    try:
        decoded = base64.b64decode(
            value + "=" * (-len(value) % 4), altchars=b"-_", validate=True
        )
    except (ValueError, base64.binascii.Error) as exc:
        raise ValueError("invalid Base64URL") from exc
    if b64url_encode(decoded) != value:
        raise ValueError("value is not canonical Base64URL")
    return decoded


def canonical_core_bytes(core: Any) -> bytes:
    """Return RFC 8785 canonical UTF-8 bytes for a protocol core."""

    return rfc8785.dumps(core)


def parse_json_strict(value: str | bytes) -> Any:
    """Reject duplicate keys, non-standard constants, and non-finite numbers."""

    def reject_duplicates(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
        result: dict[str, Any] = {}
        for key, item in pairs:
            if key in result:
                raise ValueError(f"duplicate JSON key: {key}")
            result[key] = item
        return result

    def reject_constant(value: str) -> None:
        raise ValueError(f"non-standard JSON constant: {value}")

    def finite_float(value: str) -> float:
        number = float(value)
        if not math.isfinite(number):
            raise ValueError("non-finite JSON number")
        return number

    return json.loads(
        value,
        object_pairs_hook=reject_duplicates,
        parse_constant=reject_constant,
        parse_float=finite_float,
    )


def bundle_id(core_bytes: bytes) -> str:
    """Compute the lowercase SHA-256 bundle ID from canonical core bytes."""

    return hashlib.sha256(ID_DOMAIN + core_bytes).hexdigest()


def sign_core(private_key: Ed25519PrivateKey, core_bytes: bytes) -> str:
    """Sign the domain-separated canonical core and return Base64URL."""

    return b64url_encode(private_key.sign(CORE_DOMAIN + core_bytes))


def verify_core(public_key: bytes, core_bytes: bytes, signature: str) -> None:
    """Verify a domain-separated signature, raising on invalid input."""

    Ed25519PublicKey.from_public_bytes(public_key).verify(
        b64url_decode(signature), CORE_DOMAIN + core_bytes
    )


_PROFILE = json.loads((Path(__file__).resolve().parents[2] /
                       "protocol/report-v1-profile.json").read_text(encoding="utf-8"))
_LIMITS = _PROFILE["limits"]
MAX_ENVELOPE_BYTES = _LIMITS["envelope_bytes"]
_ID = re.compile(r"[0-9a-f]{64}\Z")


def _integer(value: object) -> bool:
    return type(value) is int and abs(value) <= _LIMITS["safe_integer"]


def _valid_tree(value: object) -> bool:
    """Reject lossy numeric coercions and invalid Unicode before canonicalization."""
    if isinstance(value, str):
        value.encode("utf-8", errors="strict")
        return True
    if value is None or _integer(value):
        return True
    if isinstance(value, dict):
        return all(_valid_tree(k) and _valid_tree(v) for k, v in value.items())
    if isinstance(value, list):
        return all(_valid_tree(v) for v in value)
    return False


def _depth_ok(text: str) -> bool:
    depth = 0
    quoted = escaped = False
    for char in text:
        if quoted:
            if escaped:
                escaped = False
            elif char == "\\":
                escaped = True
            elif char == '"':
                quoted = False
        elif char == '"':
            quoted = True
        elif char in "[{":
            depth += 1
            if depth > _LIMITS["json_depth"]:
                return False
        elif char in "]}":
            depth -= 1
    return True  # The JSON parser checks syntax, matching delimiters, and trailing data.


def _fields(value: object, name: str) -> bool:
    return isinstance(value, dict) and set(value) == set(_PROFILE[name])


def _binary(value: object, size: int) -> bytes:
    decoded = b64url_decode(value)
    if len(decoded) != size:
        raise ValueError("binary length")
    return decoded


def _identifier(value: object) -> bool:
    return isinstance(value, str) and _ID.fullmatch(value) is not None


class RejectionCode(str, Enum):
    INVALID = "invalid"
    EXPIRED = "expired"
    UNSUPPORTED = "unsupported"


@dataclass(frozen=True, slots=True)
class ReportRejection:
    code: RejectionCode
    reason: str


@dataclass(frozen=True, slots=True)
class ReportProjection:
    event_id: bytes
    category: str
    status: str
    observed_at_ms: int
    lat_e7: int
    lon_e7: int
    accuracy_m: int
    note: str
    supersedes: str | None


@dataclass(frozen=True, slots=True)
class ValidatedReport:
    bundle_id: str
    canonical_core: bytes
    canonical_envelope: bytes
    author_key: bytes
    signature: bytes
    created_at_ms: int
    expires_at_ms: int
    max_hops: int
    report: ReportProjection


def validate_report(raw: bytes, *, now_ms: int) -> ValidatedReport | ReportRejection:
    """Verify and admit one report; caller supplies its local clock estimate."""
    if not _integer(now_ms) or now_ms < 0:
        raise ValueError("now_ms must be a nonnegative safe integer")

    def invalid(reason: str) -> ReportRejection:
        return ReportRejection(RejectionCode.INVALID, reason)

    if not isinstance(raw, bytes):
        return invalid("encoding")
    if len(raw) > MAX_ENVELOPE_BYTES:
        return invalid("size")
    try:
        text = raw.decode("utf-8", errors="strict")
        if text.startswith("\ufeff"):
            return invalid("encoding")
        if not _depth_ok(text):
            return invalid("depth")
        value = parse_json_strict(text)
        if not _valid_tree(value):
            return invalid("types")
    except (ValueError, RecursionError):
        return invalid("encoding")
    if not _fields(value, "envelope_fields"):
        return invalid("fields")
    core = value["core"]
    if not _fields(core, "core_fields"):
        return invalid("fields")
    if core["protocol"] != "trailmesh" or not _integer(core["version"]) or not isinstance(core["kind"], str):
        return invalid("protocol")
    if core["version"] != 1 or core["kind"] != "report":
        return ReportRejection(RejectionCode.UNSUPPORTED, "protocol")
    body = core["body"]
    if not _fields(body, "body_fields"):
        return invalid("fields")
    try:
        author = _binary(core["author_key"], 32)
        _binary(core["nonce"], 16)
        event = _binary(body["event_id"], 16)
        signature = _binary(value["signature"], 64)
    except ValueError:
        return invalid("binary")
    if not _identifier(value["bundle_id"]) or (body["supersedes"] is not None and not _identifier(body["supersedes"])):
        return invalid("identifier")
    category, status, note = body["category"], body["status"], body["note"]
    if (not isinstance(category, str) or not isinstance(status, str) or
            status not in _PROFILE["category_statuses"].get(category, ())):
        return invalid("category_status")
    if (not isinstance(note, str) or len(note) > _LIMITS["note_scalars"] or
            len(note.encode("utf-8")) > _LIMITS["note_utf8_bytes"]):
        return invalid("note")
    created, expires, hops = core["created_at_ms"], core["expires_at_ms"], core["max_hops"]
    observed, lat, lon, accuracy = (body[k] for k in ("observed_at_ms", "lat_e7", "lon_e7", "accuracy_m"))
    if not all(_integer(n) for n in (created, expires, hops, observed, lat, lon, accuracy)):
        return invalid("types")
    if not (0 <= observed <= created < expires and expires - created <= _LIMITS["lifetime_ms"]):
        return invalid("times")
    if not (abs(lat) <= _LIMITS["latitude_e7"] and abs(lon) <= _LIMITS["longitude_e7"] and
            accuracy >= 0 and 0 <= hops <= _LIMITS["max_hops"]):
        return invalid("bounds")
    canonical = canonical_core_bytes(core)
    if bundle_id(canonical) != value["bundle_id"]:
        return invalid("identifier")
    try:
        verify_core(author, canonical, value["signature"])
    except InvalidSignature:
        return invalid("signature")
    if created > now_ms + _LIMITS["future_tolerance_ms"]:
        return invalid("future")
    if now_ms >= expires:
        return ReportRejection(RejectionCode.EXPIRED, "expiry")
    return ValidatedReport(
        bundle_id=value["bundle_id"], canonical_core=canonical,
        canonical_envelope=canonical_core_bytes(value), author_key=author,
        signature=signature, created_at_ms=created, expires_at_ms=expires, max_hops=hops,
        report=ReportProjection(event, category, status, observed, lat, lon, accuracy, note, body["supersedes"]),
    )
