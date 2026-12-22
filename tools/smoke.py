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
try:
    print(adb("am","start","-W","-n",pkg+"/box.bankai.MainActivity"))
    time.sleep(14)
    ui=pid()
    assert ui,"Cierre al abrir"
    print("Inicio OK",ui,flush=True)
    shot("Inicio")
    tap("Buscar")
    tap("Buscar anime")
    adb("input","text","Naruto")
    time.sleep(2)
    print("Resultados locales", [t[:35] for t,_ in screen() if "naruto" in t.lower()][:10],flush=True)
    adb("input","keyevent","KEYCODE_BACK")
    time.sleep(2)
    tap("Naruto")
    for _ in range(6):
        uirows=screen()
        if any("Episodios ·" in t for t,_ in uirows):break
        time.sleep(3)
    print("Ficha Bankai", [t[:35] for t,_ in screen() if t][:22],flush=True)
    shot("Anime")
    tap("Guardar en mi lista")
    tap("Volver")
    tap("Mi lista")
    tap("Favoritos")
    assert any("naruto" in t.lower() for t,_ in screen()),"No se guardó el favorito"
    tap("Manga")
    assert any("Biblioteca manga" in t for t,_ in screen())
    time.sleep(6)
    print("Lector manga", [t[:28] for t,_ in screen() if t][:22],flush=True)
    shot("Lectura")
    for typ in ("Manhua","Manhwa","Manga","Todo"):
        tap(typ)
        time.sleep(1)
        print("Filtro",typ,[t[:22] for t,_ in screen() if t][8:15],flush=True)
    tap("Buscar en todas las colecciones")
    adb("input","text","Piece")
    time.sleep(3)
    adb("input","keyevent","KEYCODE_BACK")
    time.sleep(2)
    for _ in range(5):
        rows=screen()
        if any(t.upper()=="ONE PIECE" for t,_ in rows):break
        time.sleep(2)
    print("Obras",[t[:30] for t,_ in rows if t][:26])
    if any(t.upper()=="ONE PIECE" for t,_ in rows):
        tap("ONE PIECE") 
        for _ in range(9):
            rows=screen()
            if any(t=="Empezar a leer" for t,_ in rows):
                tap("Empezar a leer")
                time.sleep(16)
                print("Visor de One Piece",adb("logcat -d -s BankaiReader:I").splitlines()[-2:],flush=True)
                break
            time.sleep(2)
        print("Estado lector",[t[:40] for t,_ in screen() if t][:15])
    print("Diagnóstico de imágenes",adb("logcat -d -s BankaiReader:I").splitlines()[:4])
    if any(t=="Volver al catálogo" for t,_ in screen()):
        for _ in range(2):
            if any(t=="Volver al catálogo" for t,_ in screen()):tap("Volver al catálogo")
        if any(t=="Piece" for t,_ in screen()):
            tap("Piece")
            adb("input","keyevent","KEYCODE_MOVE_END")
            for _ in range(5):adb("input","keyevent","KEYCODE_DEL")
            adb("input","text","Dandadan")
            adb("input","keyevent","KEYCODE_BACK")
            time.sleep(4)
            hits=[b for t,b in screen() if t.lower()=="dandadan" and int(re.findall(r"\d+",b)[1])>320]
            if hits:
                a,c,d,e=map(int,re.findall(r"\d+",hits[0]))
                adb("input","tap",(a+d)//2,(c+e)//2)
                for _ in range(5):
                    time.sleep(2)
                    if any(t=="Empezar a leer" for t,_ in screen()):
                        before=adb("logcat -d -s BankaiReader:I").count("Imagen cargada")
                        tap("Empezar a leer")
                        time.sleep(12)
                        print("Segunda lectura",[t[:32] for t,_ in screen() if t][:17],flush=True)
                        break
    for _ in range(2):
        if any(t=="Volver al catálogo" for t,_ in screen()):tap("Volver al catálogo")
    if any(t.lower()=="dandadan" and int(re.findall(r"\d+",b)[1])<320 for t,b in screen()):
        tap("Dandadan")
        adb("input","keyevent","KEYCODE_MOVE_END")
        for _ in range(8):adb("input","keyevent","KEYCODE_DEL")
        adb("input","text","emperatriz")
        adb("input","keyevent","KEYCODE_BACK")
        time.sleep(4)
        if any(t=="La emperatriz divorciada" for t,_ in screen()):
            tap("La emperatriz divorciada")
            time.sleep(5)
            if any(t=="Empezar a leer" for t,_ in screen()):
                tap("Empezar a leer")
                time.sleep(15)
                print("Lectura vertical",[t[:35] for t,_ in screen() if t][:14],adb("logcat -d -s BankaiReader:I").splitlines()[-3:])
    tap("Mi lista")
    tap("Lecturas")
    library=screen()
    print("Lecturas guardadas",[t[:32] for t,_ in library if t][:18],flush=True)
    assert any(t.lower()=="one piece" for t,_ in library),"No se conservó el capítulo"
    shot("Lecturas")
    tap("ONE PIECE")
    for _ in range(7):
        if any(t=="Volver al catálogo" for t,_ in screen()) and any(t=="Abrir en navegador" or t.startswith("Página ") for t,_ in screen()):break
        time.sleep(2)
    else:raise RuntimeError("No se pudo retomar el capítulo de One Piece")
    print("Retomar capítulo OK",flush=True)
    tap("Ajustes")
    shot("Ajustes")
    tap("Inicio")
    tap("Mi lista")
    tap("Favoritos")
    tap("Naruto")
    for _ in range(6):
        if any(t=="Reproducir" for t,_ in screen()):
            tap("Reproducir")
            for _ in range(12):
                time.sleep(3)
                if "Preparado" in adb("logcat -d -s SoraPlayer:I"):break
            ready="Preparado" in adb("logcat -d -s SoraPlayer:I")
            print("Video preparado",ready,flush=True)
            if not ready:
                print("Estado de reproducción",[t[:65] for t,_ in screen() if t][:20])
                print("::warning::El proveedor no preparó el video en 36 segundos")
            break
        time.sleep(3)
    else:print("Sin video de prueba",flush=True)
    adb("input","keyevent","KEYCODE_HOME")
    time.sleep(2)
    adb("am","start","-W","-n",pkg+"/box.bankai.MainActivity")
    time.sleep(3)
    assert pid()==ui
    print("Retorno OK",flush=True)
finally:
    lines=adb("logcat -b crash -d -t 80").splitlines()
    for line in lines:
        if "Exception" in line or "bankai" in line or "FATAL" in line:print(line[:240])
