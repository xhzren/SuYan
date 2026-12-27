package cn.lumina.player

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class SkinMatteTest {
    private val token=Any()
    private val leftCovered=ByteBuffer.wrap(ByteArray(256*256){i->
        if(i%256<112 && i/256 in 115..145)0 else -1
    })

    @Test fun coverFollowsVideoTimeAndAffectsOneRegion(){
        val first=SkinMatte(token,100,leftCovered)
        assertEquals(0f,first.occlusion(0,99),0f)
        assertEquals(0f,first.occlusion(0,100),0f)
        assertEquals(.14f,first.occlusion(0,155),.001f)
        val next=SkinMatte(token,210,leftCovered,first)
        assertEquals(first.occlusion(0,210),next.occlusion(0,210),0f)
        assertEquals(.56f,next.occlusion(0,320),.001f)
        for(i in 1..3)assertEquals(0f,next.occlusion(i,320),0f)
        assertEquals(.28f,next.occlusion(0,590),.001f)
        assertEquals(0f,next.occlusion(0,690),0f)
        assertEquals(0,leftCovered.position())
    }

    @Test fun weakMasksAndUnrelatedTracksCannotCreateOrCarryCoverage(){
        val weak=ByteBuffer.allocate(256*256)
        val prior=SkinMatte(token,100,leftCovered)
        val fading=SkinMatte(token,210,weak,prior)
        assertTrue(fading.occlusion(0,320)<fading.occlusion(0,210))
        for(frame in listOf(SkinMatte(Any(),210,weak,prior),SkinMatte(token,50,weak,prior),
            SkinMatte(token,550,weak,prior),SkinMatte(token,100,direct(1)))){
            for(i in 0..3)assertEquals(0f,frame.occlusion(i,frame.time+130),0f)
        }
    }
}
