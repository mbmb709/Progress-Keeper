import base64, concurrent.futures, hashlib, json, os, pathlib, struct, subprocess, urllib.request, zipfile

ROOT=pathlib.Path(__file__).resolve().parent
TMP=ROOT/'build'; TMP.mkdir(exist_ok=True)
def get_json(url):
    with urllib.request.urlopen(url,timeout=60) as response: return json.load(response)
def fetch(desc, dest):
    if not dest.exists() or hashlib.sha1(dest.read_bytes()).hexdigest()!=desc.get('sha1'):
        dest.parent.mkdir(parents=True,exist_ok=True)
        with urllib.request.urlopen(desc['url'],timeout=90) as r: data=r.read()
        if desc.get('sha1') and hashlib.sha1(data).hexdigest()!=desc['sha1']: raise RuntimeError(f'Checksum failed: {dest}')
        dest.write_bytes(data)
    return dest

manifest=get_json('https://piston-meta.mojang.com/mc/game/version_manifest_v2.json')
version=next(v for v in manifest['versions'] if v['id']=='26.2')
data=get_json(version['url'])
jobs=[(data['downloads']['client'],TMP/'client.jar')]
for lib in data['libraries']:
    d=lib.get('downloads',{}).get('artifact')
    if d: jobs.append((d,TMP/'libraries'/d['path']))
with concurrent.futures.ThreadPoolExecutor(max_workers=10) as pool:
    libraries=list(pool.map(lambda job:fetch(*job),jobs))
# The HUD renders via the Fabric API already installed by the user. Get compile-only
# dependencies from Fabric's official Maven repository; do not bundle them in the mod.
maven='https://maven.fabricmc.net/'
loader='net/fabricmc/fabric-loader/0.19.3/fabric-loader-0.19.3.jar'
api='net/fabricmc/fabric-api/fabric-api/0.161.2+26.2/fabric-api-0.161.2+26.2.jar'
libraries.append(fetch({'url':maven+loader},TMP/'fabric-loader.jar'))
fabric_api=fetch({'url':maven+api},TMP/'fabric-api.jar')
with zipfile.ZipFile(fabric_api) as api_zip:
    for member in api_zip.namelist():
        if member.startswith('META-INF/jars/') and member.endswith('.jar'):
            path=TMP/'fabric-api-libraries'/pathlib.Path(member).name
            path.parent.mkdir(exist_ok=True);path.write_bytes(api_zip.read(member));libraries.append(path)
classes=TMP/'classes'; classes.mkdir(exist_ok=True)
source=ROOT/'src'/'main'/'java'
inputs=sorted(source.rglob('*.java'))
subprocess.run(['javac','--release','25','-proc:none','-encoding','UTF-8','-classpath',os.pathsep.join(map(str,libraries)),'-d',str(classes),*map(str,inputs)],check=True)

# Relocate only the legacy choice classes, leaving the old trading and finder binaries untouched.
def relocate(data):
    assert data[:4]==b'\xca\xfe\xba\xbe'
    count=int.from_bytes(data[8:10],'big');p=10;out=bytearray(data[:10]);i=1
    while i<count:
        tag=data[p];p+=1;out.append(tag)
        if tag==1:
            length=int.from_bytes(data[p:p+2],'big');p+=2
            value=data[p:p+length].replace(b'ro/totemflip/ChoiceUI',b'ro/totemflip/LegacyChoiceUI');p+=length
            out.extend(struct.pack('>H',len(value)));out.extend(value)
        else:
            sizes={3:4,4:4,5:8,6:8,7:2,8:2,9:4,10:4,11:4,12:4,15:3,16:2,17:4,18:4,19:2,20:2}
            length=sizes[tag];out.extend(data[p:p+length]);p+=length
            if tag in (5,6):i+=1
        i+=1
    out.extend(data[p:]);return bytes(out)

dest=ROOT/'dist'/'NetheriteFlip-ValuableFinder-26.2-ENEMY-HEALTH.jar';dest.parent.mkdir(exist_ok=True)
base=TMP/'base.jar';base.write_bytes(base64.b64decode((ROOT/'base.jar.b64').read_text(encoding='ascii')))
with zipfile.ZipFile(base) as old, zipfile.ZipFile(dest,'w',zipfile.ZIP_DEFLATED) as out:
    original=set(old.namelist()); assert 'ro/totemflip/ChoiceUI.class' in original
    for entry in old.infolist():
        name=entry.filename;contents=old.read(entry)
        if name=='ro/totemflip/ChoiceUI$ModeScreen.class':
            # The old two-choice renderer is replaced with the compiled unified alias.
            continue
        if name.startswith('ro/totemflip/ChoiceUI') and name.endswith('.class'):
            out.writestr(name.replace('ChoiceUI','LegacyChoiceUI'),relocate(contents));continue
        if name=='fabric.mod.json':
            mod=json.loads(contents);mod['version']='1.9.2+26.2-enemy-health';mod['name']='Netherite Flip + Valuable Finder + Donut Tools';mod['description']='Unified eight-tool menu, including an enemy health HUD using client-synced entity data.';mod['entrypoints']['client'].append('ro.totemflip.EnemyHealthHud');mod['depends']['fabric-api']='>=0.161.2';contents=json.dumps(mod,indent=2).encode()
        out.writestr(entry,contents)
    for f in classes.rglob('*.class'):out.write(f,f.relative_to(classes).as_posix())
    for f in inputs:out.write(f,'source/'+f.relative_to(source).as_posix())
    out.writestr('README_TOOLS.txt','TAB and Backspace open the same eight-tool menu. Enemy Health is enabled by default and shows a HUD with the targeted living entity name and client-reported HP/max HP, plus absorption if available. A server may hide or spoof health values. The trading and Finder implementation is preserved. Pearl preview is approximate. Armor threshold defaults to 20%. Crafting prices are from recent visible market pages only. Farm Designer is an offline rule-based planner. Redstone debugger reports visible properties. Check server rules. Java 25, Minecraft 26.2, Fabric API 0.161.2 or newer.\n')
with zipfile.ZipFile(dest) as z, zipfile.ZipFile(base) as old:
    assert z.testzip() is None
    names=z.namelist();assert len(names)==len(set(names)), 'duplicate jar entries'
    required=['ro/totemflip/ChoiceUI.class','ro/totemflip/LegacyChoiceUI.class','ro/totemflip/LegacyChoiceUI$ModeScreen.class','ro/totemflip/ChoiceUI$ModeScreen.class','ro/totemflip/DonutTools.class','ro/totemflip/DonutTools$ToolsScreen.class','ro/totemflip/EnemyHealthHud.class']
    assert all(n in names for n in required)
    assert 'ro.totemflip.EnemyHealthHud' in json.loads(z.read('fabric.mod.json'))['entrypoints']['client']
    assert b'Enemy Health' in z.read('ro/totemflip/DonutTools$ToolsScreen.class')
    assert z.read('ro/totemflip/TotemFlipMod.class')==old.read('ro/totemflip/TotemFlipMod.class')
    assert z.read('ro/alexandru/spawnerfinder/SpawnerFinderClient.class')==old.read('ro/alexandru/spawnerfinder/SpawnerFinderClient.class')
    for n in ('ro/totemflip/LegacyChoiceUI$ModeScreen.class','ro/totemflip/ChoiceUI$ModeScreen.class'):
        assert b'ro/totemflip/DonutTools$ToolsScreen' in z.read(n),'old selector renderer must be replaced'
    for n in required: assert z.read(n)[:4]==b'\xca\xfe\xba\xbe'
print(dest, 'size',dest.stat().st_size,'sha256',hashlib.sha256(dest.read_bytes()).hexdigest())

