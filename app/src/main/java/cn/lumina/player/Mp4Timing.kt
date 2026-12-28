package cn.lumina.player

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs

// Some extractors expose raw composition timestamps even when a simple
// edit list maps both tracks to presentation time zero. Only compensate
// a verified pair of single, unit-rate edits. Never guess from FPS or
// the first video timestamp alone: the source may have intentional delay.
internal object Mp4Timing {
    fun audioShift(file:FileChannel,videoId:Int,videoFirst:Long,audioId:Int,audioFirst:Long):Long {
        if(videoFirst<=0 || audioFirst!=0L || videoId<=0 || audioId<=0 || videoId==audioId)return 0
        return try {
            val reader=Reader(file)
            val moov=reader.children(Box("root",0,file.size())).firstOrNull{it.name=="moov"}?:return 0
            val tracks=reader.children(moov).filter{it.name=="trak"}.take(32).toList()
            val video=tracks.singleOrNull{reader.id(it)==videoId}?:return 0
            val audio=tracks.singleOrNull{reader.id(it)==audioId}?:return 0
            val videoEdit=reader.offset(video)
            val audioEdit=reader.offset(audio)
            if(abs(videoEdit-videoFirst)<=2L)videoEdit-audioEdit else 0L
        }catch(_:Exception){0L}
    }

    private data class Box(val name:String,val start:Long,val end:Long)

    private class Reader(private val file:FileChannel){
        private var budget=1024
        private fun read(pos:Long,n:Int,end:Long):ByteBuffer {
            require(--budget>=0 && pos>=0 && end-pos>=n)
            val buf=ByteBuffer.allocate(n)
            while(buf.hasRemaining())require(file.read(buf,pos+buf.position())>0)
            buf.flip()
            return buf
        }
        private fun ByteBuffer.u32()=int.toLong() and 0xffffffffL
        fun children(parent:Box)=sequence {
            var pos=parent.start
            while(parent.end-pos>=8){
                val header=read(pos,8,parent.end)
                val length=header.u32()
                val type=String(ByteArray(4).also{header.get(it)},Charsets.US_ASCII)
                val bytes=if(length==1L)16 else 8
                val size=when(length){
                    0L->parent.end-pos
                    1L->read(pos+8,8,parent.end).long
                    else->length
                }
                require(size>=bytes && size<=parent.end-pos)
                yield(Box(type,pos+bytes,pos+size))
                pos+=size
            }
        }

        private fun Box.child(type:String)=children(this).single{it.name==type}
        private fun Box.afterDates():Long {
            val version=read(start,1,end).get().toInt()
            require(version in 0..1)
            return read(start+if(version==1)20 else 12,4,end).u32()
        }
        fun id(track:Box)=track.child("tkhd").afterDates().toInt()
        fun offset(track:Box):Long {
            val rate=track.child("mdia").child("mdhd").afterDates()
            require(rate>0)
            val edit=track.child("edts").child("elst")
            val header=read(edit.start,8,edit.end)
            val version=header.int ushr 24
            require(version in 0..1 && header.int==1)
            val item=read(edit.start+8,if(version==1)20 else 12,edit.end)
            item.position(if(version==1)8 else 4)
            val time=if(version==1)item.long else item.int.toLong()
            require(time>=0 && time<=Long.MAX_VALUE/1000000 && item.int==0x10000)
            return time*1000000/rate
        }
    }
}
