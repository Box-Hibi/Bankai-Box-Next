package box.bankai
import org.junit.Test
import org.junit.Assert.*
class SoraTest{
    @Test fun spanishSearch(){assertEquals("accion y fantasia",canonical("¡Acción y fantasía!"))}
    @Test fun editions(){assertEquals("one piece",baseName("One Piece (Latino)"));assertNotEquals(baseName("Serie"),baseName("Serie 2"))}
    @Test fun episodeNumbers(){assertEquals(episodeKey(Part("a","Episodio 37")),episodeKey(Part("b","Capítulo 37")));assertNotEquals(episodeKey(Part("a","EP 2")),episodeKey(Part("b","EP 2",season=2)))}
    @Test fun voices(){assertEquals(1,langOf("es-MX"));assertEquals(0,langOf("es-ES"));assertEquals(2,langOf("ja"));assertEquals(-1,langOf("Sub español"))}
    @Test fun catalog(){
        val rows=json.fromJson(java.io.File("src/main/assets/anime.json").readText(),Array<Extension>::class.java)
        assertEquals(15,rows.size)
        assertEquals(rows.size,rows.distinctBy{it.pkg}.size)
        assertTrue(rows.all{it.anime && !it.mixed && "es" in it.langs})
    }
    @Test fun registered(){
        fun list(file:String)=json.fromJson(java.io.File("src/main/assets/"+file+".json").readText(),Array<Extension>::class.java)
        val registry=list("directory").associateBy{it.pkg}
        for(e in list("anime")+list("optional-anime")){
            assertEquals(e.digest,registry[e.pkg]?.digest)
            assertEquals(e.url,registry[e.pkg]?.url)
        }
    }
    @Test fun integrity(){assertTrue(Host.verified("sora".toByteArray(),hash("sora")))}
}
