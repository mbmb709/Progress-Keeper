import json
import os
import sqlite3
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlencode
from urllib.request import urlopen

DATABASE = os.path.join(os.environ.get("DATA_DIR", "/data"), "history.sqlite")

def validate(data):
    rows = data["rows"]
    if not (type(data["account"]) is int and data["account"] > 0 and
            type(data["balance"]) is int and abs(data["balance"]) <= 1000000 and
            type(data["day"]) is int and abs(data["day"]-time.time()//86400)<=2 and
            isinstance(rows, list) and len(rows)<=50000):
        return False
    ids=set()
    for row in rows:
        if not (type(row["id"]) is int and 0<row["id"]<2**31 and row["id"] not in ids and
                type(row["time"]) is int and 0<=row["time"]<=time.time()+86400 and
                isinstance(row["name"],str) and len(row["name"])<=150):
            return False
        ids.add(row["id"])
    return True

def choose(data):
    con=sqlite3.connect(DATABASE,timeout=10)
    try:
        with con:
            con.execute("BEGIN IMMEDIATE")
            con.execute("CREATE TABLE IF NOT EXISTS snapshots(account INTEGER PRIMARY KEY, count INTEGER, payload TEXT)")
            row=con.execute("SELECT count,payload FROM snapshots WHERE account=?",(data["account"],)).fetchone()
            if row and row[0]>=len(data["rows"]):
                return json.loads(row[1])
            con.execute("INSERT OR REPLACE INTO snapshots VALUES(?,?,?)",
                        (data["account"],len(data["rows"]),json.dumps(data,separators=(",",":"))))
        return data
    finally:
        con.close()

class Handler(BaseHTTPRequestHandler):
    def reply(self,status,data):
        body=json.dumps(data,separators=(",",":")).encode()
        self.send_response(status)
        self.send_header("Content-Type","application/json")
        self.send_header("Content-Length",str(len(body)))
        self.send_header("Cache-Control","no-store")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        self.reply(200 if self.path=="/health" else 404,{"service":"Demon Debt"})

    def do_POST(self):
        if self.path!="/sync": return self.reply(404,{})
        header=self.headers.get("Authorization","")
        if not header.startswith("Bearer ") or len(header)>4096: return self.reply(401,{})
        try:
            size=int(self.headers.get("Content-Length",0))
            if not 0<size<=8*1024*1024: return self.reply(413,{})
            data=json.loads(self.rfile.read(size))
            if not validate(data): return self.reply(400,{})
        except (ValueError, KeyError, TypeError, RecursionError):
            return self.reply(400,{})
        query=urlencode({"account_id":data["account"],"authtoken":header[7:]})
        try:
            with urlopen("https://argon.globed.dev/v1/validation/check?"+query,timeout=12) as result:
                valid=json.load(result).get("valid") is True
        except Exception:
            return self.reply(503,{})
        if not valid: return self.reply(401,{})
        self.reply(200,choose(data))

if __name__=="__main__":
    os.makedirs(os.path.dirname(DATABASE),exist_ok=True)
    ThreadingHTTPServer(("0.0.0.0",int(os.environ.get("PORT","8080"))),Handler).serve_forever()
