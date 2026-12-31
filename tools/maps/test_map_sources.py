import hashlib
import json
import shutil
import sys
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from fetch_pbf import cache_source


class SourceCacheTests(unittest.TestCase):
    def test_mismatched_primary_uses_verified_archive(self):
        complete = b"complete source"
        digest = hashlib.sha256(complete).hexdigest()
        primary = "https://upstream.example.invalid/source.osm.pbf"
        archive = "https://archive.example.invalid/source.osm.pbf"
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "source.osm.pbf"
            attempted = []

            def download(command, **kwargs):
                attempted.append(command[-1])
                target = Path(command[-2])
                self.assertFalse(target.exists())
                target.write_bytes(b"!" * len(complete) if command[-1] == primary else complete)

            with patch("fetch_pbf.subprocess.run", side_effect=download):
                cache_source(output, primary, len(complete), digest, fallback_url=archive)

            self.assertEqual(attempted, [primary, archive])
            self.assertEqual(output.read_bytes(), complete)

    def test_unavailable_primary_uses_verified_archive(self):
        complete = b"complete source"
        digest = hashlib.sha256(complete).hexdigest()
        primary = "https://upstream.example.invalid/source.osm.pbf"
        archive = "https://archive.example.invalid/source.osm.pbf"
        for exit_code, status in ((22, "404"), (22, "410"), (22, "503"), (7, "000"), (28, "000")):
            with self.subTest(exit_code=exit_code, status=status), tempfile.TemporaryDirectory() as directory:
                output = Path(directory) / "source.osm.pbf"
                attempted = []

                def download(command, **kwargs):
                    attempted.append(command[-1])
                    if command[-1] == primary:
                        raise subprocess.CalledProcessError(exit_code, command, output=status)
                    Path(command[-2]).write_bytes(b"!" * len(complete))

                with patch("fetch_pbf.subprocess.run", side_effect=download):
                    with self.assertRaisesRegex(ValueError, "SHA256"):
                        cache_source(output, primary, len(complete), digest, fallback_url=archive)
                self.assertEqual(attempted, [primary, archive])
                self.assertFalse(output.exists())

                def download_verified(command, **kwargs):
                    attempted.append(command[-1])
                    if command[-1] == primary:
                        raise subprocess.CalledProcessError(exit_code, command, output=status)
                    Path(command[-2]).write_bytes(complete)

                with patch("fetch_pbf.subprocess.run", side_effect=download_verified):
                    cache_source(output, primary, len(complete), digest, fallback_url=archive)
                    cache_source(output, primary, len(complete), digest, fallback_url=archive)
                self.assertEqual(attempted, [primary, archive, primary, archive])
                self.assertEqual(output.read_bytes(), complete)

    def test_failed_download_retries_then_reuses_verified_cache(self):
        complete = b"complete source"
        digest = hashlib.sha256(complete).hexdigest()
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "source.osm.pbf"

            def disconnect(command, **kwargs):
                download = Path(command[-2])
                self.assertFalse(output.exists())
                download.write_bytes(b"partial")
                raise subprocess.CalledProcessError(18, command)

            with patch("fetch_pbf.subprocess.run", side_effect=disconnect), self.assertRaises(subprocess.CalledProcessError):
                cache_source(output, "https://example.invalid", len(complete), digest)
            self.assertEqual(list(output.parent.iterdir()), [])

            def invalid_download(command, **kwargs):
                Path(command[-2]).write_bytes(b"!" * len(complete))

            with patch("fetch_pbf.subprocess.run", side_effect=invalid_download), self.assertRaisesRegex(ValueError, "SHA256"):
                cache_source(output, "https://example.invalid", len(complete), digest)
            self.assertEqual(list(output.parent.iterdir()), [])

            output.write_bytes(b"old truncated cache")

            def valid_download(command, **kwargs):
                self.assertEqual(output.read_bytes(), b"old truncated cache")
                Path(command[-2]).write_bytes(complete)

            with patch("fetch_pbf.subprocess.run", side_effect=valid_download) as run:
                cache_source(output, "https://example.invalid", len(complete), digest)
                cache_source(output, "https://example.invalid", len(complete), digest)
                run.assert_called_once()
            self.assertEqual(output.read_bytes(), complete)
            self.assertEqual(list(output.parent.iterdir()), [output])


class TilemakerTests(unittest.TestCase):
    def test_generated_mbtiles_config_includes_linked_osm_credit_and_trail_names(self):
        tools = Path(__file__).resolve().parent
        with tempfile.TemporaryDirectory() as directory:
            subprocess.run([sys.executable, tools / "prepare_tilemaker.py", tools / "upstream", directory], check=True)
            config = json.loads((Path(directory) / "config.json").read_text(encoding="utf-8"))
        self.assertEqual(
            config["settings"]["metadata"]["attribution"],
            '<a href="https://www.openstreetmap.org/copyright">© OpenStreetMap contributors</a>',
        )
        self.assertEqual(config["layers"]["transportation_name_detail"]["minzoom"], 13)

    def test_generated_lua_prioritizes_huts_and_shelters_on_mixed_tags(self):
        tools = Path(__file__).resolve().parent
        interpreter = shutil.which("lua5.4") or shutil.which("lua")
        with tempfile.TemporaryDirectory() as directory:
            subprocess.run([sys.executable, tools / "prepare_tilemaker.py", tools / "upstream", directory], check=True)
            generated = (Path(directory) / "process.lua").read_text(encoding="utf-8")
            self.assertNotIn("for k,list in pairs(poiTags)", generated)
            self.assertIn("table.sort(poiTagOrder)", generated)
            if interpreter is None:
                self.skipTest("Lua interpreter unavailable")

            # Run the actual generated function and upstream classification
            # tables without Tilemaker's geometry APIs.
            tables = generated[generated.index("poiTags "):generated.index("poiClassRanks ")]
            ranks_start = generated.index("poiClassRanks   =")
            ranks = generated[ranks_start:generated.index("}", ranks_start) + 1]
            function = generated[generated.index("local poiTagOrder"):generated.index("function SetBuildingHeightAttributes")]
            script = Path(directory) / "check.lua"
            script.write_text('''
function Set(values)
    local result = {}
    for _, value in ipairs(values) do result[value] = true end
    return result
end
''' + tables + ranks + "\n" + function + '''
local function check(tags, expectedClass, expectedSubclass)
    local object = { Find = function(_, key) return tags[key] or "" end }
    local rank, class, subclass = GetPOIRank(object)
    assert(type(rank) == "number")
    assert(class == expectedClass)
    assert(subclass == expectedSubclass)
end
check({ tourism = "alpine_hut", amenity = "restaurant" }, "lodging", "alpine_hut")
check({ tourism = "wilderness_hut", amenity = "shelter" }, "lodging", "wilderness_hut")
check({ amenity = "shelter", tourism = "picnic_site" }, poiClasses.shelter or "amenity", "shelter")
check({ amenity = "cafe", tourism = "hotel" }, poiClasses.cafe or "amenity", "cafe")
''', encoding="utf-8")
            subprocess.run([interpreter, script], check=True)
