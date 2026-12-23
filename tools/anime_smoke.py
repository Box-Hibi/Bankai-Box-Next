import subprocess as sp, time, re, xml.etree.ElementTree as ET
pkg="com.boxhibi.bankai.next.preview"
def adb(*args):
    return sp.check_output(["adb","shell",*map(str,args)],timeout=30,text=True).strip()
def shot(name):
    import pathlib,base64,shutil
    dest=pathlib.Path("screens")
    dest.mkdir(exist_ok=True)
    raw=sp.check_output(["adb","exec-out","screencap","-p"],timeout=20)
    (dest/(name+".png")).write_bytes(raw)
    try:
        from PIL import Image
        import io
        im=Image.open(io.BytesIO(raw)).convert("RGB")
        im.thumbnail((300,625))
        stream=io.BytesIO()
        im.save(stream,format="JPEG",quality=66)
        buf=stream.getvalue()
        for i in range(0,len(buf),1500):
            print("Preview-"+name+" "+base64.b64encode(buf[i:i+1500]).decode())
    except ImportError:pass
def pid(s=""):
    try:return adb("pidof",pkg+s)
    except sp.CalledProcessError:return ""
def screen():
    for _ in range(4):
        try:
            adb("uiautomator dump /sdcard/ui.xml")
            root=ET.fromstring(adb("cat /sdcard/ui.xml"))
            return [(n.get("text") or n.get("content-desc",""),n.get("bounds")) for n in root.iter("node")]
        except Exception:time.sleep(2)
    return []
def tap(label):
    for _ in range(3):
        nodes=screen()
        for title,b in nodes:
            if title.strip().lower()==label.lower() and (label!="Naruto" or int(re.findall(r"\d+",b)[1])>280):
                a,c,d,e=map(int,re.findall(r"\d+",b))
                adb("input","tap",(a+d)//2,(c+e)//2)
                time.sleep(2)
                print("Navegación OK",label,flush=True)
                return
        time.sleep(2)
    print("Controles visibles", [t[:28] for t,_ in nodes if t][:40])
    raise RuntimeError("No se encontró "+label)
success=0
for term,pattern in [('Kaoru%sHana','kaoru hana|fragrant flower'),('Solo%sLeveling%sSeason%s2','(solo leveling|ore dake).*(season 2|2nd season|arise|temporada 2)'),('Naruto','^naruto$'),('Bleach','^bleach$')]:
    adb("am","force-stop",pkg)
    adb("logcat","-c")
    try:
        adb("am","start","-W","-n",pkg+"/box.bankai.MainActivity")
        time.sleep(5)
        tap("Buscar")
        tap("Buscar anime")
        adb("input","text",term)
        time.sleep(1.3)
        adb("input","keyevent","KEYCODE_BACK")
        for _ in range(9):
            time.sleep(1)
            labels=screen()
            matches=[(t,b) for t,b in labels if re.search(pattern,t,re.I) and int(re.findall(r"\d+",b)[1])>300]
            if matches:break
        print("RESULT",term,[t[:55] for t,b in labels if t][:17],flush=True)
        if not matches:continue
        a,c,d,e=map(int,re.findall(r"\d+",matches[0][1]))
        adb("input","tap",(a+d)//2,(c+e)//2)
        tap("Reproducir")
        for _ in range(7):
            labels=[t for t,b in screen()]
            choices=[i for i in ["Latino","Japonés / Sub","Castellano","Idioma sin identificar"] if i in labels]
            if choices and ("Solo" not in term or "Latino" in choices or not any("Comprobando" in t for t in labels)):break
            time.sleep(1)
        print("LANG",term,choices,flush=True)
        if not choices:continue
        shot(term.replace("%s",""))
        tap(choices[0])
        for _ in range(10):
            time.sleep(1)
            if "Primer fotograma" in adb("logcat -d -s SoraPlayer:I"):
                success+=1
                print("FRAME",term,choices[0],flush=True)
                break
    except Exception as ex: print("TEST_ERROR",term,str(ex)[:150])
    finally:print("TRACE",term,adb("logcat -d -s BankaiCheck:I BankaiSource:I EditionCheck:I AndroidRuntime:E")[-2600:],flush=True)
adb("am","force-stop",pkg)
adb("am","start","-W","-n",pkg+"/box.bankai.MainActivity")
time.sleep(5)
tap("Manga")
tap("Extensiones · 0")
tap("URL de index.pb o JSON")
url="https://github.com/keiyoushi/extensions/raw/repo/index.pb"
for i in range(0,len(url),12):
    adb("input","text",url[i:i+12])
    time.sleep(.2)
adb("input","keyevent","KEYCODE_BACK")
tap("Cargar")
time.sleep(7)
print("MANGA_TEST",[t for t,b in screen() if t][:14],flush=True)
shot("Fuentes")
assert any(t.startswith("Fuentes disponibles") and not t.endswith("· 0") for t,b in screen())
tap("Filtrar fuentes")
adb("input","text","InManga")
adb("input","keyevent","KEYCODE_BACK")
time.sleep(2)
items=[t for t,b in screen() if t.startswith("+")]
if items:
    tap(items[0])
    time.sleep(6)
    print("MANGA_TEST preview",[t[:90] for t,b in screen() if t][:12],flush=True)
    if any(t=="Cancelar" for t,b in screen()):tap("Cancelar")
tap("Listo")
tap("Abrir enlace")
tap("Enlace del capítulo")
url="https://raw.githubusercontent.com/box-hibi/bankai-box-next/next-3.0.2/tools/chapter.html"
for i in range(0,len(url),12):
    adb("input","text",url[i:i+12])
    time.sleep(.2)
adb("input","keyevent","KEYCODE_BACK")
tap("Abrir capítulo")
time.sleep(6)
print("MANGA_TEST", [t for t,b in screen() if t][:12],flush=True)
tap("Páginas")
assert "Imagen cargada" in adb("logcat -d -s BankaiReader:I")
assert success>0
