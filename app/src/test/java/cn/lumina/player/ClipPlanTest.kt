package cn.lumina.player

import java.io.*
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class ClipPlanTest {
    private val source="a".repeat(64)
    private val pose=ViewPose(.8f,0f)
    private val origin=FrameOrigin(source,7200000345L,"b".repeat(64),.86f)
    private val face=ReferenceFace(FloatArray(VECTOR_SIZE).apply{this[0]=1f},FloatArray(MESH_SIZE*3),
        pose.category,PhotoInfo(UUID.randomUUID(),640,480,125f,0),origin)

    @Test fun longVideoCapsAndGrid(){
        assertEquals(listOf(75000L,20000L,10000L),ScanDepth.entries.map{ClipPlan(0,7200000,it).step})
        for(mode in ScanDepth.entries)for(span in listOf(1L,349L,700L,12000L,7207000L,12345678L,3600000000L)){
            val plan=ClipPlan(123,123+span,mode)
            val times=plan.times()
            assertTrue(times.size in 1..mode.limit)
            assertTrue(times.all{plan.accepts(it*1000)})
            assertTrue(times.zipWithNext().all{(a,b)->b-a==plan.step})
            assertEquals(plan.end,plan.position(100000))
            assertEquals(100000,plan.tick(plan.end))
        }
    }
    @Test fun overlappingWindowsReuseTimestamps(){
        val a=ClipPlan(7200000,7210000)
        val b=ClipPlan(7203123,7213123)
        assertEquals(a.times().filter{it>=b.start},b.times().filter{it<a.end})
        assertFalse(a.accepts(7199999999))
        assertTrue(a.accepts(7200000000))
        assertTrue(a.accepts(7209999999))
        assertFalse(a.accepts(7210000000))
        assertThrows(IllegalArgumentException::class.java){ClipPlan(400,400)}
        assertThrows(IllegalArgumentException::class.java){ClipPlan(-1,10)}
    }
    @Test fun typedTimeIsNotLimitedToAClockDay(){
        assertEquals(7200250L,ClipTime.parse(" 02：00：00.25 "))
        assertEquals(7201000L,ClipTime.parse("120:01"))
        assertEquals(7201000L,ClipTime.parse("7201"))
        for(t in listOf(0L,20L,100L,7200123L,360000017L))assertEquals(t,ClipTime.parse(ClipTime.text(t,true)))
        for(s in listOf("","-1","::","02:60","2:70:10","1:2:3:4","1.3333","10.","0.2.2","1:a"))
            assertNull(s,ClipTime.parse(s))
    }
    @Test fun encryptedPayloadBindsSourceAndPresentationTime(){
        val hit=FrameAnalysis(VideoCandidate(origin.ptsUs/1000,face,pose,origin.quality),FaceRegion(.3f,.5f,124))
        val raw=SampleCodec.encode(source,origin.ptsUs,hit)
        val decoded=requireNotNull(SampleCodec.decode(raw,source,origin.ptsUs))
        assertEquals(hit.crop,decoded.crop)
        assertEquals(pose,decoded.candidate.pose)
        assertEquals(origin,decoded.candidate.ref.origin)
        assertEquals(hit.candidate.timeMs,decoded.candidate.timeMs)
        assertThrows(IllegalArgumentException::class.java){SampleCodec.decode(raw,source,0)}
        assertThrows(IllegalArgumentException::class.java){SampleCodec.decode(raw,"c".repeat(64),origin.ptsUs)}
        assertThrows(IOException::class.java){SampleCodec.decode(raw.copyOf(raw.size-1),source,origin.ptsUs)}
        assertNull(SampleCodec.decode(SampleCodec.encode(source,1,null),source,1))
    }
    @Test fun savedFramesSkipExactMatchesAcrossSelections(){
        val saved=SavedFrames(listOf(face),source)
        assertTrue(saved.saved(origin.ptsUs))
        assertTrue(saved.saved(origin.copy(ptsUs=45)))
        assertFalse(SavedFrames(listOf(face),"z".repeat(64)).saved(origin.ptsUs))
        assertFalse(saved.saved(origin.copy(ptsUs=45,digest="c".repeat(64))))
        assertFalse(SavedFrames(listOf(face.copy(origin=null)),source).saved(origin))
    }
    @Test fun suppressSameViewInSameShotButKeepOtherViewsOrPeople(){
        val saved=SavedFrames(listOf(face),source)
        val next=face.copy(origin=origin.copy(ptsUs=origin.ptsUs+500000,digest="x".repeat(64)))
        assertTrue(saved.redundant(next))
        assertFalse(saved.redundant(next.copy(view=ViewKind.FRONT)))
        assertFalse(saved.redundant(next.copy(vector=FloatArray(VECTOR_SIZE).apply{this[1]=1f})))
        assertFalse(saved.redundant(next.copy(origin=next.origin!!.copy(ptsUs=0))))
        assertFalse(SavedFrames(listOf(face),"z".repeat(64)).redundant(next))
    }
    @Test fun repeatStillsCannotOutvoteADifferentPerson(){
        val pool=VideoPool(emptyList())
        val c=VideoCandidate(7200000,face,pose,.86f)
        assertTrue(pool.add(c))
        assertFalse(pool.add(c.copy(ref=face.copy(origin=origin.copy(ptsUs=123)))))
        assertFalse(pool.add(c.copy(ref=face.copy(origin=origin.copy(digest="d".repeat(64))))))
        val other=face.copy(vector=FloatArray(VECTOR_SIZE).apply{this[1]=1f},origin=null)
        assertTrue(pool.add(c.copy(ref=other)))
        assertTrue(pool.best().isEmpty())
    }
    @Test fun roleRoundTripPreservesProvenanceAndOrdinaryPhotos(){
        val book=Catalog(listOf(Role("1","角色",byteArrayOf(1),listOf(face,face.copy(
            info=face.info!!.copy(id=UUID.randomUUID()),origin=null)))),"1")
        val refs=RoleCodec.decode(RoleCodec.encode(book)).roles.single().photos
        assertEquals(origin,refs[0].origin)
        assertNull(refs[1].origin)
    }
    @Test fun v5WithPhotoInfoHasNoExtraFrameFlag(){
        val buf=ByteArrayOutputStream()
        DataOutputStream(buf).use{out->
            RoleCodec.writeReference(out,face.copy(origin=null))
        }
        val legacy=buf.toByteArray().dropLast(1).toByteArray()
        DataInputStream(legacy.inputStream()).use{input->
            val old=RoleCodec.readReference(input,5)
            assertEquals(face.info,old.info)
            assertNull(old.origin)
            assertEquals(0,input.available())
        }
    }
}
