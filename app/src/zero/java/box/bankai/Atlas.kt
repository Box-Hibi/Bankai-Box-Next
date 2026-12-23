package box.bankai

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.text.Normalizer

data class Show(val id:String,val title:String,val art:String,val format:String,val year:Int,val count:Int,val score:Double,val tags:String,val status:String,val aliases:String=""){
    val label get()=listOf(format,year.takeIf{it>0}?.toString(),if(count>0)"$count ep." else null,status.ifBlank{null}).filterNotNull().joinToString("  ·  ")
}
private val marks=Regex("\\p{M}+")
private val separators=Regex("[^\\p{L}\\p{N}]+")
fun canonical(s:String)=Normalizer.normalize(s.lowercase(),Normalizer.Form.NFKD).replace(marks,"").replace(separators," ").trim()
fun baseName(s:String)=canonical(s).replace(Regex("""(?: (?:espanol latino|latino|castellano|sub esp|sub espanol|doblaje latino|audio latino|subtitulado|1080p|hd))+$"""),"")
fun safe(w:Work)=!Regex("""(?i)\b(hentai|nsfw|pornograf[ií]a|er[oó]tica|smut|sexo expl[ií]cito|18\s*\+|lujuria prohibida)""").containsMatchIn(w.title+" "+w.tags.joinToString(" ")) && w.tags.none{it.lowercase() in setOf("hentai","adult","adultos","18+","ecchi","nsfw","erotica","smut","r18")}
fun Work.asShow()=Show(id,title,cover.ifBlank{banner},if(type=="movie")"Película" else type.uppercase(),0,parts.size,score,tags.joinToString("|"),"",baseName(title))
val languageNames=listOf("Castellano","Latino","Original")
fun langOf(text:String)=when(languageCode(text)){"es-ES"->0;"es-419"->1;"ja"->2;else->-1}
fun episodeKey(p:Part)=p.season.toString()+"/"+(p.ordinal()?.toString() ?: canonical(p.title))
class Atlas(app:Application){
    private val db:SQLiteDatabase
    init{
        val file=File(app.filesDir,"index-"+BuildConfig.VERSION_CODE+".db")
        if(!file.exists()){
            val out=File(app.filesDir,"catalog.tmp")
            app.assets.open("zero.db").use{src->out.outputStream().use{src.copyTo(it)}}
            check(out.renameTo(file))
        }
        db=SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
    }
    val size get()=android.database.DatabaseUtils.longForQuery(db,"select count(*) from shows",null)
    fun close()=db.close()
    fun genres()=db.rawQuery("select distinct genres from shows",null).use{c->
        val set=sortedSetOf<String>()
        while(c.moveToNext())set.addAll(c.getString(0).split('|'))
        set.filter{it.isNotBlank()}
    }
    private fun read(sql:String,args:List<String>)=db.rawQuery(sql,args.toTypedArray()).use{c->
        buildList{while(c.moveToNext())add(Show(c.getString(0),c.getString(1),c.getString(2),c.getString(3),c.getInt(4),c.getInt(5),c.getDouble(6),c.getString(7),c.getString(8),c.getString(9)))}
    }
    fun find(term:String="",genre:String="",kind:String="",status:String="",year:String="",limit:Int=30):List<Show>{
        val conditions=mutableListOf("status!='Próximamente'","year<="+java.time.Year.now().value)
        val args=mutableListOf<String>()
        val q=canonical(term)
        fun condition(sql:String,arg:String){conditions+=sql;args+=arg}
        if(q.isNotBlank())condition("instr(words,?)>0",q)
        if(genre.isNotEmpty())condition("instr('|'||genres||'|',?)>0","|"+genre+"|")
        if(kind.isNotEmpty())condition("kind=?",kind)
        if(status.isNotEmpty())condition("status=?",status)
        if(year.isNotEmpty())condition("year=?",year)
        val order=if(q.isNotEmpty()){args.add(q);args.add(q);"case when lower(title)=? then 0 when instr('|'||words||'|','|'||?||'|')>0 then 1 else 2 end,"}else ""
        return read("select * from shows where "+conditions.joinToString(" and ")+" order by "+order+"rank desc,title limit "+limit.coerceAtLeast(1),args)
    }
    fun match(w:Work)=read("select s.* from shows s join alias a on s.id=a.id where a.name=? order by s.rank desc limit 1",listOf(baseName(w.title))).firstOrNull()?:w.asShow()
}

fun Show.released()=year<=java.time.Year.now().value && status!="Próximamente" && !Regex("""\b20[0-9]{2}\b""").findAll(title).any{it.value.toInt()>java.time.Year.now().value && it.value.toInt()<=java.time.Year.now().value+5}
fun editionName(title:String):String{
    val clean=baseName(title).replace(Regex("""^(?:espanol latino|latino|latam|doblado) """),"").replace(Regex(""" (?:doblado al espanol latino|doblaje latino|audio espanol latino|es latino|latino hd|latinoamerica|doblado|espanol latino|latam|subtitulado en espanol|latino|lat|sub|castellano)$"""),"")
    if(clean.startsWith("solo leveling") || clean.startsWith("ore dake level up na ken")){
        if(Regex("""\b(?:arise from the shadow|s2|t2|season 2|2nd season|segunda temporada|temporada 2|2)\b""").containsMatchIn(clean) && !Regex("""\b(?:recap|especial|ova|movie|pelicula)\b""").containsMatchIn(clean))return "solo leveling temporada 2"
    }
    return clean.replace(Regex("""\b(?:season|temporada) (\d+)\b"""),"t$1").replace(Regex("""\b(\d+)(?:nd|rd|th) season\b"""),"t$1")
}
fun Show.keys():Set<String>{
    val keys=(aliases.split('|')+title).map(::editionName).filter{it.isNotBlank()}.toMutableSet()
    if("solo leveling temporada 2" in keys)keys.removeAll(setOf("solo leveling","ore dake level up na ken"))
    if("kaoru hana wa rin to saku" in keys)keys.addAll(listOf("the fragrant flower blooms with dignity","la nobleza de las flores"))
    return keys
}
