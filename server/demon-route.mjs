const demonDb=new Database((Bun.env.RAILWAY_VOLUME_MOUNT_PATH||'/data')+'/demon-debt.sqlite',{create:true});
demonDb.exec("CREATE TABLE IF NOT EXISTS snapshots(account INTEGER PRIMARY KEY,n INTEGER NOT NULL,payload TEXT NOT NULL)");
const selectDemon=demonDb.query("SELECT n,payload FROM snapshots WHERE account=?");
const storeDemon=demonDb.query("INSERT OR REPLACE INTO snapshots VALUES(?,?,?)");
const chooseDemon=demonDb.transaction(data=>{
 const prev=selectDemon.get(data.account);
 if(prev && prev.n>=data.rows.length) return prev.payload;
 const payload=JSON.stringify(data);
 storeDemon.run(data.account,data.rows.length,payload);
 return payload;
});
async function demonRoute(req){
 const reply=(status,data={})=>Response.json(data,{status,headers:{'cache-control':'no-store'}});
 if(req.method!=='POST')return reply(405);
 const auth=req.headers.get('authorization')||'';
 if(!auth.startsWith('Bearer ')||auth.length>4096)return reply(401);
 let data;
 try{data=await req.json()}catch{return reply(400)}
 if(!data || !Number.isSafeInteger(data.account)||data.account<1||!Number.isSafeInteger(data.balance)||
    Math.abs(data.balance)>1000000||!Number.isSafeInteger(data.day)||Math.abs(data.day-Math.floor(Date.now()/86400000))>2||
    !Array.isArray(data.rows)||data.rows.length>50000)return reply(400);
 const ids=new Set();
 for(const r of data.rows){
   if(!r||!Number.isSafeInteger(r.id)||r.id<=0||r.id>2147483647||ids.has(r.id)||
      !Number.isSafeInteger(r.time)||r.time<0||r.time>Date.now()/1000+86400||typeof r.name!=='string'||r.name.length>150)return reply(400);
   ids.add(r.id);
 }
 try{
   const query=new URLSearchParams({account_id:String(data.account),authtoken:auth.slice(7)});
   const check=await fetch('https://argon.globed.dev/v1/validation/check?'+query,{redirect:'error',signal:AbortSignal.timeout(12000)});
   if(!check.ok)return reply(503);
   if((await check.json()).valid!==true)return reply(401);
   return new Response(chooseDemon(data),{headers:{'content-type':'application/json','cache-control':'no-store'}});
 }catch{return reply(503)}
}
