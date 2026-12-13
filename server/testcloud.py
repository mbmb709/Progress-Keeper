"""Integration test against a disposable local volume, including a real restart."""
from urllib.request import urlopen
from urllib.error import HTTPError
import os,secrets,subprocess,tempfile,time
from pathlib import Path
root=Path(__file__).parent
key=secrets.token_hex(18)
tokens=[secrets.token_hex(16) for _ in range(5)]
names=['Alice','Bob','BOB','Carol','Max']
def req(path,body):
    try:
        with urlopen(f'http://127.0.0.1:8957/{key}/{path}',body.encode(),timeout=20) as res:return res.read().decode()
    except HTTPError as e:return e.read().decode()
def account(i):
    return req('directory',tokens[i]+' '+names[i])
def send(id,i,rev=0,edit='',cmd='sync',arg='-',x=105,y=207,nonce=None):
    return req('v6',f'{id} {rev} {tokens[i]} {names[i]} {cmd} {arg} 1 2 54657374 - 9 0 {nonce or secrets.token_hex(8)} {x} {y}\n'+edit)
def start(folder):
    proc=subprocess.Popen([os.getenv('BUN','bun'),str(root/'duo.js')],env=dict(os.environ,PORT='8957',DUO_KEY=key,RAILWAY_VOLUME_MOUNT_PATH=folder))
    time.sleep(.5)
    assert proc.poll() is None
    return proc
def end(proc):
    proc.kill();proc.wait()
with tempfile.TemporaryDirectory() as folder:
    p=start(folder)
    try:
        assert account(0)=='Alice\n'
        assert account(1)=='Bob\n'
        assert account(2).startswith('BOB_')
        assert account(3)=='Carol\n'
        objects=''.join(f'+1,1,2,{i},3,98\n' for i in range(100000))
        h=send('HOST',0,edit=objects)
        id=h.split()[0]
        assert h.split()[1]=='100000',h[:50]
        assert send(id,0,100000,cmd='addEditor',arg='bOB').split()[14]=='ADDED'
        assert send(id,0,100000,cmd='addViewer',arg='Carol').split()[14]=='ADDED'
        assert 'Editor' in account(1) and id not in account(2)
        assert send(id,1,x=-900,y=410).endswith(objects)
        assert 'Bob Editor 1 -900 410 1 2' in send(id,0,100000)
        assert send(id,3,100000,'+1,2\n')=='READONLY'
        assert send(id,1,100000,'+1,2\n')=='LIMIT'
        assert send(id,1,100000,'-1,1,2,0,3,98\n+1,8\n').split()[1]=='100002'
    finally:end(p)
    p=start(folder)
    try:
        assert id in account(0) and id in account(1)
        body=send(id,1)
        assert body.endswith('+1,8\n') and body.count('\n+')==100000
        assert 'Alice Host 1' not in body
        assert send(id,0,100002,cmd='stop')=='STOP'
        assert id not in account(1) and id in account(0)
        assert send(id,1)=='KICKED'
        assert send(id,0).count('\n+')==100000
        print('PASS 100k, roles, offline invite, unique nick, camera, selection, restart, owner archive')
    finally:end(p)
