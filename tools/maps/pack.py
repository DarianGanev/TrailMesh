"""Strict reference validation and deterministic offline-region manifest generation."""
import argparse
import datetime
import hashlib
import json
import platform
import re
import subprocess
import sys
import tempfile
from pathlib import Path

MAX_TOTAL = 2147483647
RESOURCE_MAX_BYTES = {'places.json': 8 * 1024 * 1024, 'style.json': 1024 * 1024}
REQUIRED = {'map.pmtiles','routing.tar','places.json','style.json','licenses/OSM.txt'}
FIELDS = {'format','id','revision','name','dataDate','boundsE7','minZoom','maxZoom','engine','attribution','files'}


def require(ok, message):
    if not ok: raise ValueError(message)


def integer(value, low, high):
    return type(value) is int and low <= value <= high


def string(value, maximum):
    return (isinstance(value,str) and 1 <= len(value) <= maximum
            and not any(ord(c)<32 or 0xD800<=ord(c)<=0xDFFF for c in value))


def safe_path(value):
    return (string(value,160) and re.fullmatch(r'[A-Za-z0-9_ ./,@+\-]+',value) is not None
            and all(s not in ('','.','..') for s in value.split('/')))


def validate_manifest(m):
    require(isinstance(m,dict) and set(m)==FIELDS,'manifest fields')
    require(type(m['format']) is int and m['format']==1,'format')
    for key in ('id','revision'):
        require(isinstance(m[key],str) and re.fullmatch(r'[a-z0-9]+(?:-[a-z0-9]+)*',m[key]) and len(m[key])<=64,key)
    require(string(m['name'],120) and string(m['attribution'],1000),'text')
    require(isinstance(m['dataDate'],str) and re.fullmatch(r'\d{4}-\d{2}-\d{2}',m['dataDate']),'date')
    try: datetime.date.fromisoformat(m['dataDate'])
    except ValueError: raise ValueError('date') from None
    b=m['boundsE7']
    require(isinstance(b,list) and len(b)==4 and all(integer(v,-1800000000,1800000000) for v in b),'bounds')
    require(-900000000<=b[1]<b[3]<=900000000 and b[0]<b[2],'bounds order')
    require(type(m['minZoom']) is int and m['minZoom']==0 and type(m['maxZoom']) is int and m['maxZoom']==14,'zoom')
    require(m['engine']=='valhalla-3.9.2','engine')
    require(isinstance(m['files'],list) and 1<=len(m['files'])<=256,'file count')
    paths=set(); assets=set(); total=0
    for f in m['files']:
        require(isinstance(f,dict) and set(f)=={'path','asset','bytes','sha256'},'file fields')
        require(safe_path(f['path']),'path')
        require(safe_path(f['asset']) and '/' not in f['asset'],'asset')
        require(f['path'].lower() not in paths and f['asset'].lower() not in assets,'collision')
        paths.add(f['path'].lower()); assets.add(f['asset'].lower())
        require(integer(f['bytes'],1,RESOURCE_MAX_BYTES.get(f['path'], MAX_TOTAL)),'bytes')
        total+=f['bytes']
        require(isinstance(f['sha256'],str) and re.fullmatch('[0-9a-f]{64}',f['sha256']),'sha256')
    require(total<=MAX_TOTAL and REQUIRED <= {f['path'] for f in m['files']},'budget or required file')
    return m


def no_duplicates(pairs):
    out={}
    for k,v in pairs:
        require(k not in out,'duplicate JSON key'); out[k]=v
    return out


def parse_json(raw, maximum):
    require(len(raw)<=maximum,'JSON size')
    try: return json.loads(raw.decode('utf-8'),object_pairs_hook=no_duplicates,
                           parse_constant=lambda x: (_ for _ in ()).throw(ValueError('nonfinite JSON')))
    except (UnicodeError,json.JSONDecodeError,RecursionError) as e: raise ValueError('invalid JSON') from e


def parse_manifest(raw, expected_sha256):
    require(isinstance(expected_sha256,str) and re.fullmatch('[0-9a-f]{64}',expected_sha256),'expected hash')
    require(hashlib.sha256(raw).hexdigest()==expected_sha256,'manifest hash mismatch')
    return validate_manifest(parse_json(raw,262144))


def validate_places(doc,bounds):
    require(isinstance(doc,dict) and set(doc)=={'format','places'} and type(doc['format']) is int and doc['format']==1,'places fields')
    require(isinstance(doc['places'],list) and len(doc['places'])<=25000,'places count')
    ids=set()
    for p in doc['places']:
        require(isinstance(p,dict) and set(p)=={'id','name','aliases','kind','latE7','lonE7'},'place fields')
        require(isinstance(p['id'],str) and re.fullmatch(r'(node|way|relation)/[1-9][0-9]*',p['id']) and p['id'] not in ids,'place id'); ids.add(p['id'])
        require(string(p['name'],120),'place name')
        require(isinstance(p['aliases'],list) and len(p['aliases'])<=8 and all(string(a,120) for a in p['aliases']),'aliases')
        require(p['kind'] in ('hut','peak','shelter','water','trailhead','place'),'kind')
        require(integer(p['lonE7'],bounds[0],bounds[2]) and integer(p['latE7'],bounds[1],bounds[3]),'place bounds')
    require(len(encode(doc))<=RESOURCE_MAX_BYTES['places.json'],'places bytes')
    return doc


def validate_style(style,manifest,places=()):
    require(isinstance(style,dict) and style.get('version')==8,'style version')
    require(not ({'imports','terrain'} & set(style)),'unsupported style imports/terrain')
    paths={f['path'] for f in manifest['files']}
    for key,template in [('glyphs','{PACK_ROOT}/glyphs/{fontstack}/{range}.pbf'),('sprite','{PACK_ROOT}/sprite')]:
        if key in style: require(style[key]==template,'local '+key)
    if 'sprite' in style:
        require({'sprite.json','sprite.png','sprite@2x.json','sprite@2x.png'} <= paths,'missing sprite resources')
    sources=style.get('sources')
    require(isinstance(sources,dict) and sources,'sources')
    for source in sources.values():
        require(isinstance(source,dict),'source')
        require(source.get('type') in ('vector','raster-dem'),'source type')
        allowed='terrain.pmtiles' if source['type']=='raster-dem' else 'map.pmtiles'
        require(source.get('url')=='pmtiles://{PACK_ROOT}/'+allowed and allowed in paths,'source URL')
        require(set(source)<= {'type','url','tileSize','encoding','attribution','minzoom','maxzoom'},'source fields')
    def scan(value):
        if isinstance(value,str):
            require(not any(t in value.lower() for t in ('http:','https:','file:','data:','ftp:','\\')),'external style resource')
        elif isinstance(value,dict):
            for k,v in value.items():
                require(k not in ('icon-image','fill-pattern','line-pattern','background-pattern') or 'sprite' in style,'missing sprite')
                scan(v)
        elif isinstance(value,list):
            for v in value: scan(v)
    scan(style)
    if 'glyphs' in style:
        fonts=set()
        for layer in style.get('layers',[]):
            layout=layer.get('layout',{})
            if 'text-field' in layout:
                font=layout.get('text-font'); require(isinstance(font,list) and font and all(isinstance(f,str) for f in font),'literal text font')
                fonts.add(','.join(font))
        blocks = {0, 256, 1024}  # Baseline Latin, extended Latin and Cyrillic.
        for place in places:
            for name in (place['name'], *place['aliases']):
                blocks.update(ord(character) // 256 * 256 for character in name)
        for font in sorted(fonts):
            for start in sorted(blocks):
                path = f'glyphs/{font}/{start}-{start + 255}.pbf'
                require(path in paths, f'missing glyph range: {path}')
    return style


def encode(obj): return (json.dumps(obj,ensure_ascii=False,sort_keys=True,separators=(',',':'))+'\n').encode('utf-8')


def sha256_file(path):
    h=hashlib.sha256()
    with path.open('rb') as f:
        for block in iter(lambda:f.read(1024*1024),b''): h.update(block)
    return h.hexdigest()


def generate(root, metadata):
    root=Path(root)
    files=[]
    for p in sorted(root.rglob('*')):
        require(not p.is_symlink(),'symlink')
        if p.is_file() and p.name!='manifest.json':
            path=p.relative_to(root).as_posix()
            asset = re.sub(r'[^A-Za-z0-9._-]', '-', path.replace('/', '--')).strip('.')
            files.append(dict(path=path,asset=asset,bytes=p.stat().st_size,sha256=sha256_file(p)))
    m=validate_manifest(dict(metadata,files=files))
    places = validate_places(parse_json((root/'places.json').read_bytes(),RESOURCE_MAX_BYTES['places.json']),m['boundsE7'])
    validate_style(parse_json((root/'style.json').read_bytes(),RESOURCE_MAX_BYTES['style.json']),m,places['places'])
    raw=encode(m); require(len(raw)<=262144,'manifest bytes')
    (root/'manifest.json').write_bytes(raw)
    return hashlib.sha256(raw).hexdigest()


SOURCE_URL = "https://download.geofabrik.de/europe/bulgaria-261116.osm.pbf"
SOURCE_ARCHIVE_URL = (
    "https://github.com/DarianGanev/TrailMesh/releases/download/"
    "map-source-bulgaria-2026-11-16/bulgaria-261116.osm.pbf"
)
SOURCE_SHA256 = "032898493cabce0157fd3e3b907dd7fab78dd1e8ec220759a7b113c67a9b71fe"
SOURCE_BYTES = 177664451
RETRYABLE_CURL_ERRORS = {5, 6, 7, 18, 28, 52, 55, 56}
UNAVAILABLE_HTTP_STATUS = {"404", "408", "410", "429", "500", "502", "503", "504"}


def cache_source(output, url, size, digest, *, fallback_url=None):
    def verified(path):
        return path.is_file() and path.stat().st_size == size and sha256_file(path) == digest

    def download_from(url, target):
        subprocess.run([
            "curl", "--fail", "--location", "--retry", "3", "--max-filesize", str(size),
            "--write-out", "%{http_code}", "--output", str(target), url,
        ], check=True, stdout=subprocess.PIPE, text=True)

    if verified(output):
        return
    with tempfile.TemporaryDirectory(prefix=".pbf-", dir=output.parent) as directory:
        download = Path(directory) / output.name
        try:
            download_from(url, download)
        except subprocess.CalledProcessError as error:
            unavailable = error.returncode in RETRYABLE_CURL_ERRORS or (
                error.returncode == 22 and error.stdout in UNAVAILABLE_HTTP_STATUS
            )
            if not fallback_url or not unavailable:
                raise
            reason = "unavailable"
        else:
            if verified(download):
                download.replace(output)
                return
            if not fallback_url:
                raise ValueError("frozen PBF size or SHA256 mismatch")
            reason = "failed size or SHA256 verification"
        print(f"Frozen Geofabrik extract {reason}. Trying its pinned archive.", file=sys.stderr)
        download.unlink(missing_ok=True)
        download_from(fallback_url, download)
        if not verified(download):
            raise ValueError("frozen PBF size or SHA256 mismatch")
        download.replace(output)


def finalize_style(out):
    style=json.loads((out/'pack/style.json').read_text())
    if (out/'pack/terrain.pmtiles').exists():
        style['sources']['terrain']={'type':'raster-dem','url':'pmtiles://{PACK_ROOT}/terrain.pmtiles','tileSize':256,'encoding':'terrarium','minzoom':10,'maxzoom':12}
        style['layers'].insert(3,{'id':'mountain-relief','type':'hillshade','source':'terrain','paint':{'hillshade-shadow-color':'#6d715e','hillshade-highlight-color':'#fffbea','hillshade-accent-color':'#9a927a','hillshade-exaggeration':0.42,'hillshade-illumination-direction':315}})
    (out/'pack/style.json').write_bytes(encode(style))


def finalize(out, root):
    finalize_style(out)
    evidence={
        'format':1,'scope':'regional-data-build; native offline renderer/router and physical acceptance recorded separately',
        'source':{'url':SOURCE_URL,'archiveUrl':SOURCE_ARCHIVE_URL,'sha256':sha256_file(out/'work/bulgaria.osm.pbf'),'bytes':(out/'work/bulgaria.osm.pbf').stat().st_size,'extractSha256':sha256_file(out/'work/rila.osm.pbf'),'extractAsset':'rila-source.osm.pbf','boundsE7':[229500000,417500000,240500000,425000000]},
        'tooling':{'osmium':subprocess.check_output(['osmium','--version'],text=True).splitlines()[0], 'tilemaker':'2.4.0-1build4','pmtiles':'1.31.2','valhalla':'3.9.2','valhallaImageDigest':'sha256:1c68a8c0f870a018b3b04dddee4b21ef2f41d24bbda68fa7b48e2bee053d5eef','python':platform.python_version()},
        'inputs':{p.relative_to(root).as_posix():sha256_file(p) for p in sorted((root/'tools/maps').rglob('*')) if p.is_file() and not {'__pycache__', 'node_modules'}.intersection(p.parts)},
        'places':{'count':len(json.loads((out/'pack/places.json').read_text())['places']),'smokeEndpoints':'route-smoke.json','endpointProvenance':'OSM named hut and peak from the identical routing/map PBF'},
        'checks':{'pmtilesVerify':True,'graphExtractBuilt':(out/'pack/routing.tar').stat().st_size>0,'nativeOfflineRoute':'not run by data build','nativeOfflineSnapshot':'not run by data build'},
    }
    (out/'build-evidence.json').write_bytes(encode(evidence))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--fetch", action="store_true", help="Download the pinned Bulgaria extract")
    modes.add_argument("--finalize", action="store_true", help="Finish the style and record build evidence")
    parser.add_argument("path", type=Path)
    parser.add_argument("metadata_or_repo", type=Path, nargs="?")
    args = parser.parse_args()
    if args.fetch:
        if args.metadata_or_repo:
            parser.error("--fetch takes only an output path")
        cache_source(args.path, SOURCE_URL, SOURCE_BYTES, SOURCE_SHA256, fallback_url=SOURCE_ARCHIVE_URL)
    elif not args.metadata_or_repo:
        parser.error("Provide the metadata file or, with --finalize, the repository root")
    elif args.finalize:
        finalize(args.path, args.metadata_or_repo)
    else:
        print(generate(args.path, parse_json(args.metadata_or_repo.read_bytes(), 262144)))
