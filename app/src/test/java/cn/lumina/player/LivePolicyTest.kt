package cn.lumina.player

import java.nio.ByteBuffer
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class LivePolicyTest {
    private val screen=Box(0,0,1440,3200)
    private val safe=Box(0,92,1440,3048)
    @Test fun onlyExplicitAppModesUseTheLayer(){
        assertEquals(setOf(Sharing.IN_PLACE,Sharing.ROOT_PRIORITY),Sharing.entries.filter{it.inPlace}.toSet())
        assertTrue(Sharing.entries.filter{it.inPlace}.all{it.appOnly && !it.framed})
    }
    @Test fun nativeK70CaptureBeforeCropping(){
        val roi=Box(0,900,1440,810)
        val input=CaptureInput(1440,3200,roi,true)
        assertEquals(1440,input.bufferW)
        assertEquals(3200,input.bufferH)
        assertEquals(1440,input.videoW)
        assertEquals(810,input.videoH)
        assertEquals(3200,CaptureInput(3200,1440,highResolution=true).videoW)
        assertEquals(1080,CaptureInput(1080,2400,highResolution=true).videoW)
    }
    @Test fun limitLargeTasksWithoutStretch(){
        for((w,h) in listOf(4600 to 3900,6500 to 2700,3200 to 1440,512 to 512)){
            val input=CaptureInput(w,h,highResolution=true)
            assertTrue(input.bufferW*input.bufferH<=4612000)
            assertTrue(max(input.bufferW,input.bufferH)<=3200)
            assertTrue(input.bufferW<=w && input.bufferH<=h)
            assertEquals(w.toDouble()/h,input.bufferW.toDouble()/input.bufferH,.002)
        }
    }
    @Test fun unambiguousOverlayOffsetsOnly(){
        assertEquals(screen,taskBounds(screen,safe,1440,3200))
        assertEquals(safe,taskBounds(screen,safe,1440,3048))
        assertEquals(Box(0,92,1440,3108),taskBounds(screen,safe,1440,3108))
        assertEquals(Box(0,0,1440,3140),taskBounds(screen,safe,1440,3140))
        assertNull(taskBounds(screen,safe,1440,1600))
        assertNull(taskBounds(screen,Box(0,80,1440,3040),1440,3120))
        assertNull(taskBounds(screen,safe,3200,1440))
        assertEquals(Box(100,0,3010,1440),taskBounds(Box(0,0,3200,1440),Box(100,0,3010,1440),3010,1440))
    }
    @Test fun touchOpacityRespectsSystem(){
        for(limit in listOf(0f,.01f,.45f,.8f,1f)){
            assertTrue(layerOpacity(limit) in 0f..limit)
            assertTrue(layerOpacity(limit)<=.78f)
        }
        assertEquals(0f,layerOpacity(Float.NaN),0f)
    }
    @Test fun rateUsesElapsedTimeAndExpires(){
        val rate=SampleRate()
        assertNull(rate.fps(0))
        repeat(61){rate.frame(it*1000L/60)}
        assertEquals(60,rate.fps(1001))
        assertEquals(0,rate.fps(2100))
        repeat(31){rate.frame(2200+it*1000L/30)}
        assertEquals(30,rate.fps(3200))
        rate.reset()
        assertNull(rate.fps(3300))
    }
    @Test fun paceDoesNotOscillateOnIsolatedSlowFrames(){
        val p=LivePace()
        repeat(40){p.measured(20);p.measured(9)}
        assertEquals(16,p.interval)
        repeat(5){p.measured(27)}
        assertEquals(33,p.interval)
        repeat(89){p.measured(9)}
        assertEquals(33,p.interval)
        p.measured(12)
        assertEquals(16,p.interval)
    }
    private fun frame(value:Int,background:Int=0):Guide {
        val buffer=ByteBuffer.allocate(120*120*4)
        for(y in 0 until 120)for(x in 0 until 120)
            buffer.put((y*120+x)*4+1,(if(x in 30..89 && y in 30..89)value else background).toByte())
        return Guide.from(buffer,120,120)
    }
    private val face=Box(10,10,20,20)
    @Test fun staticHeadshotsAndMovingUiDoNotTrigger(){
        val motion=LiveMotion()
        repeat(20){assertFalse(motion.moving(frame(100+it%3,10*it),face,40L*it))}
        assertFalse(motion.moving(frame(120),face,820))
        assertFalse(motion.moving(frame(130),face,1720))
    }
    @Test fun playsThroughShortHoldsAndClearsOnCut(){
        val motion=LiveMotion()
        assertFalse(motion.moving(frame(80),face,0))
        assertFalse(motion.moving(frame(90),face,40))
        val image=frame(100)
        assertTrue(motion.moving(image,face,80))
        assertTrue(motion.moving(image,face,270))
        assertTrue(motion.moving(frame(100),face,450))
        assertFalse(motion.moving(frame(244),face,500))
        assertFalse(motion.moving(frame(237),face,540))
        assertTrue(motion.moving(frame(230),face,580))
        motion.reset()
        assertFalse(motion.moving(frame(220),face,620))
    }
    @Test fun stalePortraitExpires(){
        val motion=LiveMotion()
        repeat(3){motion.moving(frame(100+it*6),face,it*45L)}
        assertTrue(motion.moving(frame(112),face,400))
        assertFalse(motion.moving(frame(112),face,950))
    }
    @Test fun rotatedFaceScissorMatchesShaderDomain(){
        val pose=FloatArray(32)
        assertNull(faceBounds(pose,0,1440,3200))
        for(k in 0..35){
            val r=Math.PI*k/18
            val u=cos(r).toFloat();val v=sin(r).toFloat()
            floatArrayOf(720f,1700f,u,v,500f,345f).copyInto(pose)
            val b=faceBounds(pose,1,1440,3200)!!
            assertTrue(b.inside(screen))
            for(x in listOf(-.83,.83))for(y in listOf(-.82,1.62)){
                val px=720+x*500*u-y*345*v
                val py=1700+x*500*v+y*345*u
                assertTrue(px>=b.x && px<b.right && py>=b.y && py<b.bottom)
            }
        }
        floatArrayOf(1400f,3200f,1f,0f,250f,200f).copyInto(pose,16)
        val both=faceBounds(pose,2,1440,3200)!!
        assertEquals(1440,both.right)
        assertEquals(3200,both.bottom)
        assertTrue(both.x<720)
    }
}
