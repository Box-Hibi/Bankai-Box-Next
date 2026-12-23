"""Rebuild the ODbL 1.0 derived catalogue. See app/src/main/assets/Manami-ODbL.txt."""
import sqlite3, json, pathlib, re, hashlib, subprocess, unicodedata
out=pathlib.Path('app/src/main/assets/zero.db')
out.unlink(missing_ok=True)
src=pathlib.Path('build/catalog.json')
src.parent.mkdir(exist_ok=True)
subprocess.run(['curl','--retry','4','--fail','-LsS','https://github.com/manami-project/anime-offline-database/releases/download/2026-27/anime-offline-database-minified.json','-o',str(src)],check=True)
assert hashlib.sha256(src.read_bytes()).hexdigest()=='395be786fb2f98f1fca9e963911b9332110098a080e7e2569902bbc5641d1a41'
def clean(t):
    return ' '.join(''.join(c if c.isalnum() else ' ' for c in unicodedata.normalize('NFKD',t.lower()) if not unicodedata.combining(c)).split())
genres=dict(zip('action adventure comedy drama fantasy romance mystery supernatural horror isekai school sports music psychological historical mecha magic thriller military samurai vampire parody martial_arts sci-fi slice_of_life shounen shoujo seinen family space cooking'.split(),'Acción Aventura Comedia Drama Fantasía Romance Misterio Sobrenatural Terror Isekai Escolar Deportes Música Psicológico Histórico Mecha Magia Suspenso Militar Samuráis Vampiros Parodia Artes_marciales Ciencia_ficción Vida_cotidiana Shonen Shojo Seinen Familiar Espacio Cocina'.split()))
db=sqlite3.connect(str(out))
db.execute('create table shows(id text primary key,title text,picture text,kind text,year int,episodes int,score real,genres text,status text,words text,rank real)')
db.execute('create table alias(name text, id text)')
for a in json.loads(src.read_text())['data']:
    tags=set(a.get('tags',[]))
    if any(re.search(r'\b(hentai|pornography|pornographic|18\+|adult content|erotica|explicit sex|ecchi|lolicon|shotacon|r18|nsfw|sexual violence)\b',t) for t in tags):continue
    if any(re.search(r'\b(donghua|chinese animation|chinese anime|china animation|chinese production)\b',t.lower()) for t in tags):continue
    title=a['title'].strip()
    if not title:continue
    links=a['sources']
    mal=next((s.split('/')[-1] for s in links if 'myanimelist.net/anime/' in s),None)
    code='mal:'+mal if mal else hashlib.sha256(str(links or [title]).encode()).hexdigest()[:18]
    kind={'TV':'TV','MOVIE':'Película','SPECIAL':'Especial','OVA':'OVA','ONA':'ONA','MUSIC':'Música'}.get(a['type'],'Otros')
    year=a.get('animeSeason',{}).get('year') or 0
    status={'FINISHED':'Finalizado','ONGOING':'En emisión','UPCOMING':'Próximamente'}.get(a['status'],'')
    categories='|'.join(v.replace('_',' ') for k,v in genres.items() if k.replace('_',' ') in tags)
    names=list(dict.fromkeys(clean(s) for s in [title]+a.get('synonyms',[]) if s))[:30]
    score=round(a.get('score',{}).get('arithmeticMean',0),2)
    rank=score+min(len(links),7)*.37+(1 if kind=='TV' else 0)+(.3 if year>=2018 else 0)
    if db.execute('insert or ignore into shows values (?,?,?,?,?,?,?,?,?,?,?)',(code,title,a.get('picture',''),kind,year,a.get('episodes',0),score,categories,status,'|'.join(names),rank)).rowcount:
        db.executemany('insert into alias values (?,?)',[(n,code) for n in names if n])
db.execute('create index titles on alias(name)')
db.execute('create index ranking on shows(rank desc)')
db.execute('create index recent on shows(year desc,rank desc)')
count=db.execute('select count(*) from shows').fetchone()[0]
assert count>10000
db.commit()
print('Índice local',count,db.execute("select count(*) from shows where words like '%naruto%'").fetchone())
db.close()
