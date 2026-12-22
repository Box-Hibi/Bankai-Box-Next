export default {
 async fetch(req,env,ctx){
  const u=new URL(req.url)
  if(req.method!=="GET")return new Response(null,{status:405})
  if(u.pathname==="/health")return Response.json({app:"Bankai Box",version:2})
  if(u.pathname!=="/v1/season"||u.search)return new Response(null,{status:404})
  const cache=caches.default
  const hit=await cache.match(req)
  if(hit)return hit
  try{
   const upstream=await fetch("https://api.jikan.moe/v4/seasons/now?sfw=true&limit=25",{signal:AbortSignal.timeout(6500)})
   if(!upstream.ok)throw Error()
   const rows=(await upstream.json()).data.filter(s=>s.mal_id&&s.title&&!/^(Rx|R\+)/.test(s.rating||"")&&!(s.genres||[]).some(g=>[9,12].includes(g.mal_id))).map(s=>({
     id:"mal-"+s.mal_id,title:s.title,aliases:[s.title_english,s.title_japanese].filter(Boolean).join("|"),
     art:s.images?.webp?.large_image_url||"",format:s.type==="Movie"?"Película":s.type||"TV",year:s.year||0,
     count:s.episodes||0,score:s.score||0,tags:"",status:s.airing?"En emisión":""
   }))
   if(!rows.length)throw Error()
   const res=Response.json(rows,{headers:{"Cache-Control":"public,max-age=3600,stale-if-error=86400"}})
   ctx.waitUntil(cache.put(req,res.clone()))
   return res
  }catch{return Response.json([],{status:503,headers:{"Retry-After":"120"}})}
 }
}