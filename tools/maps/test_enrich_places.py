import json
import unittest
from pathlib import Path
from tools.maps.enrich_places import build
from tools.maps.guide_photos import credit
from tools.maps.refresh_wikidata import compact

ASSETS = Path(__file__).resolve().parents[2] / "apps/shared/guides"


def place(n, name, kind="peak", lat=420000000):
    return dict(id=f"node/{n}", name=name, kind=kind, latE7=lat, lonE7=230000000)


class GuideTests(unittest.TestCase):
    def test_distance_order_and_fallback(self):
        points = [place(1, "Spring", "water"), place(2, "Further", lat=420100000),
                  place(3, "Near", lat=420010000), place(4, "Away", lat=425000000)]
        rows = build(points, {"node/1": {"ele": "nan", "contact:phone": "123"}}, {}, {})
        self.assertEqual(len(rows), 4)
        spring = rows["node/1"]
        self.assertNotIn("elevation", spring)
        self.assertEqual(spring["attributes"]["Listed phone"], "123")
        self.assertEqual([x["name"] for x in spring["nearby"]], ["Near", "Further"])
        self.assertEqual(spring["nearby"][0]["metres"], 111)

    def test_reject_ambiguous_and_distant_matches(self):
        points = [place(1, "A"), place(2, "A 2"), place(3, "C")]
        tags = {"node/1": {"wikidata": "Q1"}, "node/2": {"wikidata": "Q1"},
                "node/3": {"wikipedia": "javascript:alert(1)"}}
        entity = dict(lat=42, lon=23, wiki="en:A", image="peak.jpg")
        articles = {"node/3": dict(lat=43, lon=23, qid="Q2", title="C", intro="Wrong mountain")}
        rows = build(points, tags, {"Q1": entity}, articles)
        self.assertIn("image", rows["node/1"])
        self.assertNotIn("image", rows["node/2"])
        self.assertNotIn("article", rows["node/3"])
        self.assertNotIn("summary", rows["node/3"])
        self.assertIsNone(compact({"claims": {}}))

    def test_missing_credits_are_not_published(self):
        self.assertIsNone(credit({"extmetadata": {}}))
        self.assertIsNone(credit({"extmetadata": {"Artist": {"value": "Someone"},
                                                 "LicenseShortName": {"value": "All rights reserved"}}}))

    def test_offline_preview_sources_and_files(self):
        def read(name):
            return json.loads((ASSETS / name).read_text(encoding="utf-8"))
        details = read("details.json")
        for key, photo in read("photos.json").items():
            self.assertEqual(photo["source"], details[key]["image"])
            self.assertTrue(photo["credit"])
            self.assertTrue((ASSETS / (photo["asset"] + ".jpg")).read_bytes().startswith(b"\xff\xd8"))
            if photo["license"] != "Public domain":
                self.assertTrue(photo["licenseURL"].startswith("https://creativecommons.org/licenses/"))
        for row in details.values():
            if row.get("excerpt"):
                self.assertTrue(row["article"].startswith("https://bg.wikipedia.org/wiki/"))
