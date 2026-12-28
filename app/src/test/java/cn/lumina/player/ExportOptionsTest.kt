package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class ExportOptionsTest {
    @Test fun longVideoKeepsMillisecondEdgesOnOriginalTimeline(){
        val range=ExportRange.parse("02:00:00.250","120:30",8000000L)!!
        assertEquals(29750L,range.length)
        val media=range.absolute(23000L)
        assertEquals(7200273000L,media.fromUs)
        assertFalse(media.accepts(media.fromUs-1))
        assertTrue(media.accepts(media.fromUs))
        assertTrue(media.accepts(media.untilUs-1))
        assertFalse(media.accepts(media.untilUs))
        assertEquals(29750000L,media.durationUs)
    }

    @Test fun badRangesNeverBecomeFullExport(){
        for(text in listOf("", "0:60","10.001","15","99:00:00"))
            assertNull(ExportRange.parse("1",text,10000))
        assertNull(ExportRange.parse("3","2",10000))
        assertNull(ExportRange.parse("5","5",10000))
        assertNull(ExportRange.parse("-1","5",10000))
        assertThrows(IllegalArgumentException::class.java){ExportRange(0,Long.MAX_VALUE)}
    }

    @Test fun shortcutsSlideInwardAndNeverExtendShortMovies(){
        assertEquals(ExportRange(0,10000),ExportRange.around(100,48000,10000))
        assertEquals(ExportRange(18000,48000),ExportRange.around(48000,48000,30000))
        assertEquals(ExportRange(0,8000),ExportRange.around(200,8000,60000))
        assertEquals(ExportRange(7170000,7230000),ExportRange.around(7200000,9000000,60000))
    }

    @Test fun previewStaysInSelectedInterval(){
        assertEquals(ExportRange(100,250),ExportRange(100,250).preview())
        assertEquals(ExportRange(5500,10500),ExportRange(5500,99999).preview())
        assertEquals(ExportRange(95000,100000),ExportRange.around(99999,100000,5000))
    }

    @Test fun partialPcmBlocksAreTrimmedAtWholeSamples(){
        val clip=MediaInterval(110000,120001)
        fun index(us:Long,buffer:Long)=clip.pcmIndex(us,buffer,48000,1024)
        assertEquals(480,index(clip.fromUs,100000))
        assertEquals(961,index(clip.untilUs,100000))
        assertEquals(1024,index(clip.fromUs,0))
        assertEquals(0,index(clip.untilUs,130000))
        assertEquals(441,clip.pcmIndex(110000,100000,44100,1024))
    }

    @Test fun limitsApplyToBothPanesWithoutUpscaling(){
        fun plan(size:ExportSize,mode:ExportMode=ExportMode.BEAUTY)=
            ExportPlan(mode,Controls(Look()),.42f,0,Catalog(),ExportOptions(size=size))
        val hd=plan(ExportSize.HD)
        assertEquals(VideoSizePx(720,1280,720,1280),hd.layout(3840,2160,90,2,2){_,_->true})
        val original=plan(ExportSize.SOURCE)
        assertEquals(VideoSizePx(3840,2160,3840,2160),original.layout(3840,2160,0,2,2){_,_->true})
        assertEquals(VideoSizePx(360,640,360,640),original.layout(360,640,0,2,2){_,_->true})
        val dual=plan(ExportSize.HD,ExportMode.DUAL).layout(1920,1080,0,2,2){_,_->true}
        assertTrue(dual.stacked)
        assertTrue(dual.h<=1280 && dual.w<=720)
        val limited=original.layout(3840,2160,0,8,8){w,h->w<=1920 && h<=1080}
        assertEquals(1920,limited.w)
        assertEquals(1080,limited.h)
    }

    @Test fun qualityCodecAndAudioAffectEstimatesWithoutOverflow(){
        val options=ExportOptions()
        val rates=ExportQuality.entries.map{options.copy(quality=it).bitrate(1920,1080,30)}
        assertTrue(rates.zipWithNext().all{(a,b)->b>a})
        assertTrue(options.copy(codec=ExportCodec.HEVC).bitrate(1920,1080,30)<rates[1])
        assertEquals(10915200000L,options.estimatedBytes(12000000,7200000,128000))
        assertEquals("10.92 GB",fileAmount(10915200000L))
        assertEquals(120000000,options.copy(quality=ExportQuality.BEST).bitrate(3840,2160,120))
    }

    @Test fun progressUsesMediaTimeAndDoesNotClaimSuccessBeforeMuxing(){
        val stats=ExportStats(VideoSizePx(1280,720,1280,720),5000000,100,5000,2000000,10000000)
        assertEquals(20,stats.percent)
        assertEquals(20000L,stats.remainingMs)
        assertEquals("20.0 帧/秒",stats.speed())
        assertNull(stats.copy(positionUs=0).remainingMs)
        assertNull(stats.copy(frames=1).remainingMs)
        assertEquals(-1,stats.copy(durationUs=0).percent)
        assertEquals(99,stats.copy(positionUs=11000000).percent)
    }
}
