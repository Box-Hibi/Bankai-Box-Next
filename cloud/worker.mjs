const base="https://aqvpmfxqcswgpqdokuqa.supabase.co/rest/v1/bankai_index"
const headers={apikey:"sb_publishable_o_ZY8G5oS8zjOYGGJZoT6g_qTLtFmnC"}
async function supa(query){
 const r=await fetch(base+"?"+query,{headers,signal:AbortSignal.timeout(7000)})
 if(!r.ok)throw Error("catalog unavailable")
 return await r.json()
}
async function feed(kind){
 let all=[]
 for(let offset=0;offset<1800;offset+=300){
  const rows=await supa("kind=eq."+kind+"&select=id,source,title,first:entry->parts->0->>id,author:entry->>author,cover:entry->>cover,type:entry->>type,tags:entry->tags,details:entry->>details,stamp:updated_at&order=updated_at.desc,id.asc&limit=300&offset="+offset)
  all.push(...rows.map(x=>({...x,reference:x.first?"indexed":"",cover:x.cover||"",banner:"",summary:"",type:(x.author==="iCiyuan"||["soy el gran inmortal","evolución infinita: reencarnado como un árbol"].includes(x.title.toLowerCase()))?"manhua":x.type||kind,tags:x.tags||[],details:x.details||"",parts:[]})))
  if(rows.length<300)break
 }
 return all
}
// Public lists only. Work lookups never allocate R2 objects.
async function readSnapshot(env,key){
 const list=key==="v3.2:anime"||key==="v3.2:book"
 if(!list)return null
 try{
  const cached=await env.INDEX.get(key,"json")
  if(cached?.rows?.length)return cached
 }catch{}
 if(!env.CATALOG_R2)return null
 try{
  const obj=await env.CATALOG_R2.get("catalog/"+key+".json")
  const value=await obj?.json()
  if(Array.isArray(value?.rows)&&value.rows.length&&Number.isFinite(value.at))return value
 }catch{}
 return null
}
async function saveSnapshot(env,key,rows){
 if(!rows.length || (key!=="v3.2:anime"&&key!=="v3.2:book"))return
 const body=JSON.stringify({rows,at:Date.now()})
 const tasks=[async()=>env.INDEX.put(key,body,{expirationTtl:86400})]
 if(env.CATALOG_R2)tasks.push(async()=>env.CATALOG_R2.put("catalog/"+key+".json",body,{httpMetadata:{contentType:"application/json"}}))
 const status=await Promise.allSettled(tasks.map(t=>t()))
 if(status.some(s=>s.status==="rejected"))console.warn("Fallo al guardar la copia de catálogo",key)
}
async function route(path,env,ctx){
 const match=path.match(/^\/v3\/(anime|book|work\/[0-9a-f]{64})$/)
 if(!match)return new Response(null,{status:404})
 const id=match[1],key="v3.2:"+id
 try{
  const stale=await readSnapshot(env,key)
  if(stale&&Date.now()-stale.at<1800000)return Response.json(stale.rows)
  try{
   const rows=id.startsWith("work/")?(await supa("id=eq."+id.slice(5)+"&select=entry")).map(x=>x.entry).filter(x=>x.parts?.length).map(w=>({...w,parts:w.parts.map(p=>({video:"",pages:[],subtitle:"",date:"",pageList:"",season:1,...p}))})):await feed(id)
   if(!rows.length)return Response.json(stale?.rows||[])
   if(!id.startsWith("work/"))ctx.waitUntil(saveSnapshot(env,key,rows))
   return Response.json(rows,{headers:{"Cache-Control":"public, max-age=900"}})
  }catch{if(stale)return Response.json(stale.rows);throw Error()}
 }catch{return Response.json([],{status:503})}
}
export default {
 async fetch(req,env,ctx){
  const u=new URL(req.url)
  if(req.method!=="GET")return new Response(null,{status:405})
  if(u.pathname==="/health")return Response.json({app:"Bankai Box",version:3})
  if(u.pathname.startsWith("/v3/")&&!u.search){
   const hit=await caches.default.match(req)
   if(hit)return hit
   const result=await route(u.pathname,env,ctx) 
   if(result.headers.has("cache-control"))ctx.waitUntil(caches.default.put(req,result.clone()))
   return result
  }
  if(u.pathname!=="/v1/season"||u.search)return new Response(null,{status:404})
  const cache=caches.default
  const hit=await cache.match(req)
  if(hit)return hit
  let rows=[]
  try{
   const upstream=await fetch("https://api.jikan.moe/v4/seasons/now?sfw=true&limit=25",{signal:AbortSignal.timeout(3500)})
   if(!upstream.ok)throw Error()
   rows=(await upstream.json()).data.filter(s=>s.mal_id&&s.title&&!/^(Rx|R\+)/.test(s.rating||"")&&!(s.genres||[]).some(g=>[9,12].includes(g.mal_id))).map(s=>({
     id:"mal:"+s.mal_id,title:s.title,aliases:[s.title_english,s.title_japanese].filter(Boolean).join("|"),
     art:s.images?.webp?.large_image_url||"",format:s.type==="Movie"?"Película":s.type||"TV",year:s.year||0,
     count:s.episodes||0,score:s.score||0,tags:"",status:s.airing?"En emisión":""
   }))
  }catch{}
  if(!rows.length)try{
   const query='query { Page(perPage:25) { media(type:ANIME,status:RELEASING,isAdult:false,sort:POPULARITY_DESC) { id idMal title { romaji english native } coverImage { large } startDate { year } episodes averageScore format genres } } }'
   const r=await fetch("https://graphql.anilist.co",{method:"POST",headers:{"Content-Type":"application/json","Accept":"application/json"},body:JSON.stringify({query}),signal:AbortSignal.timeout(3500)})
   rows=(await r.json()).data.Page.media.filter(x=>x.title.romaji&&!x.genres.includes("Ecchi")&&!x.genres.includes("Hentai")).map(x=>({
    id:x.idMal?"mal-"+x.idMal:"al-"+x.id,title:x.title.romaji,aliases:[x.title.english,x.title.native].filter(Boolean).join("|"),
    art:x.coverImage.large||"",year:x.startDate.year||0,count:x.episodes||0,score:(x.averageScore||0)/10,format:x.format||"TV",tags:"",status:"En emisión"
   }))
  }catch{}
  if(!rows.length)try{
   const r=await fetch("https://api.bgm.tv/calendar",{headers:{"User-Agent":"Box-Hibi/Bankai-Box-Next/2.0 (https://github.com/Box-Hibi/Bankai-Box-Next)"},signal:AbortSignal.timeout(3500)})
   const data=await r.json()
   rows=data.flatMap(d=>d.items||[]).filter(x=>x.id&&x.name&&x.type===2&&!x.nsfw&&x.images?.large).sort((a,b)=>(b.rating?.total||0)-(a.rating?.total||0)).slice(0,25).map(x=>({
    id:"bgm-"+x.id,title:x.name,aliases:x.name_cn||"",art:x.images.large.replace(/^http:/,"https:"),year:parseInt(x.air_date)||0,count:0,score:x.rating?.score||0,format:"TV",tags:"",status:"En emisión"
   }))
  }catch{}
  if(rows.length){
   const res=Response.json(rows,{headers:{"Cache-Control":"public,max-age=3600,stale-if-error=86400"}})
   ctx.waitUntil(cache.put(req,res.clone()))
   return res
  }
  return Response.json([],{status:503,headers:{"Retry-After":"120"}})
 }
}