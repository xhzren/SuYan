package cn.lumina.player

import java.nio.FloatBuffer
import java.util.UUID
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class RoleLearningTest {
    private val front=ViewPose(0f,0f)
    private val left=ViewPose(-.85f,0f)
    private val right=ViewPose(.85f,0f)
    private val base=Look.from(FloatArray(Knob.entries.size){.4f})
    private fun info()=PhotoInfo(UUID.randomUUID(),640,480,120f,0)
    private fun vector(axis:Int,angle:Float=0f)=FloatArray(VECTOR_SIZE).apply{
        this[axis]=cos(angle);this[axis+1]=sin(angle)
    }
    private fun ref(pose:ViewPose=front,angle:Float=0f,axis:Int=0)=
        ReferenceFace(vector(axis,angle),FloatArray(MESH_SIZE*3),pose.category,info())
    private val role=Role("1","测试",byteArrayOf(1),listOf(ref()))
    private fun stats(pose:ViewPose=front)=TargetPhoto(info(),pose.category,
        Proportions(.78f,.75f,.18f,.22f),.55f,.012f,.1f,.20f)
    private fun measured(photo:TargetPhoto,pose:ViewPose=front,axis:Int=0,opening:Float=.1f)=
        MeasuredPhoto(photo,vector(axis),pose,opening)
    private fun pair(pose:ViewPose=front,gain:Float=.08f):PhotoPair{
        val raw=stats(pose)
        val edited=stats(pose).copy(light=raw.light+gain,texture=.004f,
            shape=raw.shape.copy(width=.72f,jaw=.7f,eyes=.20f,nose=.2f))
        return PhotoPair.learn(role,measured(raw,pose),measured(edited,pose))
    }

    @Test fun longAndShortScansStayBoundedAndAwayFromBothEnds(){
        for(duration in listOf(1L,750,7500,3600000)){
            val times=VideoSelection.times(duration)
            assertTrue(times.size in 1..96)
            assertTrue(times.all{it in 0 until duration})
            assertTrue(times.zipWithNext().all{(a,b)->b-a>=350})
        }
        assertThrows(PhotoProblem::class.java){VideoSelection.times(0)}
    }

    @Test fun qualityRejectsBlurClippingDarknessAndBlinks(){
        val xyz=FloatArray(MESH_SIZE*3)
        fun point(i:Int,x:Int,y:Int=0){xyz[3*i]=x.toFloat();xyz[3*i+1]=y.toFloat()}
        point(33,0);point(133,25);point(362,75);point(263,100)
        point(159,10,8);point(386,10,8);point(145,10);point(374,10);point(291,40)
        val p=FloatArray(MESH_SIZE*2){.5f}
        fun quality(value:Float,detail:Float)=VideoSelection.quality(PhotoFace(p,xyz),
            FloatBuffer.wrap(FloatArray(3*112*112){value+if(it%2==0)detail else -detail}))
        assertEquals(0f,quality(128f,0f),0f)
        assertEquals(0f,quality(15f,4f),0f)
        assertEquals(0f,quality(249f,4f),0f)
        assertTrue(quality(128f,5f)>0)
        point(159,10)
        assertEquals(0f,quality(128f,5f),0f)
        point(159,10,8)
        for(i in contour.take(3))p[2*i]=-1f
        assertEquals(0f,quality(128f,5f),0f)
    }

    private fun candidate(i:Int,pose:ViewPose,angle:Float,q:Float=.8f,axis:Int=0)=
        VideoCandidate(500L*i,ref(pose,angle,axis),pose,q)

    @Test fun firstPersonInACutIsNotAutomaticallyEnrolled(){
        val frames=listOf(candidate(0,front,0f,1f,4),candidate(1,left,.45f,.6f),
            candidate(2,front,0f),candidate(3,left,.48f),candidate(4,right,-.45f))
        val result=VideoSelection.select(frames,emptyList())
        assertEquals(frames[2],result.first())
        assertEquals(setOf(frames[2],frames[3],frames[4]),result.toSet())
        assertTrue(VideoSelection.select(frames.take(2),emptyList()).isEmpty())
        assertTrue(VideoSelection.select(frames,listOf(ref(axis=6))).isEmpty())
    }

    @Test fun additionsRespectRoomAndPreferNewAnglesOverMoreOfTheSame(){
        val known=List(MAX_PHOTOS-1){ref()}
        val frames=listOf(candidate(0,front,0f),candidate(1,front,.4f,.95f),
            candidate(2,right,.5f,.7f),candidate(3,left,.9f,0f))
        assertEquals(listOf(frames[2]),VideoSelection.select(frames,known))
        assertTrue(VideoSelection.select(frames,known+ref()).isEmpty())
        assertTrue(VideoSelection.select(frames.take(1),known).isEmpty())
    }

    @Test fun templateDownweightsSinglePointOutliersAndBalancesRepeatedViews(){
        val i=3*379+2
        fun changed(pose:ViewPose,z:Float)=ref(pose).also{it.xyz[i]=z}
        val a=changed(front,.10f);val b=changed(left,.11f);val c=changed(right,1.5f)
        val clean=RoleShape.fuse(listOf(a,b,c))
        assertTrue(abs(clean[i]-.105f)<.005f)
        val repeats=RoleShape.fuse(List(9){c}+listOf(b,a))
        assertArrayEquals(clean,repeats,.00001f)
        assertEquals(1.5f,c.xyz[i],0f)
        assertArrayEquals(a.xyz,RoleShape.fuse(listOf(a)),0f)
    }

    @Test fun pairChangesAreRelativeAndHaveTheCorrectSign(){
        val after=role.copy(pairs=listOf(pair())).personalize(base)
        for(knob in listOf(Knob.SLIM,Knob.JAW,Knob.EYES,Knob.NOSE,Knob.SMOOTH,Knob.LIGHT))
            assertTrue(after.values()[knob.ordinal]>base.values()[knob.ordinal])
        assertEquals(base.blush,after.blush,0f)
        assertTrue(role.copy(pairs=listOf(pair(gain=-.08f))).personalize(base).light<base.light)
        assertTrue(Controls(after,amount=0).effective.values().all{it==0f})
    }

    @Test fun referencesCannotEnableWhiteningAtZeroOrContaminateAnIsolatedSweep(){
        val trained=role.copy(targets=listOf(stats().copy(light=.82f)),pairs=listOf(pair()))
        val off=base.edit(Knob.LIGHT.ordinal,0f)
        assertEquals(0f,trained.personalize(off).light,0f)
        assertTrue(trained.personalize(off).slim>off.slim)
        for(n in listOf(0,25,50,75,100)){
            val only=Look.from(floatArrayOf(0f,n/100f))
            for(pose in listOf(left,front,right))assertEquals(only,trained.personalize(only,pose))
        }
    }

    @Test fun everyRolePlanAndPreviewUseTheSameWhiteningLevel(){
        val trained=role.copy(targets=listOf(stats()),pairs=listOf(pair()))
        for(style in PlanStyle.entries){
            val plan=BeautyPlan(style,style.baseline)
            for(n in listOf(0,25,65)){
                val draft=plan.edit(1,n)
                val saved=trained.copy(plans=RolePlans(draft))
                val preview=trained.personalize(draft.look,left)
                assertEquals(preview,saved.personalize(base,left))
                if(n==0)assertEquals(0f,preview.light,0f)
                assertEquals(preview.light*.4f,Controls(preview,amount=40).effective.light,.00001f)
            }
        }
    }

    @Test fun mismatchedPairOrUnchangedPhotoIsRejected(){
        val raw=stats()
        fun rejected(other:MeasuredPhoto){
            assertThrows(PhotoProblem::class.java){PhotoPair.learn(role,measured(raw),other)}
        }
        val edited=stats().copy(light=.66f)
        rejected(measured(edited,axis=5))
        rejected(measured(edited,left))
        rejected(measured(edited,opening=.6f))
        rejected(measured(edited.copy(info=info().copy(eyeSpan=45f))))
        rejected(measured(edited.copy(info=info().copy(missed=10))))
        rejected(measured(stats()))
        val pair=pair()
        assertThrows(PhotoProblem::class.java){
            PhotoPair.learn(role.copy(pairs=listOf(pair)),measured(pair.original),measured(pair.beauty))
        }
    }

    @Test fun poseInterpolationIsContinuousAndOppositeSideDoesNotDominate(){
        val trained=role.copy(pairs=listOf(pair(left),pair(right,-.08f)))
        assertTrue(trained.personalize(base,left).light>base.light)
        assertTrue(trained.personalize(base,right).light<base.light)
        assertEquals(base.light,trained.personalize(base,front).light,.0001f)
        val curve=(-100..100).map{trained.personalize(base,ViewPose(it/100f,0f)).light}
        assertTrue(curve.zipWithNext().all{(a,b)->abs(a-b)<.005f})
        assertEquals(trained.personalize(base,left),trained.copy(pairs=trained.pairs.reversed()).personalize(base,left))
    }

    @Test fun poseHistoryDoesNotCrossIdentityOrTimeDiscontinuities(){
        val filter=RolePoseFilter()
        val token=Any()
        assertEquals(left,filter.observe(token,10,left))
        assertEquals(left,filter.observe(token,10,right))
        assertTrue(filter.observe(token,50,right).side in -.85f..-.5f)
        assertEquals(right,filter.observe(token,1,right))
        assertEquals(left,filter.observe(token,500,left))
        assertEquals(right,filter.observe(Any(),510,right))
    }

    @Test fun removingPairsRestoresBaseWithoutChangingIdentity(){
        val trained=role.copy(pairs=listOf(pair()))
        assertSame(base,trained.copy(pairs=emptyList()).personalize(base,left))
        assertTrue(trained.personalize(base,front).slim>base.slim)
        assertTrue(trained.personalize(base,left).slim<trained.personalize(base,front).slim)
        assertEquals(0f,trained.score(vector(5)),0f)
    }

    @Test fun pairRecordsRoundTripAndDeleteBothPreviewsTogether(){
        val p=pair(left)
        val next=role.copy(pairs=listOf(p),targets=listOf(stats()))
        val book=Catalog(listOf(next),next.id)
        val bytes=RoleCodec.encode(book)
        val stored=RoleCodec.decode(bytes)
        assertEquals(listOf(p),stored.current!!.pairs)
        assertEquals(4,stored.pictures.size)
        assertEquals(1,stored.current!!.photos.size)
        assertEquals(next.personalize(base,left),stored.current!!.personalize(base,left))
        val reset=stored.save(stored.current!!.copy(pairs=emptyList()),false)
        assertEquals(2,reset.pictures.size)
        assertFalse(p.original.info.id in reset.pictures || p.beauty.info.id in reset.pictures)
        assertThrows(IllegalArgumentException::class.java){role.copy(pairs=List(MAX_PAIRS+1){p})}
        assertThrows(IllegalArgumentException::class.java){p.copy(pose=ViewPose(Float.NaN,0f))}
        assertThrows(IllegalArgumentException::class.java){RoleCodec.decode(bytes+byteArrayOf(0))}
    }

    @Test fun confirmedTurnCatchesUpFasterThanAnIsolatedPoseJump(){
        val filter=RolePoseFilter()
        val token=Any()
        val start=ViewPose(0f,0f)
        val turn=ViewPose(1f,-1f)
        filter.observe(token,0,start)
        val first=filter.observe(token,40,turn)
        assertTrue(first.side in .19f.. .22f)
        val second=filter.observe(token,80,turn)
        assertTrue(second.side-first.side>.30f)
        assertEquals(-second.side,second.pitch,1e-5f)
        assertEquals(second,filter.observe(token,80,start))
        assertEquals(start,filter.observe(Any(),120,start))
    }
}
