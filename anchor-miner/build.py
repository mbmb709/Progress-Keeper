import base64, concurrent.futures, hashlib, json, os, pathlib, subprocess, urllib.request, zipfile

ROOT=pathlib.Path(__file__).resolve().parent
TMP=ROOT/'build'; TMP.mkdir(exist_ok=True)
def get_json(url):
    with urllib.request.urlopen(url,timeout=60) as response: return json.load(response)
def fetch(desc, dest):
    if not dest.exists() or (desc.get('sha1') and hashlib.sha1(dest.read_bytes()).hexdigest()!=desc['sha1']):
        dest.parent.mkdir(parents=True,exist_ok=True)
        with urllib.request.urlopen(desc['url'],timeout=90) as r: data=r.read()
        if desc.get('sha1') and hashlib.sha1(data).hexdigest()!=desc['sha1']: raise RuntimeError(f'Checksum failed: {dest}')
        dest.write_bytes(data)
    return dest
manifest=get_json('https://piston-meta.mojang.com/mc/game/version_manifest_v2.json')
version=next(v for v in manifest['versions'] if v['id']=='26.4.1')
data=get_json(version['url'])
jobs=[(data['downloads']['client'],TMP/'client.jar')]
for lib in data['libraries']:
    d=lib.get('downloads',{}).get('artifact')
    if d: jobs.append((d,TMP/'libraries'/d['path']))
with concurrent.futures.ThreadPoolExecutor(max_workers=10) as pool:
    libraries=list(pool.map(lambda job:fetch(*job),jobs))
maven='https://maven.fabricmc.net/'
loader='net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar'
libraries.append(fetch({'url':maven+loader},TMP/'fabric-loader.jar'))
base=TMP/'base.jar';base.write_bytes(base64.b64decode((ROOT/'base.jar.b64').read_text(encoding='ascii')))
libraries.append(base)
classes=TMP/'classes';classes.mkdir(exist_ok=True)
source=ROOT/'src'
inputs=sorted(source.rglob('*.java'))
subprocess.run(['javac','--release','25','-proc:none','-encoding','UTF-8','-sourcepath','','-classpath',os.pathsep.join(map(str,libraries)),'-d',str(classes),*map(str,inputs)],check=True)
dest=ROOT/'dist'/'DonutTools-AnchorMiner-1.9.10-Fabric-26.4.1.jar';dest.parent.mkdir(exist_ok=True)
replaced={f.relative_to(classes).as_posix():f for f in classes.rglob('*.class')}
with zipfile.ZipFile(base) as old, zipfile.ZipFile(dest,'w',zipfile.ZIP_DEFLATED) as out:
    for entry in old.infolist():
        name=entry.filename;contents=old.read(entry)
        if name in replaced: continue
        if name=='fabric.mod.json':
            mod=json.loads(contents);mod['version']='1.9.10+mc26.4.1';mod['description']='Unified nine-tool menu with Respawn Anchor Miner, direct slope navigation and normal attack controls';contents=json.dumps(mod,indent=2).encode()
        out.writestr(entry,contents)
    for name,f in replaced.items():out.write(f,name)
with zipfile.ZipFile(dest) as z, zipfile.ZipFile(base) as old:
    assert z.testzip() is None
    names=z.namelist();assert len(names)==len(set(names))
    assert 'ro/totemflip/RespawnAnchorMiner.class' in names
    assert b'Respawn Anchor Miner' in z.read('ro/totemflip/DonutTools$ToolsScreen.class')
    assert all(z.read(n)==old.read(n) for n in old.namelist() if n not in replaced and n!='fabric.mod.json')
    assert json.loads(z.read('fabric.mod.json'))['version']=='1.9.10+mc26.4.1'
print(dest, 'size',dest.stat().st_size,'sha256',hashlib.sha256(dest.read_bytes()).hexdigest())
