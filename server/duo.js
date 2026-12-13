const legacy=new Map()
function sync(body,rooms=legacy){
 const lines=body.split('\n')
 const header=lines.shift().match(/^(HOST|[0-9a-f]{10}) (\d+)$/i)
 if(!header)throw Error()
 if(lines.at(-1)==='')lines.pop()
 if(lines.length>200000)throw Error()
 let id=header[1].toUpperCase(), v=Number(header[2]),now=Date.now()
 for(const [k,r] of rooms)if(now-r.t>1800000)rooms.delete(k)
 let room=rooms.get(id)
 if(id==='HOST'){
   if(rooms.size>=(rooms===legacy?2:4)||v)throw Error()
   do{id=crypto.randomUUID().replaceAll('-','').slice(0,10).toUpperCase()}while(rooms.has(id)||(rooms===cache&&archive.has(id)))
   room={log:[],objects:new Map(),count:0,size:0}
 }
 if(!room||v>room.log.length)throw Error()
 const delta=new Map()
 for(let i=v;i<room.log.length;i++){
   let m=room.log[i],s=m.slice(1)
   delta.set(s,(delta.get(s)||0)+(m[0]=='+'?1:-1))
 }
 if(lines.length){
   let {size,count}=room,objects=new Map(room.objects),accepted=[]
   for(const m of lines){
     if(m.length>16384||!/^[-+]1,[1-9]\d{0,5}(?:,[!-:<-~]+)?$/.test(m))throw Error()
     const s=m.slice(1),n=objects.get(s)||0,d=m[0]=='+'?1:-1
     if(!n&&d<0)continue
     if(n+d)objects.set(s,n+d);else objects.delete(s)
     count+=d;size+=m.length+1;accepted.push(m)
   }
   if(count>100000||size>25165824||room.log.length+accepted.length>350000)throw Error(count>100000?'LIMIT':'HISTORY')
   for(const m of accepted)room.log.push(m)
   Object.assign(room,{size,count,objects})
 }
 room.t=now;rooms.set(id,room)
 let out=id+' '+room.log.length+'\n'
 for(const [s,n] of delta)if(n)out+=((n>0?'+':'-')+s+'\n').repeat(Math.abs(n))
 return out
}

const data=new Map(),lobby=new Map()
function code(){
 let k
 do{k=crypto.randomUUID().replaceAll('-','').slice(0,10).toUpperCase()}
 while(archive.has(k)||[...archive.values()].some(r=>Object.values(r.codes).includes(k))||lobby.has(k)||[...lobby.values()].some(r=>Object.values(r.codes).includes(k)))
 return k
}
function fail(msg){throw Error(msg)}
function duo(raw){
 const cut=raw.indexOf('\n')
 if(cut<0||cut>2048)fail('HEADER')
 const [invite,rev,token,nick,cmd,arg,xx,yy,title,desc,song,track,nonce]=raw.slice(0,cut).split(' ')
 const edits=raw.slice(cut+1)
 if(!/^(HOST|[A-F0-9]{10})$/.test(invite)||!/^\d{1,7}$/.test(rev)||!/^\w{1,20}$/.test(nick)||!/^\w{32}$/.test(token)||!/^\w{16}$/.test(nonce)||!/^\w{1,16}$/.test(cmd))fail('HEADER')
 const now=Date.now()
 for(const [id,r] of lobby)if(now-r.t>1800000){lobby.delete(id);data.delete(id)}
 let host=invite==='HOST',r=lobby.get(invite),role,uid
 if(host){
   if(rev!=='0'||cmd!=='sync')fail('HEADER')
   for(const old of lobby.values())if(old.members.get(token)?.last===nonce){r=old;break}
   if(!r){
     if(lobby.size>=4)fail('FULL')
     r={codes:{Editor:code(),Viewer:code(),Admin:code()},members:new Map(),bans:new Map(),seq:0,hidden:false,locked:false}
     role='Host'
   }
 }else if(!r){
   for(const room of lobby.values())for(const [kind,k] of Object.entries(room.codes))if(k===invite){r=room;role=kind}
 }
 if(!r)fail('ROOM')
 if(r.bans.has(token))fail('BANNED')
 let me=r.members.get(token)
 if(me?.last===nonce)return me.reply
 if(!me){
   if(!role)fail('KICKED')
   if(r.locked)fail('LOCKED')
   if(r.members.size+r.bans.size>=32||r.members.size>=16)fail('FULL')
   if(!host&&(rev!=='0'||edits))fail('HEADER')
   me={id:++r.seq,role}
 }
 const owner=me.role==='Host',admin=owner||me.role==='Admin'
 if(me.role==='Viewer'&&edits)fail('READONLY')
 if((host||cmd==='meta')&&(!/^([0-9a-f]{2}){1,80}$/.test(title)||!/^(-|([0-9a-f]{2}){1,512})$/.test(desc)||!/^\d{1,9}$/.test(song)||!/^\d{1,9}$/.test(track)))fail('META')
 if(cmd==='meta'&&me.role==='Viewer')fail('READONLY')
 if(cmd==='stop'){
   if(!owner)fail('DENIED')
   lobby.delete(r.id);data.delete(r.id);return 'STOP'
 }
 if(['lock','hide','reset'].includes(cmd)&&!owner)fail('DENIED')
 const change=['kick','ban','Editor','Viewer','Admin','unban'].includes(cmd)
 let target
 if(change){
   target=[...(cmd==='unban'?r.bans:r.members)].find(([k,u])=>String(u.id)===arg)
   if(!admin||!target||target[0]===token||target[1].role==='Host'||(!owner&&(target[1].role==='Admin'||cmd==='Admin')))fail('DENIED')
 }
 if(!host&&Number(rev)>data.get(r.id).log.length)fail('REV')
 let result
 try{result=sync((host?'HOST':r.id)+' '+rev+'\n'+edits,data)}
 catch(e){fail(e.message||'OBJECT')}
 const split=result.indexOf('\n'),header=result.slice(0,split)
 if(host){r.id=header.split(' ')[0];lobby.set(r.id,r)}
 if(host||cmd==='meta')Object.assign(r,{title,desc,song,track})
 if(cmd==='hide')r.hidden=!r.hidden
 if(cmd==='lock')r.locked=!r.locked
 if(cmd==='reset')for(const k in r.codes)r.codes[k]=code()
 if(change){
   const [key,u]=target
   if(cmd==='unban')r.bans.delete(key)
   else if(cmd==='kick'||cmd==='ban'){
     r.members.delete(key)
     if(cmd==='ban')r.bans.set(key,{id:u.id,nick:u.nick,role:u.role})
   }else u.role=cmd
 }
 r.t=now
 Object.assign(me,{nick,t:cmd==='leave'?0:now,x:Math.round(Number(xx))||0,y:Math.round(Number(yy))||0,sel:xx!=='-'})
 r.members.set(token,me)
 let users=[]
 for(const u of r.members.values()){
   const live=now-u.t<20000
   if(!live&&!admin)continue
   users.push([u.id,r.hidden&&!admin?'Guest'+u.id:u.nick,u.role,live?1:0,live&&u.sel?u.x:'-',live&&u.sel?u.y:'-'].join(' '))
 }
 if(admin)for(const u of r.bans.values())users.push([u.id,u.nick,'Banned',0,'-','-'].join(' '))
 let reply=[header,me.role,me.id,admin?r.codes.Editor:'-',admin?r.codes.Viewer:'-',owner?r.codes.Admin:'-',+r.locked,+r.hidden,r.title,r.desc,r.song,r.track,users.length].join(' ')+'\n'+users.join('\n')+(users.length?'\n':'')+result.slice(split+1)
 // Keep only small acknowledgements for safe retries; snapshots can be large.
 if(reply.length<65536){me.last=nonce;me.reply=reply}else{me.last='';me.reply=''}
 return reply
}
import {Database} from 'bun:sqlite'
const db=new Database((Bun.env.RAILWAY_VOLUME_MOUNT_PATH||'/data')+'/duo6.sqlite',{create:true})
db.exec(`PRAGMA journal_mode=WAL; PRAGMA synchronous=FULL; PRAGMA max_page_count=97000;
CREATE TABLE IF NOT EXISTS players(identity TEXT PRIMARY KEY, nickname TEXT COLLATE NOCASE UNIQUE);
CREATE TABLE IF NOT EXISTS levels(id TEXT PRIMARY KEY, info TEXT NOT NULL,updated INTEGER);
CREATE TABLE IF NOT EXISTS changes(id TEXT,rev INTEGER,body TEXT,PRIMARY KEY(id,rev));`)
const hash=t=>new Bun.CryptoHasher('sha256').update(t).digest('hex')
const archive=new Map(),cache=new Map()
function loadIndex(){
 archive.clear();cache.clear()
 for(const row of db.query('SELECT info FROM levels ORDER BY updated DESC').all()){
   const r=JSON.parse(row.info)
   r.members=new Map(r.members);r.bans=new Map(r.bans);r.t=0
   archive.set(r.id,r)
 }
}
loadIndex()
function account(t,name){
 if(!/^[a-f0-9]{32}$/.test(t)||!/^\w{1,20}$/.test(name))fail('HEADER')
 const key=hash(t),old=db.query('SELECT nickname FROM players WHERE identity=?').get(key)
 if(old)return [key,old.nickname]
 if(db.query('SELECT COUNT(*) AS n FROM players').get().n>=1000)fail('FULL')
 let next=name
 while(db.query('SELECT identity FROM players WHERE nickname=?').get(next))
   next=name.slice(0,13)+'_'+crypto.randomUUID().slice(0,6)
 db.query('INSERT INTO players VALUES(?,?)').run(key,next)
 return [key,next]
}
function directory(raw){
 const [key,name]=account(...raw.trim().split(' '))
 let reply=name+'\n'
 for(const r of [...archive.values()].sort((a,b)=>b.updated-a.updated)){
   const u=r.members.get(key)
   if(u)reply+=r.id+' '+r.title+' '+u.role+'\n'
 }
 return reply
}
function hydrate(r){
 if(cache.has(r.id))return
 const item={objects:new Map(),log:[],size:0,count:0,t:Date.now()}
 for(const row of db.query('SELECT body FROM changes WHERE id=? ORDER BY rev').all(r.id)){
   for(const line of row.body.split('\n')){
     if(!line)continue
     const key=line.slice(1),d=line[0]=='+'?1:-1,n=(item.objects.get(key)||0)+d
     if(n)item.objects.set(key,n);else item.objects.delete(key)
     item.count+=d;item.size+=line.length+1;item.log.push(line)
   }
 }
 cache.set(r.id,item)
}
const commit=db.transaction((r,from)=>{
 const item=cache.get(r.id)
 const info={...r,members:[...r.members].map(([key,u])=>[key,{id:u.id,nick:u.nick,role:u.role,t:0}]),bans:[...r.bans]}
 db.query('INSERT OR REPLACE INTO levels VALUES(?,?,?)').run(r.id,JSON.stringify(info),r.updated)
 if(item.log.length>from)db.query('INSERT INTO changes VALUES(?,?,?)').run(r.id,from,item.log.slice(from).join('\n'))
})
function persist(r,from){
 r.updated=Date.now()
 try{commit(r,from)}catch(e){loadIndex();fail('STORAGE')}
}
function cloud(raw){
 const cut=raw.indexOf('\n')
 if(cut<0||cut>2048)fail('HEADER')
 const [invite,rev,t,name,cmd,arg,xx,yy,title,desc,song,track,nonce,cx,cy]=raw.slice(0,cut).split(' ')
 const edits=raw.slice(cut+1)
 if(!/^(HOST|[A-F0-9]{10})$/.test(invite)||!/^\d{1,7}$/.test(rev)||!/^\w{16}$/.test(nonce)||!/^\w{1,16}$/.test(cmd)||![xx,yy,cx,cy].every(n=>/^(-|-?\d{1,9})$/.test(n)))fail('HEADER')
 const [token,nick]=account(t,name)
 const now=Date.now()
 for(const [id,item] of cache)if(now-item.t>120000)cache.delete(id)
 let host=invite==='HOST',r=archive.get(invite),role
 if(host){
   if(rev!=='0'||cmd!=='sync')fail('HEADER')
   for(const old of archive.values())if(old.members.get(token)?.last===nonce)return old.members.get(token).reply
   if(archive.size>=100||cache.size>=4)fail('FULL')
   r={codes:{Editor:code(),Viewer:code(),Admin:code()},members:new Map(),bans:new Map(),seq:0,hidden:false,locked:false}
   role='Host'
 }else if(!r){
   for(const room of archive.values())for(const [kind,k] of Object.entries(room.codes))if(k===invite){r=room;role=kind}
 }
 if(!r)fail('ROOM')
 if(r.bans.has(token))fail('BANNED')
 let me=r.members.get(token)
 const fresh=!me
 if(me?.last===nonce)return me.reply
 if(!me){
   if(!role)fail('KICKED')
   if(r.locked)fail('LOCKED')
   if(r.members.size+r.bans.size>=32||r.members.size>=16)fail('FULL')
   if(!host&&(rev!=='0'||edits))fail('HEADER')
   me={id:++r.seq,role}
 }
 const owner=me.role==='Host',admin=owner||me.role==='Admin'
 if(me.role==='Viewer'&&edits)fail('READONLY')
 if((host||cmd==='meta')&&(!/^([0-9a-f]{2}){1,80}$/.test(title)||!/^(-|([0-9a-f]{2}){1,512})$/.test(desc)||!/^\d{1,9}$/.test(song)||!/^\d{1,9}$/.test(track)))fail('META')
 if(cmd==='meta'&&me.role==='Viewer')fail('READONLY')
 if(['lock','hide','reset','stop'].includes(cmd)&&!owner)fail('DENIED')
 const change=['kick','ban','Editor','Viewer','Admin','unban'].includes(cmd)
 let target
 if(change){
   target=[...(cmd==='unban'?r.bans:r.members)].find(([k,u])=>String(u.id)===arg)
   if(!admin||!target||target[0]===token||target[1].role==='Host'||(!owner&&(target[1].role==='Admin'||cmd==='Admin')))fail('DENIED')
 }
 if(!host&&!cache.has(r.id)){
    if(cache.size>=4)fail('FULL')
    hydrate(r)
 }
 const from=host?0:cache.get(r.id).log.length
 if(Number(rev)>from)fail('REV')
 let result
 try{result=sync((host?'HOST':r.id)+' '+rev+'\n'+edits,cache)}
 catch(e){fail(e.message||'OBJECT')}
 const split=result.indexOf('\n'),header=result.slice(0,split)
 if(host){r.id=header.split(' ')[0];archive.set(r.id,r)}
 if(host||cmd==='meta')Object.assign(r,{title,desc,song,track})
 if(cmd==='hide')r.hidden=!r.hidden
 if(cmd==='lock')r.locked=!r.locked
 if(cmd==='reset'||cmd==='stop')for(const k in r.codes)r.codes[k]=code()
 if(cmd==='stop'){r.members.clear();r.locked=true}
 if(change){
   const [key,u]=target
   if(cmd==='unban')r.bans.delete(key)
   else if(cmd==='kick'||cmd==='ban'){
     r.members.delete(key)
     if(cmd==='ban')r.bans.set(key,{id:u.id,nick:u.nick,role:u.role})
   }else u.role=cmd
 }
 let status='OK'
 if(cmd.startsWith('add')){
   const kind=cmd.slice(3)
   const user=db.query('SELECT * FROM players WHERE nickname=?').get(arg)
   if(!admin||!['Viewer','Editor','Admin'].includes(kind)||(!owner&&kind==='Admin'))status='BLOCKED'
   else if(!user)status='UNKNOWN'
   else if(r.members.has(user.identity))status='EXISTS'
   else if(r.bans.has(user.identity)||r.members.size>=16||r.members.size+r.bans.size>=32)status='BLOCKED'
   else{
     r.members.set(user.identity,{id:++r.seq,nick:user.nickname,role:kind,t:0})
     status='ADDED'
   }
 }
 r.t=now
 Object.assign(me,{nick,t:['leave','stop'].includes(cmd)?0:now,x:cx,y:cy,sx:xx,sy:yy})
 r.members.set(token,me)
 if(host||fresh||edits||(cmd!=='sync'&&cmd!=='leave'))persist(r,from)
 if(cmd==='stop'){cache.delete(r.id);return 'STOP'}
 let users=[]
 for(const u of r.members.values()){
   const live=now-u.t<20000
   if(!live&&!admin)continue
   users.push([u.id,r.hidden&&!admin?'Guest'+u.id:u.nick,u.role,live?1:0,...(live?[u.x,u.y,u.sx,u.sy]:['-','-','-','-'])].join(' '))
 }
 if(admin)for(const u of r.bans.values())users.push([u.id,u.nick,'Banned',0,'-','-','-','-'].join(' '))
 const reply=[header,me.role,me.id,admin?r.codes.Editor:'-',admin?r.codes.Viewer:'-',owner?r.codes.Admin:'-',+r.locked,+r.hidden,r.title,r.desc,r.song,r.track,users.length,status].join(' ')+'\n'+users.join('\n')+(users.length?'\n':'')+result.slice(split+1)
 if(reply.length<65536){me.last=nonce;me.reply=reply}else{me.last='';me.reply=''}
 if(cmd==='leave'&&![...r.members.values()].some(u=>now-u.t<20000))cache.delete(r.id)
 return reply
}

Bun.serve({port:Number(Bun.env.PORT||8080),maxRequestBodySize:16777216,async fetch(req){
 const path=new URL(req.url).pathname,key=Bun.env.DUO_KEY
 if(path==='/health'&&req.method==='GET')return new Response('Duo Editor 100K v6')
 if(!key||key.length<24||req.method!=='POST'||req.headers.has('origin'))return new Response(null,{status:404})
 const fn=path==='/'+key+'/directory'?directory:path==='/'+key+'/v6'?cloud:path==='/'+key+'/v5'?duo:path==='/'+key+'/sync'?sync:null
 if(!fn)return new Response(null,{status:404})
 try{return new Response(fn(await req.text()),{headers:{'Cache-Control':'no-store'}})}
 catch(e){const msg=/^[A-Z]{2,12}$/.test(e.message)?e.message:'OBJECT';return new Response(msg,{status:400})}
}})
