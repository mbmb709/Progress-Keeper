"""Private LAN relay. Python 3.9+, no dependencies."""
from collections import Counter
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
import os, re, secrets, threading, time

rooms={}
lock=threading.Lock()
def sync(payload):
    header,*moves=payload.splitlines()
    room,version=header.split()
    v=int(version)
    if any(not re.fullmatch(r'[+-]1,[1-9][0-9]{0,5}(?:,[!-:<-~]+)?',m) or len(m)>16384 for m in moves):
        raise ValueError()
    now=time.monotonic()
    with lock:
        for key in list(rooms):
            if now-rooms[key][0]>1800: del rooms[key]
        if room=='HOST':
            if len(rooms)>=32 or v: raise ValueError()
            room=secrets.token_hex(5).upper()
            while room in rooms: room=secrets.token_hex(5).upper()
            log,objects,size=[],Counter(),0
        else:
            _,log,objects,size=rooms[room.upper()]
            room=room.upper()
        if not 0<=v<=len(log): raise ValueError()
        # Send only changes not already seen by this client. Collapse inverse pairs.
        delta=Counter()
        for m in log[v:]: delta[m[1:]]+=1 if m[0]=='+' else -1
        updated=objects.copy()
        accepted=[]
        for m in moves:
            s=m[1:]
            if m[0]=='-' and not updated[s]: continue
            updated[s]+=1 if m[0]=='+' else -1
            if not updated[s]: del updated[s]
            accepted.append(m)
            size+=len(m)+1
        if sum(updated.values())>2000 or size>4000000 or len(log)+len(accepted)>60000:
            raise ValueError()
        log.extend(accepted)
        rooms[room]=(now,log,updated,size)
        return f'{room} {len(log)}\n'+''.join((('+' if n>0 else '-')+s+'\n')*abs(n) for s,n in delta.items())

class Handler(BaseHTTPRequestHandler):
    timeout=6
    def log_message(self,*args): pass
    def do_POST(self):
        try:
            n=int(self.headers.get('Content-Length','0'))
            if self.path!='/sync' or not 1<=n<=4000000 or self.headers.get('Origin'): raise ValueError()
            result=sync(self.rfile.read(n).decode('ascii')).encode()
        except (ValueError,KeyError,OSError):
            self.send_error(400);return
        self.send_response(200)
        self.send_header('Content-Type','text/plain')
        self.send_header('Content-Length',str(len(result)))
        self.end_headers()
        self.wfile.write(result)
if __name__=='__main__':
    port=int(os.getenv('PORT','8787'))
    print('Duo Editor - port',port,flush=True)
    ThreadingHTTPServer((os.getenv('BIND','127.0.0.1'),port),Handler).serve_forever()
