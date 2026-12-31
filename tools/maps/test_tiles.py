from contextlib import closing
import gzip
import json
from pathlib import Path
import sqlite3
import struct
import zlib
import tempfile
import unittest

from tools.maps.terrain import build_mbtiles, tile_coordinates, validate_png
from validate_mbtiles import validate_mbtiles


# MVT 2 layer "transportation", extent 4096, with one point at (1, 2).
POINT_TILE = bytes.fromhex('1a1e78020a0e7472616e73706f72746174696f6e120718012203090204288020')


class MBTilesTests(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory(); self.addCleanup(self.temp.cleanup)
        self.path=Path(self.temp.name)/'map.mbtiles'
        with closing(sqlite3.connect(self.path, isolation_level=None)) as db:
            db.executescript('CREATE TABLE metadata(name TEXT,value TEXT); CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB);')
            db.executemany('INSERT INTO metadata VALUES (?,?)',[('bounds','22.95,41.75,24.05,42.5'),('minzoom','0'),('maxzoom','14'),('format','pbf'),('json',json.dumps({'vector_layers':[{'id':'transportation'}]}))])
            db.execute('INSERT INTO tiles VALUES (14,9250,6100,?)',(gzip.compress(POINT_TILE),))

    def test_valid_declared_region(self):
        with closing(sqlite3.connect(self.path, isolation_level=None)) as db:
            db.execute('INSERT INTO tiles VALUES (14,9251,6100,?)',(gzip.compress(b''),))
        self.assertEqual(validate_mbtiles(self.path,[229500000,417500000,240500000,425000000])['tileCount'],2)

    def test_zero_area_missing_or_mismatched_bounds_fail_before_conversion(self):
        for bounds in ['0,0,0,0','22.95,41.75,24.05,nan','22,41,24,43','bad']:
            with closing(sqlite3.connect(self.path, isolation_level=None)) as db: db.execute("UPDATE metadata SET value=? WHERE name='bounds'",(bounds,))
            with self.subTest(bounds=bounds), self.assertRaisesRegex(ValueError,'bounds'): validate_mbtiles(self.path,[229500000,417500000,240500000,425000000])

    def test_empty_tiles_fail(self):
        with closing(sqlite3.connect(self.path, isolation_level=None)) as db: db.execute('DELETE FROM tiles')
        with self.assertRaisesRegex(ValueError,'tiles'): validate_mbtiles(self.path,[229500000,417500000,240500000,425000000])

    def test_every_payload_must_be_a_bounded_gzip_vector_tile(self):
        valid_gzip = gzip.compress(POINT_TILE)
        for payload in (
            b'not a vector tile',
            POINT_TILE,
            valid_gzip[:-1],
            valid_gzip + gzip.compress(POINT_TILE),
            gzip.compress(b'not a vector tile'),
            gzip.compress(bytes.fromhex('0801')),  # Nonempty protobuf with no MVT layers.
            gzip.compress(bytes.fromhex('1a00')),  # Layer lacks required fields.
            gzip.compress(POINT_TILE.replace(b'\x09\x02\x04', b'\x00\x02\x04')),
            gzip.compress(b'\x00' * (16 * 1024 * 1024 + 1)),
            valid_gzip + b'\x00' * (16 * 1024 * 1024),
        ):
            with closing(sqlite3.connect(self.path, isolation_level=None)) as db:
                db.execute('INSERT OR REPLACE INTO tiles(rowid,zoom_level,tile_column,tile_row,tile_data) VALUES (2,14,9251,6100,?)', (payload,))
            with self.subTest(payload=payload[:24]), self.assertRaisesRegex(ValueError, '14/9251/6100'):
                validate_mbtiles(self.path,[229500000,417500000,240500000,425000000])

    def test_missing_bounds_fail(self):
        with closing(sqlite3.connect(self.path, isolation_level=None)) as db: db.execute("DELETE FROM metadata WHERE name='bounds'")
        with self.assertRaisesRegex(ValueError,'bounds'): validate_mbtiles(self.path,[229500000,417500000,240500000,425000000])


def png():
    def chunk(kind, payload):
        return struct.pack(">I", len(payload)) + kind + payload + struct.pack(">I", zlib.crc32(kind + payload))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 256, 256, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress((b"\0" + b"\x80\0\0" * 256) * 256)) + chunk(b"IEND", b""))


class TerrainTests(unittest.TestCase):
    def test_coordinates_cover_rila_and_are_bounded(self):
        tiles = tile_coordinates([22.95, 41.75, 24.05, 42.50], 10, 12)
        self.assertIn((12, 2313, 1517), tiles)
        self.assertEqual(len(set(tiles)), len(tiles))
        self.assertLess(len(tiles), 1000)
        for bounds in ([170, 40, -170, 45], [0, float("nan"), 1, 2], [-181, 0, 1, 2], [0, 0, 0, 1]):
            with self.assertRaises(ValueError):
                tile_coordinates(bounds, 10, 12)
        with self.assertRaises(ValueError):
            tile_coordinates([-180, -80, 180, 80], 10, 12)

    def test_png_rejects_corruption_trailing_data_and_oversized_input(self):
        image = png()
        validate_png(image)
        for bad in (b"<html>error</html>", image[:-1], image + b"extra", image[:40] + bytes([image[40] ^ 1]) + image[41:]):
            with self.assertRaises(ValueError):
                validate_png(bad)
        with self.assertRaises(ValueError):
            validate_png(b"x" * (1024 * 1024 + 1))

    def test_png_bounds_decompression_even_for_valid_chunk_checksums(self):
        image = png()
        compressed = zlib.compress(b"x" * (4 * 1024 * 1024))
        chunk = (struct.pack(">I", len(compressed)) + b"IDAT" + compressed
                 + struct.pack(">I", zlib.crc32(b"IDAT" + compressed)))
        # Keep the valid header and IEND, replacing only the pixel stream.
        bad = image[:33] + chunk + image[-12:]
        with self.assertRaisesRegex(ValueError, "pixel stream size mismatch"):
            validate_png(bad)

    def test_build_writes_tms_rows_and_provenance(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "terrain.mbtiles"
            calls = []
            def fetch(z, x, y):
                calls.append((z,x,y))
                return png(), {"imagerySources":"eudem/test.tif", "lastModified":"2017-11-22", "versionId":"test"}
            lock = build_mbtiles(output, [23.36, 42.16, 23.38, 42.18], 10, 10, fetch=fetch)
            with sqlite3.connect(output) as db:
                self.assertEqual(db.execute("SELECT tile_row FROM tiles").fetchone()[0], 2**10 - 1 - calls[0][2])
                metadata = dict(db.execute("SELECT name,value FROM metadata"))
                self.assertEqual(metadata["format"], "png")
                for credit in ("Mapzen Terrain Tiles", "Copernicus EU-DEM", "USGS"):
                    self.assertRegex(metadata["attribution"], rf'<a href="https://[^"]+">{credit}</a>')
            db.close()
            self.assertEqual(lock["tiles"][0]["imagerySources"], "eudem/test.tif")
            self.assertEqual(len(lock["tiles"][0]["sha256"]), 64)
            with self.assertRaises(FileExistsError):
                build_mbtiles(output, [23.36, 42.16, 23.38, 42.18], 10, 10, fetch=fetch)

    def test_lock_mismatch_never_publishes_database(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "terrain.mbtiles"
            bounds = [23.36, 42.16, 23.38, 42.18]
            lock = {"format":1,"bounds":bounds,"minZoom":10,"maxZoom":10,"tiles":[{"z":10,"x":578,"y":379,"sha256":"0"*64}]}
            with self.assertRaises(ValueError):
                build_mbtiles(output, bounds, 10, 10, fetch=lambda *args: (png(),{}), lock=lock)
            self.assertFalse(output.exists())
            self.assertFalse(output.with_suffix(".mbtiles.partial").exists())

    def test_publication_preserves_a_concurrently_created_output(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "terrain.mbtiles"

            def fetch(*args):
                output.write_bytes(b"published by another builder")
                return png(), {}

            with self.assertRaises(FileExistsError):
                build_mbtiles(output, [23.36, 42.16, 23.38, 42.18], 10, 10, fetch=fetch)
            self.assertEqual(output.read_bytes(), b"published by another builder")
            self.assertFalse(output.with_suffix(".mbtiles.partial").exists())
