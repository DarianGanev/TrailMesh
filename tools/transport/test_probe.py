import json
from pathlib import Path
import struct
import unittest

from tools.transport.probe_wire_v2 import decode_message
from tools.transport.foreground_exchange import (
    MAX_PAYLOAD_BYTES,
    AdapterError,
    ExchangeError,
    decode_frame,
    encode_frame,
    loopback_send,
    make_test_payload,
    run_exchange,
    sha256_hex,
)


class ForegroundExchangeTests(unittest.TestCase):
    def test_probe_payload_matches_the_cross_platform_golden_vector(self):
        payload = make_test_payload(2048, attempt_index=0)

        self.assertEqual(len(payload), 2048)
        self.assertEqual(
            sha256_hex(payload),
            "b2a8170614e23194ae2951423d601987f518ce2f11205d7b0b708080103b9f76",
        )
        frame = encode_frame(payload)
        self.assertEqual(
            frame[:36].hex(),
            "00000800b2a8170614e23194ae2951423d601987f518ce2f11205d7b0b708080103b9f76",
        )
        self.assertEqual(decode_frame(frame), payload)

    def test_probe_payload_changes_for_each_attempt(self):
        first = make_test_payload(2048, attempt_index=0)
        second = make_test_payload(2048, attempt_index=1)

        self.assertNotEqual(first, second)
        self.assertNotEqual(sha256_hex(first), sha256_hex(second))

    def test_probe_payload_rejects_invalid_sizes_and_attempts(self):
        with self.assertRaises(ExchangeError):
            make_test_payload(0, attempt_index=0)
        with self.assertRaises(ExchangeError):
            make_test_payload(MAX_PAYLOAD_BYTES + 1, attempt_index=0)
        with self.assertRaises(ExchangeError):
            make_test_payload(2048, attempt_index=-1)

    def test_two_kib_loopback_records_a_successful_lifecycle(self):
        payload = bytes(range(256)) * 8
        evidence = run_exchange(
            payload,
            loopback_send,
            direction="iphone-to-android",
            internet_disabled=True,
            attempt_id="attempt-001",
        )

        self.assertTrue(evidence.success)
        self.assertTrue(evidence.internet_disabled)
        self.assertEqual(evidence.payload_size, 2048)
        self.assertEqual(evidence.expected_sha256, sha256_hex(payload))
        self.assertEqual(evidence.received_sha256, evidence.expected_sha256)
        self.assertEqual(
            [event.state for event in evidence.events],
            [
                "discovering",
                "connecting",
                "verifying_link",
                "transferring",
                "validating",
                "accepted",
            ],
        )

    def test_corruption_is_recorded_as_failure(self):
        payload = b"trailmesh"

        def corrupt(frame: bytes, record) -> bytes:
            loopback_send(frame, record)
            damaged = bytearray(frame)
            damaged[-1] ^= 0x01
            return bytes(damaged)

        evidence = run_exchange(
            payload,
            corrupt,
            direction="android-to-iphone",
            internet_disabled=True,
            attempt_id="attempt-002",
        )

        self.assertFalse(evidence.success)
        self.assertEqual(evidence.error, "exchange validation failed")
        self.assertEqual(evidence.failure_reason["stage"], "validating")
        self.assertEqual(evidence.events[-1].state, "failed")

    def test_adapter_failure_is_structured_without_false_success(self):
        def fail(_frame: bytes, record) -> bytes:
            record("discovering")
            raise AdapterError("permission denied", code="permission_denied", stage="discovering")

        evidence = run_exchange(
            b"payload",
            fail,
            direction="iphone-to-android",
            internet_disabled=False,
        )

        self.assertFalse(evidence.success)
        self.assertEqual(evidence.failure_reason["code"], "permission_denied")
        self.assertEqual(evidence.failure_reason["stage"], "discovering")
        self.assertEqual(evidence.error, "adapter operation failed")
        self.assertEqual(evidence.failure_reason["message"], "adapter operation failed")
        self.assertEqual(evidence.events[-1].state, "failed")

    def test_frame_rejects_oversized_payloads(self):
        with self.assertRaises(ExchangeError):
            encode_frame(b"x" * (MAX_PAYLOAD_BYTES + 1))

    def test_frame_rejects_trailing_bytes(self):
        frame = encode_frame(b"payload")
        with self.assertRaisesRegex(ExchangeError, "frame length"):
            decode_frame(frame + b"trailing")


VECTORS = json.loads(
    (Path(__file__).resolve().parents[2] / "protocol" / "probe-v2-vectors.json").read_text()
)
SID = "000102030405060708090a0b0c0d0e0f"
PID = "101112131415161718191a1b1c1d1e1f"
DIGEST = "0488cd1104793edb7467998202babda2bef3061a13d7a940b6cb50f70c5d5070"


class ProbeWireV2Tests(unittest.TestCase):
    def test_literal_hello_binds_two_distinct_sessions_and_fixed_batch(self):
        self.assertEqual(decode_message(bytes.fromhex(VECTORS["hello"])), {
            "kind": "hello", "sessionID": SID, "peerSessionID": PID,
            "payloadSize": 2048, "attemptCount": 20,
        })

    def test_literal_data_correlates_payload_and_index_with_sender_session(self):
        self.assertEqual(decode_message(bytes.fromhex(VECTORS["data"])), {
            "kind": "data", "sessionID": SID, "attemptIndex": 3,
            "payload": bytes([3, 4, 5, 6]), "digest": DIGEST,
        })

    def test_literal_ack_keeps_session_index_acceptance_and_digest(self):
        self.assertEqual(decode_message(bytes.fromhex(VECTORS["ack"])), {
            "kind": "ack", "sessionID": SID, "attemptIndex": 3,
            "accepted": True, "digest": DIGEST,
        })

    def test_finish_and_reciprocal_ack_keep_exact_totals_and_session_direction(self):
        self.assertEqual(decode_message(bytes.fromhex(VECTORS["finish"])), {
            "kind": "finish", "sessionID": SID, "peerSessionID": PID,
            "acknowledgement": False, "successfulAttempts": 19, "failedAttempts": 1,
        })
        self.assertEqual(decode_message(bytes.fromhex(VECTORS["finish_ack"])), {
            "kind": "finish", "sessionID": PID, "peerSessionID": SID,
            "acknowledgement": True, "successfulAttempts": 19, "failedAttempts": 1,
        })

    def test_each_frame_rejects_truncation_and_trailing_bytes(self):
        for name in ("hello", "data", "ack", "finish", "finish_ack"):
            wire = bytes.fromhex(VECTORS[name])
            for invalid in (wire[:-1], wire + b"\x00"):
                with self.subTest(name=name, length=len(invalid)):
                    with self.assertRaises(ExchangeError):
                        decode_message(invalid)

    def test_impossible_attempt_size_status_and_finish_totals_are_rejected(self):
        ack = bytearray.fromhex(VECTORS["ack"])
        data = bytearray.fromhex(VECTORS["data"])
        hello = bytearray.fromhex(VECTORS["hello"])
        finish = bytearray.fromhex(VECTORS["finish"])
        invalid = []
        for index in (20, 0x80000000, 0xFFFFFFFF):
            frame = bytearray(ack)
            frame[20:24] = struct.pack("!I", index)
            invalid.append(frame)
        ack[24] = 2
        invalid.append(ack)
        data[24:28] = struct.pack("!I", 0)  # Embedded payload length, not attempt index.
        invalid.append(data)
        hello[36:40] = struct.pack("!I", 1234)
        invalid.append(hello)
        finish[41:45] = struct.pack("!I", 2)
        invalid.append(finish)
        for frame in invalid:
            with self.subTest(wire=frame[:4]):
                with self.assertRaises(ExchangeError):
                    decode_message(bytes(frame))

    def test_data_rejects_out_of_range_attempt_with_unchanged_payload_and_checksum(self):
        data = bytearray.fromhex(VECTORS["data"])
        data[20:24] = struct.pack("!I", 20)
        with self.assertRaises(ExchangeError):
            decode_message(bytes(data))

    def test_checksum_corruption_and_unknown_version_are_rejected(self):
        damaged = bytearray.fromhex(VECTORS["data"])
        damaged[-1] ^= 1
        for frame in (bytes(damaged), b"TMD1" + bytes(damaged[4:]), b"x" * 20000):
            with self.assertRaises(ExchangeError):
                decode_message(frame)
