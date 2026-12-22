export default {
  async fetch(req, env) {
    if (new URL(req.url).pathname !== '/sync' || req.method !== 'POST') return new Response('', {status:404});
    const header = req.headers.get('authorization') || '';
    if (!header.startsWith('Bearer ') || header.length > 4096) return new Response('', {status:401});
    const check = await fetch('https://argon.globed.dev/v2/token/validate', {
      method:'POST', headers:{'content-type':'application/json'},
      body:JSON.stringify({token:header.slice(7)}), redirect:'error'
    });
    if (!check.ok) return new Response('', {status:503});
    const identity = await check.json();
    const id = identity.account_data?.account_id;
    if (identity.valid !== true || !Number.isSafeInteger(id) || id<=0) return new Response('', {status:401});
    const bytes=await req.arrayBuffer();
    if(bytes.byteLength>4*1024*1024) return new Response('', {status:413});
    let data;
    try { data=JSON.parse(new TextDecoder().decode(bytes)); } catch {return new Response('',{status:400});}
    if(data?.account!==id || !Array.isArray(data.rows) || data.rows.length>30000 ||
      !Number.isSafeInteger(data.balance) || Math.abs(data.balance)>1000000 ||
      !Number.isSafeInteger(data.day) || Math.abs(data.day-Math.floor(Date.now()/86400000))>2) return new Response('',{status:400});
    const ids=new Set();
    for(const row of data.rows){
      if(!row || !Number.isSafeInteger(row.id) || row.id<1 || row.id>2147483647 || ids.has(row.id) ||
        !Number.isSafeInteger(row.time) || row.time<0 || row.time>Date.now()/1000+86400 ||
        typeof row.name!=='string' || row.name.length>150) return new Response('',{status:400});
      ids.add(row.id);
    }
    const stub=env.ACCOUNTS.get(env.ACCOUNTS.idFromName(String(id)));
    return stub.fetch('https://internal/sync',{method:'POST',body:JSON.stringify(data)});
  }
};
export class Account {
  constructor(ctx){ this.sql=ctx.storage.sql; this.storage=ctx.storage;
    this.sql.exec('CREATE TABLE IF NOT EXISTS snapshot(id INTEGER PRIMARY KEY, payload TEXT NOT NULL)');
  }
  async fetch(req) {
    const incoming=await req.json();
    const best=this.storage.transactionSync(()=>{
      const previous=this.sql.exec('SELECT payload FROM snapshot WHERE id=1').toArray()[0];
      const saved=previous?JSON.parse(previous.payload):null;
      // The first largest snapshot wins ties; repeated and stale uploads cannot inflate the count.
      const winner=!saved || incoming.rows.length>saved.rows.length?incoming:saved;
      if(winner===incoming) this.sql.exec('INSERT OR REPLACE INTO snapshot VALUES(1,?)',JSON.stringify(winner));
      return winner;
    });
    return Response.json(best, {headers:{'cache-control':'no-store'}});
  }
}
