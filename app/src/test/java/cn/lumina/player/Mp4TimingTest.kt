package cn.lumina.player

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class Mp4TimingTest {
    private fun word(n:Int)=ByteBuffer.allocate(4).putInt(n).array()
    private fun box(type:String,data:ByteArray)=word(data.size+8)+type.toByteArray()+data
    private fun track(id:Int,scale:Int,time:Int,count:Int=1,wide:Boolean=false):ByteArray {
        val dates=if(wide)word(1 shl 24)+ByteArray(16) else ByteArray(12)
        val span=if(wide)word(0)+word(3000)+word(0)+word(time) else word(3000)+word(time)
        val edit=word(if(wide)1 shl 24 else 0)+word(count)+span+word(65536)
        return box("trak",box("tkhd",dates+word(id))+box("edts",box("elst",edit))+
            box("mdia",box("mdhd",dates+word(scale))))
    }

    private fun shift(bytes:ByteArray,video:Long=2000000,audio:Long=0):Long{
        val file=File.createTempFile("suyan-test-",".mp4")
        try{
            file.writeBytes(bytes)
            return file.inputStream().use{Mp4Timing.audioShift(it.channel,1,video,2,audio)}
        }finally{file.delete()}
    }
    private val video=track(1,16384,32768)
    private val audio=track(2,16000,1024)
    private val movie=box("mdat",ByteArray(128))+box("moov",video+audio)

    @Test fun rawTimestampsRequireBothEdits(){
        val shift=shift(movie)
        assertEquals(1936000L,shift)
        val clip=ExportRange(7200250L,7204000L).absolute(2000000L)
        val packets=(7200000000L..7204100000L step 64000L).filter{clip.accepts(it+shift)}
        assertEquals(59,packets.size)
        assertEquals(6000L,packets.first()+shift-clip.fromUs)
    }

    @Test fun noDoubleCorrectionAndNoGuessingIntentionalOffsets(){
        assertEquals(0L,shift(movie,0))
        assertEquals(0L,shift(movie,2000000L,-64000L))
        assertEquals(0L,shift(movie,2500000L))
        assertEquals(0L,shift(box("moov",video+track(2,44100,1024,count=2))))
        assertEquals(0L,shift(box("moov",video+track(2,44100,-1))))
        assertEquals(0L,shift(box("moov",video+track(2,0,1024))))
    }

    @Test fun accepts64BitEditsWithDifferentTimescales(){
        val bytes=box("moov",track(2,44100,1024,wide=true)+track(1,10240,4096,wide=true))
        assertEquals(376781L,shift(bytes,400000))
    }

    @Test fun malformedOrUnrelatedDataKeepsTheExtractorClock(){
        assertEquals(0L,shift(movie.copyOf(movie.size-1)))
        assertEquals(0L,shift(word(1)+"moov".toByteArray()+ByteArray(8){-1}))
        assertEquals(0L,shift(box("moov",video+audio+audio)))
        assertEquals(0L,shift("unrelated".toByteArray()))
    }
}
