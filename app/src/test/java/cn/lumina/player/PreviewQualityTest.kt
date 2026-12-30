package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class PreviewQualityTest {
    @Test fun projectionPreservesCaptureAndOutputPixelsInBothOrientations(){
        for((w,h) in listOf(1080 to 2400,1440 to 3200,3200 to 1440,3840 to 2160,1441 to 3201)){
            val input=CaptureInput(w,h)
            assertEquals(w,input.bufferW)
            assertEquals(h,input.bufferH)
            assertEquals(1f,renderScale(input.videoW,input.videoH,true),0f)
            for(fill in listOf(false,true)){
                val shown=VideoWindow().fit(w,h,input.videoW,input.videoH,fill)
                assertTrue(PreviewTouchMap(input.region,shown,input.region).direct)
                assertEquals(0f,shown.previewOffset(input.videoW),0f)
            }
        }
    }

    @Test fun largeRegionHasNoSecondReductionAndRemainsInAppCoordinates(){
        val roi=Box(31,205,1393,2901)
        val input=CaptureInput(1440,3200,roi)
        assertEquals(1393,input.videoW)
        assertEquals(2901,input.videoH)
        assertEquals(1f,renderScale(input.videoW,input.videoH,true),0f)
        val screen=Box(0,0,1440,3200)
        for(fill in listOf(false,true)){
            val crop=VideoWindow().fit(screen.w,screen.h,input.videoW,input.videoH,fill)
            val point=PreviewTouchMap(roi,crop,screen).point(crop.left+crop.width*.5f,crop.top+crop.height*.5f)!!
            assertEquals(727.5f,point.x,.001f)
            assertEquals(1655.5f,point.y,.001f)
        }
    }

    @Test fun localPlaybackAndLegacyReaderKeepTheirBudgets(){
        assertEquals(.6f,renderScale(1440,3200,false),0f)
        assertEquals(1f,renderScale(1280,720,false),0f)
        val old=CaptureInput(1440,3200,legacy=true)
        assertEquals(1440,old.bufferH)
        assertEquals(648,old.bufferW)
    }

    @Test fun onlyDeepMinificationWidensTheSamplingFootprint(){
        val view=VideoWindow()
        for(w in listOf(720,1440,1800)){
            assertEquals(0f,view.fit(w,3200,1440,3200).previewOffset(1440),0f)
        }
        assertEquals(1f,view.fit(360,800,1440,3200).previewOffset(1440),0f)
        // The visible width after a centre crop matters, not the entire movie.
        assertEquals(0f,view.fit(360,800,3200,1440,true).previewOffset(3200),0f)
    }

    @Test fun theFormerTopRightButtonAreaBelongsToTheVideo(){
        val app=Box(0,0,400,800)
        val safe=Box(0,32,400,712)
        val c=VideoWindow().fit(400,800,200,400)
        val map=PreviewTouchMap(Box(100,200,200,400),c,safe)
        val stroke=PreviewStroke(map)
        stroke.down(338f,71f,100)
        assertEquals(TouchPoint(269f,235.5f),stroke.up(338f,71f,163)!!.points.single())
    }
}
