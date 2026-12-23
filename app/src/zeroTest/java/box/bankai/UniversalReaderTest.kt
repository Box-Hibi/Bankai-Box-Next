package box.bankai

import org.junit.Assert.*
import org.junit.Test

class UniversalReaderTest {
    private val base="https://comics.example.org/story/one/"
    private fun parse(s:String,rule:String="")=UniversalReader.parse(base,s,rule).pages
    @Test fun lazyImagesInOrder(){
        val s="""<header><img src="cover.jpg"></header><div id="reader">
            <img src="loading.png" data-src="../1.webp"><img data-original="/2.jpg">
            <img src="/2.jpg#again"><img width="1" src="/counter"></div>"""
        assertEquals(listOf("https://comics.example.org/story/1.webp","https://comics.example.org/2.jpg"),parse(s))
    }
    @Test fun responsivePicture(){
        val html="""<picture><source type="image/avif" srcset="a.avif 400w,b.avif 1200w"><img src="page.jpg"></picture>"""
        assertEquals(listOf(base+"b.avif"),parse(html))
        assertEquals(listOf(base+"page.jpg"),UniversalReader.parse(base,html,"",false).pages)
    }
    @Test fun selectorAndBackground(){
        val s="""<img src="foo.jpg"><section class="content"><div style="background-image:url('a.png')"></div></section>"""
        assertEquals(listOf(base+"a.png"),parse(s,".content"))
        assertTrue(parse(s,".missing").isEmpty())
    }
    @Test fun rejectUnsafe(){
        assertTrue(parse("""<img src="http://example.org/a"><img src="https://127.0.0.1/a"><img src="data:image/png,123"><img src="https://10.0.0.1/a">""").isEmpty())
    }
    @Test fun jsonImages(){
        assertEquals(listOf(base+"page1.jpg",base+"page2.webp"),parse("""{"pages":[{"url":"page1.jpg"},"page2.webp"]}"""))
    }
    @Test fun imageSelector(){
        assertEquals(listOf(base+"p.webp"),parse("""<img class="sheet" data-src="p.webp"><img src="other.png">""","img.sheet"))
    }
    @Test fun customLazyAndPicture(){
        val s="""<main><div data-page-url="1.jpg"></div><picture><img class="sheet" data-original-src="2.png"></picture></main>"""
        assertEquals(listOf(base+"1.jpg",base+"2.png"),parse(s))
        assertEquals(listOf(base+"2.png"),parse(s,"img.sheet"))
    }
}
