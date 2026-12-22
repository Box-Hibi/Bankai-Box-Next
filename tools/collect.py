import os,time,json,subprocess as sp,re,pathlib
def shell(s):
 return sp.check_output(['adb','shell',s],text=True,timeout=25).strip()
pkg="com.boxhibi.bankai.next"
base="/data/data/"+pkg+"/files/index"
print(shell("am start -n "+pkg+"/box.bankai.Harvest"))
for i in range(90):
 time.sleep(4)
 if shell("if [ -f "+base+"/done ]; then echo yes; fi")=="yes":break
 if i%10==0:print("Fuentes procesadas",shell("ls "+base+" | wc -l"),flush=True)
sp.run(["adb","pull",base,"private-index"],check=True)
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
for f in pathlib.Path("private-index").glob("*.json"):
 try:items=json.loads(f.read_text())
 except Exception:continue
 for w in items:
  x=scrub(w)
  if x:rows[x["id"]]=x

pathlib.Path("snapshot").mkdir(exist_ok=True)
pathlib.Path("snapshot/results.json").write_text(json.dumps(list(rows.values()),ensure_ascii=False))
print("Catálogo depurado",len(rows))
assert rows
