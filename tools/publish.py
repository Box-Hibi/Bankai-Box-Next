import os,urllib.request,json,pathlib,re
# Publish only public metadata. No cookies, headers, playback URLs or credentials.
def allowed(s):
 return isinstance(s,str) and len(s)<1800 and not re.search(r'(?i)(token|signature|auth|secret|password|access_key|cookie|session)=',s)
def scrub(w):
 if not allowed(w.get("details","")):return
 x={k:w[k] for k in ("id","title","type","source","cover","banner","summary","tags","details","score","seasonal","author","fetchedAt") if k in w}
 x["summary"]=x.get("summary","")[:1800]
 for k in ("banner","cover"):
  if not allowed(x.get(k,"")) or not x.get(k,"").startswith("https://"):x[k]=""
 x["parts"]=[{k:p[k] for k in ("id","title","pageList","number","date","season") if k in p} for p in w["parts"] if allowed(p.get("pageList","")) and p.get("memo","") in ("","{}","null")]
 return x
rows={}
for f in pathlib.Path("snapshot").glob("*.json"):
 try:items=json.loads(f.read_text())
 except Exception:continue
 for w in items:
  x=scrub(w)
  if x:rows[x["id"]]=x
print("Fichas",len(rows),"Con detalle",sum(bool(w["parts"]) for w in rows.values()))
assert rows
req=urllib.request.Request(os.environ["ACTIONS_ID_TOKEN_REQUEST_URL"]+"&audience=bankai-index-v3",headers={"Authorization":"Bearer "+os.environ["ACTIONS_ID_TOKEN_REQUEST_TOKEN"]})
token=json.load(urllib.request.urlopen(req,timeout=15))["value"]
total=0
for i in range(0,len(rows),20):
 data=json.dumps(list(rows.values())[i:i+20],ensure_ascii=False).encode()
 req=urllib.request.Request("https://aqvpmfxqcswgpqdokuqa.supabase.co/functions/v1/bankai-publish",data,headers={"Authorization":"Bearer "+token,"Content-Type":"application/json"})
 total+=json.load(urllib.request.urlopen(req,timeout=40))["count"]
print("Publicadas",total)
assert total>0
