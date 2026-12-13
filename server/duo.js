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
   do{id=crypto.randomUUID().replaceAll('-','').slice(0,10).toUpperCase()}while(rooms.has(id))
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
 while(lobby.has(k)||[...lobby.values()].some(r=>Object.values(r.codes).includes(k)))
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
Bun.serve({port:Number(Bun.env.PORT||8080),maxRequestBodySize:16777216,async fetch(req){
 const path=new URL(req.url).pathname,key=Bun.env.DUO_KEY
 if(path==='/health'&&req.method==='GET')return new Response('Duo Editor 100K v5')
 if(!key||key.length<24||req.method!=='POST'||req.headers.has('origin'))return new Response(null,{status:404})
 const fn=path==='/'+key+'/v5'?duo:path==='/'+key+'/sync'?sync:null
 if(!fn)return new Response(null,{status:404})
 try{return new Response(fn(await req.text()),{headers:{'Cache-Control':'no-store'}})}
 catch(e){const msg=/^[A-Z]{2,12}$/.test(e.message)?e.message:'OBJECT';return new Response(msg,{status:400})}
}})
