from urllib.request import urlopen
from urllib.error import HTTPError
def call(data):
    with urlopen('http://127.0.0.1:8787/sync',data.encode(),timeout=30) as r:
        return r.read().decode()
a='+1,1,2,15,3,15\n'
b='+1,8,2,45,3,15\n'
c=call('HOST 0\n'+a).split()[0]
assert call(c+' 0\n')==c+' 1\n'+a
assert call(c+' 1\n'+b)==c+' 2\n'
assert call(c+' 1\n-'+a[1:])==c+' 3\n'+b
assert call(c+' 2\n')==c+' 3\n-'+a[1:]
assert call(c+' 0\n')==c+' 3\n'+b
for x in ['UNKNOWN 0\n',c+' 4\n',c+' 3\n+1,1;bad',c+' 3\n'+a*100000]:
    try: call(x)
    except HTTPError as err: assert err.code==400
    else: raise AssertionError()
print('PASS: host, join, concurrent add/delete, replay, invalid room/version/data, object limit')
level=''.join(f'+1,1,2,{30*(i%1000)},3,{30*(i//1000)},6,90,21,1001,22,1002,57,1.2.3\n' for i in range(100000))
assert len(level)>4000000
room,rev=call('HOST 0\n'+level).split()
assert rev=='100000'
assert call(room+' 0\n')==room+' 100000\n'+level
try: call(room+' 100000\n'+a)
except HTTPError as err: assert err.code==400
else: raise AssertionError('Accepted 100001')
assert call(room+' 100000\n')==room+' 100000\n'
edit='-'+level.splitlines()[0][1:]+'\n'+a
assert call(room+' 100000\n'+edit)==room+' 100002\n'
assert call(room+' 100000\n')==room+' 100002\n'+edit
assert len(call(room+' 0\n').splitlines())==100001
print('PASS: 100000 unique objects, join, overflow rollback, edit at capacity, rejoin',len(level),'bytes')
