"""Fail clearly on incomplete tilemaker output before PMTiles conversion."""
import argparse
import json
import math
import sqlite3
import zlib
from contextlib import closing
from pathlib import Path

from google.protobuf.message import DecodeError
from mapbox_vector_tile.Mapbox.vector_tile_pb2 import tile as VectorTile

MAX_COMPRESSED_BYTES = 16 * 1024 * 1024
MAX_DECOMPRESSED_BYTES = 16 * 1024 * 1024


def valid_geometry(feature):
    # MVT geometry is a sequence of packed commands and coordinate operands.
    commands = feature.geometry
    if feature.type == VectorTile.GeomType.Point:
        return (len(commands) > 1 and commands[0] & 7 == 1
                and len(commands) == 1 + 2 * (commands[0] >> 3))
    if feature.type not in (VectorTile.GeomType.LineString, VectorTile.GeomType.Polygon) or not commands:
        return False

    polygon = feature.type == VectorTile.GeomType.Polygon
    index = 0
    while index < len(commands):
        if index + 3 >= len(commands) or commands[index] != 9:  # MoveTo(1), x, y
            return False
        line_to = commands[index + 3]
        count = line_to >> 3
        if line_to & 7 != 2 or count < (2 if polygon else 1):
            return False
        index += 4 + 2 * count
        if polygon:
            if index >= len(commands) or commands[index] != 15:  # ClosePath(1)
                return False
            index += 1
    return index == len(commands)


def validate_vector_tile(compressed):
    if compressed is None:
        raise ValueError('expected a bounded gzip blob')
    gzip = zlib.decompressobj(wbits=16 + zlib.MAX_WBITS)
    raw = gzip.decompress(compressed, MAX_DECOMPRESSED_BYTES + 1)
    if len(raw) > MAX_DECOMPRESSED_BYTES or not gzip.eof or gzip.unused_data:
        raise ValueError('invalid or oversized gzip stream')

    # Tilemaker also emits the canonical empty tile for some edge coordinates.
    if not raw:
        return
    tile = VectorTile.FromString(raw)
    if not tile.IsInitialized() or not tile.layers:
        raise ValueError('missing vector tile layers or required layer fields')
    names = set()
    for layer in tile.layers:
        if layer.version != 2 or not layer.name or not layer.extent or layer.name in names:
            raise ValueError('invalid vector tile layer')
        names.add(layer.name)
        for feature in layer.features:
            tags = feature.tags
            if (len(tags) % 2 or any(key >= len(layer.keys) for key in tags[::2])
                    or any(value >= len(layer.values) for value in tags[1::2])):
                raise ValueError('invalid vector tile feature tags')
            if not valid_geometry(feature):
                raise ValueError('invalid vector tile feature geometry')


def validate_mbtiles(path, bounds_e7):
    with closing(sqlite3.connect(Path(path).resolve().as_uri()+'?mode=ro',uri=True)) as db:
        if db.execute('PRAGMA integrity_check').fetchall()!=[('ok',)]:
            raise ValueError('tilemaker MBTiles SQLite integrity failure')
        rows=db.execute('SELECT name,value FROM metadata').fetchall()
        metadata=dict(rows)
        if len(rows)!=len(metadata): raise ValueError('duplicate MBTiles metadata')
        try: bounds=[float(v) for v in metadata['bounds'].split(',')]
        except (KeyError,ValueError): raise ValueError('missing or invalid MBTiles bounds') from None
        if (len(bounds)!=4 or not all(math.isfinite(v) for v in bounds)
                or not -180<=bounds[0]<bounds[2]<=180
                or not -85.05112878<=bounds[1]<bounds[3]<=85.05112878
                or any(abs(a-b/1e7)>1e-7 for a,b in zip(bounds,bounds_e7))):
            raise ValueError('MBTiles bounds must equal declared nonzero region; preserve extract header with --set-bounds')
        if metadata.get('minzoom')!='0' or metadata.get('maxzoom')!='14' or metadata.get('format')!='pbf':
            raise ValueError('unexpected MBTiles format or zoom range')
        count=db.execute('SELECT count(*) FROM tiles').fetchone()[0]
        if not count or db.execute('SELECT count(*) FROM tiles WHERE tile_data IS NULL OR length(tile_data)=0 OR zoom_level<0 OR zoom_level>14 OR tile_column<0 OR tile_row<0 OR tile_column>=(1<<zoom_level) OR tile_row>=(1<<zoom_level)').fetchone()[0]:
            raise ValueError('MBTiles tiles missing, empty or outside valid tile coordinates')
        try: layers=json.loads(metadata['json'])['vector_layers']
        except (KeyError,ValueError,TypeError): raise ValueError('missing MBTiles vector layer metadata') from None
        if not isinstance(layers,list) or not layers: raise ValueError('empty MBTiles vector layer metadata')
        tiles = db.execute(
            "SELECT zoom_level, tile_column, tile_row, CASE "
            "WHEN typeof(tile_data) = 'blob' AND length(tile_data) <= ? THEN tile_data END FROM tiles",
            (MAX_COMPRESSED_BYTES,),
        )
        for zoom, column, row, compressed in tiles:
            try:
                validate_vector_tile(compressed)
            except (DecodeError, ValueError, zlib.error) as error:
                raise ValueError(f'invalid MBTiles vector tile at {zoom}/{column}/{row}: {error}') from error
        return dict(bounds=bounds,tileCount=count,minZoom=0,maxZoom=14,sqliteIntegrity='ok')


def prepare_tilemaker(source, out):
    config=json.loads((source/'config-openmaptiles.json').read_text())
    config['layers']={k:v for k,v in config['layers'].items() if 'source' not in v}
    config['layers']['poi']['minzoom']=10
    config['layers']['mountain_peak']['minzoom']=10
    config['layers']['transportation_name_detail']['minzoom']=13
    config['settings']['filemetadata'].pop('tiles',None)
    config['settings']['name']='Rila hiking OSM'
    # Tilemaker reads settings.metadata for SQLite output. The PMTiles converter
    # carries the attribution through as TileJSON, where the renderer can read it.
    config['settings'].setdefault('metadata', {})['attribution'] = (
        '<a href="https://www.openstreetmap.org/copyright">© OpenStreetMap contributors</a>'
    )
    (out/'config.json').write_text(json.dumps(config), encoding='utf-8')
    lua=(source/'process-openmaptiles.lua').read_text()
    lua=lua.replace('additional_languages = { }','additional_languages = { "bg", "en" }')
    lua=lua.replace('"alpine_hut", "aquarium"','"alpine_hut", "wilderness_hut", "aquarium"')
    lua=lua.replace('alpine_hut="lodging"','wilderness_hut="lodging", alpine_hut="lodging"')
    lua=lua.replace('way:Attribute("class", h)','way:Attribute("class", h)\n\t\t\tway:Attribute("subclass", highway)\n\t\t\tway:Attribute("sac_scale", way:Find("sac_scale"))\n\t\t\tway:Attribute("trail_visibility", way:Find("trail_visibility"))')
    # Preserve all mapped minor trails at useful hiking zooms, including tracks and steps.
    lua=lua.replace('-- Write to layer','if h == "path" or h == "track" then minzoom = 10 end\n\t\t-- Write to layer')
    lua=lua.replace('if rank>4 then layer="poi_detail" end','if rank>4 and subclass~="alpine_hut" and subclass~="wilderness_hut" and subclass~="shelter" then layer="poi_detail" end')
    poi_function = 'function GetPOIRank(obj)\n\tlocal k,list,v,class,rank'
    if lua.count(poi_function) != 1 or lua.count('for k,list in pairs(poiTags) do') != 1:
        raise ValueError('unexpected upstream GetPOIRank implementation')
    lua = lua.replace(poi_function, '''-- Lua table traversal order is unspecified. Sort once, then reuse the order.
local poiTagOrder = {}
for key in pairs(poiTags) do table.insert(poiTagOrder, key) end
table.sort(poiTagOrder)

function GetPOIRank(obj)
	local tourism = obj:Find("tourism")
	if tourism == "alpine_hut" or tourism == "wilderness_hut" then
		return poiClassRanks.lodging or 25, "lodging", tourism
	end
	if obj:Find("amenity") == "shelter" then
		local class = poiClasses.shelter or "amenity"
		return poiClassRanks[class] or 25, class, "shelter"
	end
	local v,class,rank''')
    lua = lua.replace('for k,list in pairs(poiTags) do',
                      'for _,k in ipairs(poiTagOrder) do\n\t\tlocal list = poiTags[k]')
    (out/'process.lua').write_text(lua)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["prepare", "validate"])
    parser.add_argument("source", type=Path)
    parser.add_argument("target", type=Path)
    args = parser.parse_args()
    if args.action == "prepare":
        prepare_tilemaker(args.source, args.target)
    else:
        metadata = json.loads(args.target.read_text(encoding="utf-8"))
        print(json.dumps(validate_mbtiles(args.source, metadata["boundsE7"]), sort_keys=True))
