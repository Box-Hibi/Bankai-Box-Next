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
    tap("Abrir enlace")
    tap("Enlace del capítulo")
    test_url="https://raw.githubusercontent.com/box-hibi/bankai-box-next/next-3.0.2/tools/chapter.html"
    for i in range(0,len(test_url),14):
        adb("input","text",test_url[i:i+14])
        time.sleep(.25)
    adb("input","keyevent","KEYCODE_BACK")
    time.sleep(1)
    print("Enlace introducido",[t for t,_ in screen() if t.startswith("https")],flush=True)
    tap("Abrir capítulo")
    for _ in range(15):
        if adb("logcat -d -s BankaiReader:I").count("Imagen cargada")>=2:break
        time.sleep(2)
    shot("CapituloWeb")
    print("Prueba web", [t[:50] for t,_ in screen() if t][:12],adb("logcat -d -s BankaiReader:I").splitlines()[-4:],flush=True)
    web_ok=adb("logcat -d -s BankaiReader:I").count("Imagen cargada")>=2
    if any(t=="Páginas" for t,_ in screen()):
        tap("Páginas")
        web_ok=web_ok and any(t=="Vertical" for t,_ in screen())
        tap("Vertical")
    else:web_ok=False
    print("Lectura web y cambio de modo",web_ok,flush=True)
    if any(t=="Volver al catálogo" for t,_ in screen()):tap("Volver al catálogo")
    else:tap("Cancelar")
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
                before=adb("logcat -d -s BankaiReader:I").count("Imagen cargada")
                tap("Empezar a leer")
                for _ in range(14):
                    time.sleep(2)
                    if adb("logcat -d -s BankaiReader:I").count("Imagen cargada")>before:break
                print("capítulo abierto", adb("logcat -d -s BankaiReader:I").count("Imagen cargada")>before,flush=True)
                break
            time.sleep(2)
        print("Estado lector",[t[:40] for t,_ in screen() if t][:15])
    print("Diagnóstico de imágenes",adb("logcat -d -s BankaiReader:I").splitlines()[-8:])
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
                        print("Segunda lectura",adb("logcat -d -s BankaiReader:I").count("Imagen cargada")>before)
                        break
    tap("Ajustes")
    shot("Ajustes")
    tap("Inicio")
    tap("Mi lista")
    tap("Favoritos")
    tap("Naruto")
    for _ in range(6):
        if any(t=="Reproducir" for t,_ in screen()):
            tap("Reproducir")
            for _ in range(20):
                labels=[t for t,b in screen() if t]
                ready=[t for t in ("Latino","Japonés / Sub","Castellano","Idioma sin identificar") if t in labels]
                if ready:break
                time.sleep(2)
            print("Idiomas comprobados",labels[:14],flush=True)
            shot("Idiomas")
            print(adb("logcat -d -s EditionCheck:I")[-1000:])
            assert ready,"No hay pistas verificadas"
            tap(ready[0])
            for _ in range(12):
                time.sleep(3)
                if "Primer fotograma" in adb("logcat -d -s SoraPlayer:I"):break
            print("Primer fotograma", "Primer fotograma" in adb("logcat -d -s SoraPlayer:I"),flush=True)
            assert "Primer fotograma" in adb("logcat -d -s SoraPlayer:I")
            print("Video preparado", "Preparado" in adb("logcat -d -s SoraPlayer:I"),flush=True)
            break
        time.sleep(3)
    else:print("Sin video de prueba",flush=True)
    adb("input","keyevent","KEYCODE_HOME")
    time.sleep(2)
    adb("am","start","-W","-n",pkg+"/box.bankai.MainActivity")
    time.sleep(3)
    assert pid()==ui
    print("Retorno OK",flush=True)
    assert web_ok

finally:
    lines=adb("logcat -b crash -d -t 80").splitlines()
    for line in lines:
        if "Exception" in line or "bankai" in line or "FATAL" in line:print(line[:240])
