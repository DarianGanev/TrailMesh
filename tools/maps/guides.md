# Offline place details

The region build runs this after extracting the search index. Use the same OSM extract for both steps. The regular build needs Python with osmium and uses the checked-in snapshots without network access.

```sh
python tools/maps/enrich_places.py region.osm.pbf pack/places.json pack/details.json
```

The optional details file is keyed by OSM type and ID. Nearby distances are straight-line distances, not walking routes. A place can have nearby landmarks without an article or photo. Both apps prefer curated guides and can use the bundled details with older region downloads.

## Refreshing the bundled data

Append `--refresh` to the command above to query Wikimedia and replace the Wikidata and article snapshots for the input region. Keep separate snapshots for other regions. Review ambiguous names, coordinates and article changes before publishing. Copy the resulting details.json to apps/shared/guides for the fallback, then run the following to rebuild the offline photo index.

```sh
python tools/maps/guide_photos.py apps/shared/guides
python -m unittest discover -s tools/maps -p test_enrich_places.py
```

Review the credits and include the JPEGs referenced in photos.json. Phones do not contact Wikimedia to populate a place.

## Sources

- [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), ODbL 1.0, for map features and derived distances.
- [Wikidata](https://www.wikidata.org/wiki/Wikidata:Copyright), CC0, for identifiers, descriptions, coordinates and links.
- Bulgarian Wikipedia contributors, [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). The shortened plain-text excerpts remain under that license. Each article URL in details.json links to the original page and its revision history.
- Wikimedia Commons previews are resized images. See apps/shared/guides/photos.json for the creator, source and license of each new photo.
