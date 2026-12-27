package cn.lumina.player

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class SharedPoseTest {
    private val w=300
    private val h=420
    private val look=Look()
    private fun face(cx:Float=150f,cy:Float=190f,roll:Float=0f,width:Float=112f,
                     height:Float=140f,eyes:Float=66f):FloatArray {
        val a=FloatArray(956){if(it%2==0)cx/w else cy/h}
        fun point(i:Int,x:Float,y:Float){
            a[i*2]=(cx+x*cos(roll)-y*sin(roll))/w
            a[i*2+1]=(cy+x*sin(roll)+y*cos(roll))/h
        }
        point(33,-eyes/2,-22f);point(263,eyes/2,-22f)
        point(234,-width/2,0f);point(454,width/2,0f)
        point(10,0f,-height/2);point(152,0f,height/2)
        point(13,0f,28f);point(14,0f,35f)
        return a
    }
    private fun image(dx:Int=0,dy:Int=0,kind:Int=0):Guide{
        val pixels=direct(w*h*4)
        for(y in 0 until h)for(x in 0 until w){
            val u=x-dx;val v=y-dy
            val value=when(kind){
                0->128+40*sin(.121*u)+23*cos(.089*v)+30*sin(.13*(u+v))
                1->128.0
                2->128+43*cos(.24*v)+34*sin(.29*(v-u))
                else->0.0
            }
            pixels.put((y*w+x)*4+1,value.toInt().toByte())
        }
        return Guide.from(pixels,w,h)
    }
    private fun widthOf(a:FloatArray)=hypot((a[468]-a[908])*w,(a[469]-a[909])*h)

    private fun SharedPose.at(id:Int,time:Long,faces:List<Track>,w:Int,h:Int):List<Track>{
        begin(id,time)
        return frame(faces,w,h)
    }

    @Test fun briefMissFollowsCurrentPixelsAndExpires(){
        val mesh=FaceMesh(true)
        val ref=image()
        assertTrue(mesh.update(Sample(1,0,listOf(face()),guide=ref),0,w,h,look))
        val origin=mesh.pose[1]
        for(i in 1..4){
            val pts=i*33L
            val g=image(dy=i*4)
            assertTrue(mesh.update(Sample(1,pts,emptyList(),guide=g),pts,w,h,look))
            assertEquals(origin+i*4,mesh.pose[1],2f)
            assertEquals(1f,mesh.pose[13],.02f)
        }
        val missing=Sample(1,234,emptyList(),guide=image(dy=12))
        assertTrue(mesh.update(missing,234,w,h,look))
        assertTrue(mesh.pose[13] in .2f.. .8f)
        assertFalse(mesh.update(missing,345,w,h,look))
        assertEquals(0,mesh.nf)
    }
    @Test fun confirmedCutCannotReappearFromPreviousGuide(){
        for(kind in 1..3){
            val mesh=FaceMesh(true)
            val ref=image()
            assertTrue(mesh.update(Sample(1,0,listOf(face()),guide=ref),0,w,h,look))
            val missing=Sample(1,33,emptyList(),guide=image(kind=kind))
            assertFalse(mesh.update(missing,33,w,h,look))
            assertFalse(mesh.update(missing,66,w,h,look,ref))
        }
    }
    @Test fun missingWithoutPixelsAndAcrossEpochsClears(){
        val mesh=FaceMesh(true)
        val start=Sample(4,0,listOf(face()),guide=image())
        assertTrue(mesh.update(start,0,w,h,look))
        assertFalse(mesh.update(Sample(4,33,emptyList()),33,w,h,look))
        assertTrue(mesh.update(start.copy(time=66),66,w,h,look))
        assertFalse(mesh.update(Sample(5,0,emptyList(),guide=start.guide),0,w,h,look))
    }
    @Test fun noFlashOnReacquisitionOrPausedRedraw(){
        val ref=image()
        val mesh=FaceMesh(true)
        val start=Sample(1,0,listOf(face()),guide=ref)
        assertTrue(mesh.update(start,0,w,h,look))
        for(i in 1..24){
            val pts=i*33L
            val sample=start.copy(time=pts,faces=if(i%3==0)emptyList() else start.faces,guide=image())
            assertTrue(mesh.update(sample,pts,w,h,look))
            assertEquals(1f,mesh.pose[13],0f)
            val before=mesh.pose.copyOf()
            repeat(3){
                assertTrue(mesh.update(sample,pts,w,h,look))
                assertArrayEquals(before,mesh.pose,0f)
            }
        }
    }
    @Test fun rapidNodsAndRollNeverDragTheEyesOrMouth(){
        val filter=SharedPose()
        val track=Track(face(),0,null,.8f,1f)
        filter.at(2,0,listOf(track),w,h)
        var last=track
        repeat(36){n->
            val sign=if(n%2==0)1f else -1f
            val t=33L*(n+1)
            val raw=face(cy=190+sign*16,roll=sign*.24f,width=112+sign*9,height=140-sign*16)
            val input=track.copy(p=raw,seen=t,angleGain=if(sign>0).9f else .2f)
            val next=filter.at(2,t,listOf(input),w,h).single()
            for(i in listOf(33,263,13,14,4)){
                assertEquals(raw[2*i],next.p[2*i],0f)
                assertEquals(raw[2*i+1],next.p[2*i+1],0f)
            }
            assertTrue(abs(widthOf(next.p)/widthOf(last.p)-1)<.04f)
            assertTrue(abs(next.angleGain-last.angleGain)<=.116f)
            assertArrayEquals(next.p,filter.at(2,t,listOf(input),w,h).single().p,0f)
            last=next
        }
    }
    @Test fun trueZoomAndNewIdentitiesUseTheirActualSize(){
        val filter=SharedPose()
        val t=Track(face(),0,null,.9f,1f)
        filter.at(1,0,listOf(t),w,h)
        val bigger=t.copy(p=face(width=140f,height=175f,eyes=82.5f),seen=33)
        assertEquals(140f,widthOf(filter.at(1,33,listOf(bigger),w,h).single().p),.1f)
        val stranger=Track(face(width=93f),66,null,.3f,1f)
        assertSame(stranger,filter.at(1,66,listOf(stranger),w,h).single())
        assertSame(t,filter.at(2,0,listOf(t),w,h).single())
    }
    @Test fun reversedOrderNeverSharesScale(){
        val filter=SharedPose()
        val l=Track(face(cx=65f,width=88f),0,null,.2f,1f)
        val r=Track(face(cx=215f,width=120f),0,null,.9f,1f)
        filter.at(1,0,listOf(l,r),w,h)
        val sorted=filter.at(1,33,listOf(r.copy(seen=33),l.copy(seen=33)),w,h)
        assertEquals(.9f,sorted.first().angleGain,0f)
        assertEquals(88f,widthOf(sorted.last().p),.01f)
    }
    @Test fun consecutiveDetectionsCarryMotionButGapsHaveAnAbsoluteDeadline(){
        val gate=RoleGate()
        for(i in 0..4){
            val p=face(cx=110f+18*i)
            val result=gate.select(listOf(p),image(dx=i*18),i*40L,1){
                assertEquals(0,i)
                .8f
            }
            assertSame(p,result)
        }
        assertNotNull(gate.select(emptyList(),image(dx=72),175,1){error("missing")})
        assertNotNull(gate.select(emptyList(),image(dx=72),290,1){error("missing")})
        assertNull(gate.select(emptyList(),image(dx=72),316,1){error("must expire")})
    }
    @Test fun overlappingTransientDoesNotReplaceTrackAndSeparatedPeopleRemain(){
        val mesh=FaceMesh(true)
        val g=image()
        val person=face(cx=90f)
        fun draw(ms:Long,vararg people:FloatArray):Int{
            assertTrue(mesh.update(Sample(1,ms,people.toList(),guide=g),ms,w,h,look,g))
            return mesh.nf
        }
        assertEquals(1,draw(0,person))
        assertEquals(1,draw(33,face(cx=98f,cy=240f,width=70f,height=95f),person))
        assertEquals(2,draw(66,person,face(cx=220f)))
    }

    @Test fun visibleCheekStillRegistersWhenNoseLeavesFrame(){
        val p=face(cx=304f)
        val src=image()
        val dst=image(dx=3)
        val q=face(cx=307f)
        val fit=Registration.fit(p,src,dst,shared=true)!!
        assertEquals(307f,fit.points[8]*w,1f)
        assertTrue(Registration.support(p,q,src,dst)>.9f)
        assertEquals(0f,Registration.support(p,q,src,image(kind=1)),0f)
    }

    @Test fun motionHintNeedsPixelEvidenceAndCanReverse(){
        val p=face()
        val src=image()
        val prediction=Registration.fit(p,src,image(dx=54),hintX=18f)!!
        assertEquals(204f,prediction.points[8]*w,1f)
        val reverse=Registration.fit(p,src,image(dx=-6),hintX=18f)!!
        assertEquals(144f,reverse.points[8]*w,1f)
        assertSame(p,Registration.fit(p,src,image(),hintX=18f)!!.points)
    }

    @Test fun localPatchQuorumRejectsFlatAndUnrelatedFrames(){
        val p=face()
        val q=face(cx=156f)
        val src=image()
        val dst=image(dx=6)
        // Cover only one eye and cheek. The other half remains textured.
        for(y in 0 until dst.h)for(x in 0 until 50)dst.pixels[y*dst.w+x]=0
        assertTrue(Registration.localEvidence(p,q,src,dst))
        assertFalse(Registration.localEvidence(p,q,src,image(kind=1)))
        assertFalse(Registration.localEvidence(p,q,src,image(kind=2)))
        assertNotNull(Registration.recover(p,src,dst))
        assertNull(Registration.recover(p,src,image(kind=1)))
        assertNull(Registration.recover(p,src,image(kind=2)))
    }

    @Test fun skinSlotsAreUniqueAcrossCutsAndSorting(){
        val association=SkinAssociation()
        val l=face(cx=75f);val r=face(cx=220f)
        fun sample(time:Long,faces:List<FloatArray>,id:Int=1,kind:Int=0)=
            association.assign(Sample(id,time,faces,guide=image(kind=kind)))
        val a=sample(0,listOf(l,r))
        val b=sample(50,listOf(r,l))
        assertSame(a.slots[0],b.slots[1])
        assertSame(a.slots[1],b.slots[0])
        val mesh=FaceMesh(true)
        for(s in listOf(a,b)){
            assertTrue(mesh.update(s,s.time,w,h,look))
            for(i in 0 until 2){
                val t=mesh.visibleTracks[i]!!
                assertSame(a.slots[if(t.p[8]<.5f)0 else 1],t.slot)
                assertEquals(3.2f*66,mesh.features[8*i+7],.01f)
            }
        }
        val c=sample(80,listOf(l),kind=1)
        assertNotSame(a.slots[0],c.slots[0])
        val d=sample(100,listOf(l),id=2)
        assertNotSame(c.slots[0],d.slots[0])
        assertNotSame(d.slots[0],sample(500,listOf(l),id=2).slots[0])
    }

    @Test fun generalMasksExpireAndCannotReadFutureResults(){
        val slot=SkinSlot()
        val first=SkinMatte(slot,100,direct(1))
        val second=SkinMatte(slot,260,direct(1))
        slot.results=SkinResults(second,first)
        assertNull(slot.at(99))
        assertSame(first,slot.at(240))
        assertSame(second,slot.at(270))
        assertNull(slot.at(740))
        assertTrue(Enhancement.SKIN.enabled(Enhancement.DEFAULT))
        assertTrue(Enhancement.CLEAN.enabled(Enhancement.DEFAULT))
        assertFalse(Enhancement.UPSCALE.enabled(Enhancement.DEFAULT))
    }

    @Test fun lateVerifiedGapDoesNotSnapBackOrAdvanceOnRepaint(){
        val filter=SharedPose()
        val a=Track(face(),0,image(),.85f,.34f)
        filter.at(1,250,listOf(a),w,h)
        val fresh=a.copy(seen=280,strength=1f)
        val restored=filter.at(1,280,listOf(fresh),w,h).single()
        assertTrue(restored.strength in .46f.. .52f)
        assertEquals(restored.strength,filter.at(1,280,listOf(fresh),w,h).single().strength,0f)
        assertEquals(1f,filter.at(2,300,listOf(fresh),w,h).single().strength,0f)
    }

    @Test fun ambiguousCheekDoesNotDriveAnInstantZoom(){
        val q=SharedPose()
        val first=Track(face(),0,image(),.9f,1f)
        q.at(1,0,listOf(first),w,h)
        val small=first.copy(p=face(width=94f),seen=40)
        val shown=q.at(1,40,listOf(small),w,h).single()
        assertTrue(abs(widthOf(shown.p)/112-1)<.04f)
        assertEquals(small.p[66],shown.p[66],0f)
    }

    @Test fun accelerationIsEvidenceOnlyAndReversalsRemainPossible(){
        val p=face()
        val ref=image()
        val still=Registration.fit(p,ref,image(),true,hintX=6f,leadX=2f)!!
        assertSame(p,still.points)
        val moved=Registration.fit(p,ref,image(24),true,hintX=6f,leadX=2f)!!
        assertEquals(24f,(moved.points[8]-p[8])*w,1f)
        val back=Registration.fit(p,ref,image(-9),true,hintX=6f,leadX=2f)!!
        assertEquals(-9f,(back.points[8]-p[8])*w,1f)
    }

    @Test fun untexturedMissCannotReturnOnRepaintInPlayerOrSharedMode(){
        for(live in listOf(false,true)){
            val mesh=FaceMesh(live)
            val start=Sample(1,0,listOf(face()),guide=image())
            assertTrue(mesh.update(start,0,w,h,look))
            val blank=Sample(1,100,emptyList(),guide=image(kind=1))
            assertFalse(mesh.update(blank,100,w,h,look))
            assertFalse(mesh.update(blank,133,w,h,look,start.guide))
        }
    }

    @Test fun continuousEvidenceEasesTheGapWithoutExtendingItsDeadline(){
        val mesh=FaceMesh(true)
        val ref=image()
        val frame=Sample(1,0,listOf(face()),guide=ref)
        assertTrue(mesh.update(frame,0,w,h,look))
        var last=1f
        for(i in 1..10){
            val time=33L*i
            val gap=frame.copy(time=time,faces=emptyList(),guide=image())
            assertTrue(mesh.update(gap,time,w,h,look))
            val f=mesh.pose[13]
            assertTrue("time=$time, f=$f",f<=last+.0001f)
            if(i==8)assertTrue(f>.70f)
            last=f
        }
        assertFalse(mesh.update(frame.copy(time=345,faces=emptyList()),345,w,h,look))
    }

    @Test fun droppingLocalQuorumCannotCancelTheWholeBoostInOneFrame(){
        val filter=SharedPose()
        val ref=image()
        val track=Track(face(),0,ref,.9f,1f)
        filter.at(1,233,listOf(track.copy(strength=.94f)),w,h)
        filter.begin(1,266)
        val accepted=filter.project(track,266,image(),Estimate(track.p,18f,0f),true,.37f)!!
        assertTrue(accepted.strength in .64f.. .69f)
        assertNull(filter.project(track,266,image(kind=1),Estimate(track.p,18f,0f),true,.37f))
        val end=filter.project(track,266,image(),Estimate(track.p,18f,0f),true,.01f)!!
        assertTrue(end.strength<.02f)
    }

    @Test fun projectedShrinkNearLetterboxIsNotARealZoom(){
        val filter=SharedPose()
        val t=Track(face(cy=265f),0,null,.9f,1f)
        val rect=floatArrayOf(0f,.15f,1f,.85f)
        filter.begin(1,0);filter.frame(listOf(t),w,h,rect)
        val raw=face(cy=335f,width=91f,height=114f,eyes=54f)
        assertEquals(1f,clipping(raw,w,h,rect),0f)
        assertEquals(0f,clipping(raw,w,h,floatArrayOf(0f,0f,1f,1f)),0f)
        filter.begin(1,33)
        val out=filter.frame(listOf(t.copy(p=raw)),w,h,rect).single()
        assertTrue(widthOf(out.p)>107f)
        for(i in listOf(33,263,13,14,4)){
            assertEquals(raw[2*i],out.p[2*i],0f)
            assertEquals(raw[2*i+1],out.p[2*i+1],0f)
        }
    }

    @Test fun noisyJawIsDampedInCurrentRollCoordinates(){
        val filter=SharedPose()
        val t=Track(face(),0,null,.9f,1f)
        filter.at(1,0,listOf(t),w,h)
        val rotated=face(cx=160f,roll=1.55f)
        val noisy=rotated.copyOf().apply{this[2*172+1]+=5f/h}
        val out=filter.at(1,33,listOf(t.copy(seen=33,p=noisy)),w,h).single()
        assertTrue((out.p[2*172+1]-rotated[2*172+1])*h in 1f..4f)
        assertEquals(rotated[67],out.p[67],0f)
        assertEquals(112f,widthOf(out.p),.01f)
    }

    @Test fun selectedRoleDropsImmediatelyAndOnlyFadesBackAfterVerification(){
        val mesh=FaceMesh(true)
        fun frame(time:Long,id:Any?,epoch:Int=1):Float{
            val s=Sample(epoch,time,listOf(face()),match=RoleMatch(id))
            return if(mesh.update(s,time,w,h,look))mesh.pose[13] else 0f
        }
        assertEquals(1f,frame(0,Any()),0f)
        assertEquals(0f,frame(33,null),0f)
        assertEquals(0,mesh.nf)
        val role=Any()
        assertEquals(.30f,frame(66,role),.001f)
        assertEquals(.30f,frame(66,role),.001f)
        assertTrue(frame(99,role) in .4f.. .6f)
        assertEquals(1f,frame(200,role),.001f)
        assertEquals(0f,frame(233,null),0f)
        assertEquals(1f,frame(0,Any(),2),0f)
    }

    @Test fun recheckedWidthIsOnlySharedByNearbyConfirmedFramesOfSameRole(){
        val filter=RoleWidth()
        fun at(t:Long,track:Any?,width:Float,id:String="a",epoch:Int=1,x:Float=90f):Float{
            val pose=floatArrayOf(x,90f,1f,0f,width)
            filter.update(id,epoch,t,track,pose)
            return pose[4]
        }
        val next=Any()
        assertEquals(100f,at(10,Any(),100f),0f)
        val start=at(43,next,96f)
        assertTrue(start in 98f..99f)
        assertEquals(start,at(43,next,96f),0f)
        assertTrue(at(76,next,96f) in 96f..start)
        assertEquals(97f,at(109,Any(),97f,id="b"),0f)
        assertEquals(98f,at(142,Any(),98f,id="b",epoch=2),0f)
        assertEquals(99f,at(175,Any(),99f,id="b",epoch=2,x=180f),0f)
        at(208,null,99f,id="b",epoch=2,x=180f)
        assertEquals(100f,at(241,Any(),100f,id="b",epoch=2,x=180f),0f)
    }
}
