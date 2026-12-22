import {createRemoteJWKSet,jwtVerify} from 'npm:jose@6.1.0'
const issuer="https://token.actions.githubusercontent.com"
const keys=createRemoteJWKSet(new URL(issuer+"/.well-known/jwks"))
const repo="Box-Hibi/Bankai-Box-Next"
Deno.serve(async req=>{
 if(req.method!=="POST")return new Response(null,{status:405})
 try{
  const jwt=req.headers.get("authorization")?.split(" ")[1]||""
  const {payload}=await jwtVerify(jwt,keys,{algorithms:["RS256"],issuer,audience:"bankai-index-v3",requiredClaims:["exp","iat"],maxTokenAge:"6m"})
  if(payload.repository_id!=="1507762868"||payload.repository!==repo||payload.ref!=="refs/heads/main"||payload.workflow_ref!==repo+"/.github/workflows/index.yml@refs/heads/main"||!["push","workflow_dispatch","schedule"].includes(String(payload.event_name)))throw Error()
 }catch{return new Response(null,{status:401})}
 if(Number(req.headers.get("content-length")||0)>3500000)return new Response(null,{status:413})
 const list=await req.json()
 if(!Array.isArray(list)||list.length>80)return new Response(null,{status:400})
 const now=new Date().toISOString()
 const rows=list.filter(x=>/^[0-9a-f]{64}$/.test(x.id)&&x.title&&x.source.startsWith("ext:")&&JSON.stringify(x).length<800000)
 .map(entry=>({id:entry.id,kind:entry.type==="manga"||entry.type==="manhua"||entry.type==="manhwa"||entry.type==="comic"?"book":"anime",title:entry.title,source:entry.source,entry,updated_at:now}))
 if(!rows.length)return Response.json({count:0})
 const key=Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!
 const result=await fetch(Deno.env.get("SUPABASE_URL")+"/rest/v1/bankai_index?on_conflict=id",{method:"POST",headers:{apikey:key,Authorization:"Bearer "+key,"Content-Type":"application/json",Prefer:"resolution=merge-duplicates,return=minimal"},body:JSON.stringify(rows)})
 return Response.json({count:result.ok?rows.length:0},{status:result.ok?200:502})
})