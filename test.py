from urllib.request import urlopen
from urllib.error import HTTPError
def call(data):
    with urlopen('http://127.0.0.1:8787/sync',data.encode(),timeout=3) as r:
        return r.read().decode()
a='+1,1,2,15,3,15\n'
b='+1,8,2,45,3,15\n'
c=call('HOST 0\n'+a).split()[0]
assert call(c+' 0\n')==c+' 1\n'+a
assert call(c+' 1\n'+b)==c+' 2\n'
assert call(c+' 1\n-'+a[1:])==c+' 3\n'+b
assert call(c+' 2\n')==c+' 3\n-'+a[1:]
assert call(c+' 0\n')==c+' 3\n'+b
for x in ['UNKNOWN 0\n',c+' 4\n',c+' 3\n+1,1;bad',c+' 3\n'+a*2000]:
    try: call(x)
    except HTTPError as err: assert err.code==400
    else: raise AssertionError()
print('PASS: host, join, concurrent add/delete, replay, invalid room/version/data, object limit')
