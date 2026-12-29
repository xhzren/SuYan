package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class RoleTest {
    private fun face(cx:Float=.5f)=FloatArray(956){if(it%2==0)cx else .45f}.apply {
        this[468]=cx-.14f;this[908]=cx+.14f
        this[21]=.23f;this[305]=.68f
        this[66]=cx-.10f;this[526]=cx+.10f
    }
    private fun image(reverse:Boolean=false):Guide {
        val pixels=direct(300*240*4)
        for(i in 0 until 300*240){
            val n=(37*i+23*(i/300))%256
            pixels.put(i*4+1,(if(reverse)255-n else n).toByte())
        }
        return Guide.from(pixels,300,240)
    }
    @Test fun onlyOneRoleAndNoAmbiguousWinner(){
        val gate=RoleGate();val g=image()
        val a=face(.25f);val b=face(.76f)
        assertSame(b,gate.select(listOf(a,b),g,0,1){if(it===a).21f else .74f})
        assertSame(b,gate.select(listOf(b,a),g,33,1){if(it===a).23f else .73f})
        assertNull(gate.select(listOf(a,b),g,66,1){if(it===a).71f else .74f})
        assertNull(gate.select(listOf(b),g,99,1){.41f})
    }
    @Test fun whiteningExcludesOnlyTheOtherFaceAndExpiresOnTheDisplayClock(){
        val gate=RoleGate();val g=image();val mesh=FaceMesh()
        val a=face(.22f);val b=face(.76f)
        val look=Look.from(floatArrayOf(0f,1f))
        fun matched(faces:List<FloatArray>,time:Long,epoch:Int=1):Sample{
            assertSame(a,gate.select(faces,g,time,epoch){if(it===a).87f else .1f})
            return Sample(epoch,time,listOf(a),guide=g,match=RoleMatch(gate.token,otherFace=gate.otherFace))
        }
        fun draw(s:Sample,time:Long=s.time):Float{
            assertTrue(mesh.update(s,time,800,600,look))
            return mesh.otherFace[4]
        }
        val first=matched(listOf(a,b),0)
        assertEquals(1f,draw(first),0f)
        assertArrayEquals(floatArrayOf(.76f,.455f,.14f,.225f,1f),mesh.otherFace,.0001f)
        assertEquals(1f,draw(matched(listOf(b,a),50)),0f)
        assertEquals(.76f,mesh.otherFace[0],.0001f)
        assertEquals(1f,draw(matched(listOf(a),220)),0f)
        val gap=matched(listOf(a),350)
        assertEquals(.5f,draw(gap),.0001f)
        assertEquals(.5f,draw(gap),.0001f)
        assertEquals(0f,draw(matched(listOf(a),450)),0f)
        assertEquals(1f,draw(matched(listOf(a,b),500)),0f)
        assertEquals(0f,draw(matched(listOf(a),510,2)),0f)
        assertEquals(1f,draw(matched(listOf(a,b),540,2)),0f)
        assertEquals(0f,draw(matched(listOf(a),10,2)),0f)
        assertEquals(1f,draw(matched(listOf(a,b),50,2)),0f)
        assertEquals(0f,draw(Sample(3,100,listOf(a,b),guide=g)),0f)
        assertTrue(mesh.otherFace.all{it==0f})
    }
    @Test fun rejectedOrReplacedRoleCannotCarryAnotherFacesBox(){
        val gate=RoleGate();val g=image();val a=face(.23f);val b=face(.76f)
        assertSame(a,gate.select(listOf(a,b),g,0,1){if(it===a).82f else .1f})
        assertNotNull(gate.otherFace)
        assertNull(gate.select(listOf(a,b),g,50,1){.7f})
        assertNull(gate.otherFace)
        assertSame(b,gate.select(listOf(b),g,90,1){.82f})
        assertNull(gate.otherFace)
    }
    @Test fun recheckAfterCutSeekOrTimeout(){
        val gate=RoleGate();val g=image();val a=face()
        fun checkFrame(time:Long,id:Int=1,guide:Guide=g,score:Float=.7f)=
            gate.select(listOf(a),guide,time,id){score}
        assertSame(a,checkFrame(0))
        assertSame(a,gate.select(listOf(a),g,40,1){fail("stable track reran model");-1f})
        assertNull(checkFrame(70,guide=image(true),score=.1f))
        assertSame(a,checkFrame(90))
        assertNull(checkFrame(120,id=2,score=.4f))
        assertSame(a,checkFrame(150))
        assertNull(checkFrame(700,score=.4f))
    }
    @Test fun clearNegativeCacheIsShortAndBoundToOneEpoch(){
        val gate=RoleGate();val g=image();val a=face()
        assertNull(gate.select(listOf(a),g,0,1){.1f})
        assertNull(gate.select(listOf(a),g,120,1){error("stable non-match reran model")})
        assertNull(gate.select(listOf(a),g,155,1){.1f})
        assertSame(a,gate.select(listOf(a),g,189,2){.72f})
    }
    @Test fun missingFaceNeedsOpticalEvidence(){
        val gate=RoleGate();val g=image()
        gate.select(listOf(face()),g,100,1){.75f}
        assertNotNull(gate.select(emptyList(),image(),145,1){error("no face")})
        assertNull(gate.select(emptyList(),image(true),170,1){error("no face")})
        gate.select(listOf(face()),g,200,1){.75f}
        assertNull(gate.select(emptyList(),image(),381,1){error("expired")})
    }
    @Test fun rejectedSampleClearsTheWholeMesh(){
        for(live in listOf(false,true)){
            val mesh=FaceMesh(live)
            val g=image()
            fun apply(ms:Long,x:Float?,token:Any?):Boolean {
                val s=Sample(1,ms,if(x==null)emptyList() else listOf(face(x)),guide=g,match=RoleMatch(token))
                return mesh.update(s,ms,800,600,Look())
            }
            val token=Any()
            assertTrue(apply(0,.25f,token))
            assertTrue(mesh.roleScale>0)
            assertTrue(apply(33,.75f,token))
            assertEquals(1,mesh.nf)
            assertFalse(apply(66,null,null))
            assertEquals(0,mesh.nf)
            assertTrue(apply(99,.25f,Any()))
            assertTrue(mesh.update(Sample(2,0,listOf(face(.25f),face(.75f))),0,800,600,Look()))
            assertEquals(2,mesh.nf)
            assertEquals(0f,mesh.roleScale,0f)
        }
    }
    @Test fun earlySegmentationDoesNotDisplaceTheDisplayedMask(){
        val token=Any()
        val first=SkinMatte(token,100,direct(1))
        val next=SkinMatte(token,235,direct(1))
        val results=SkinResults(next,first)
        assertNull(results.forFrame(token,99))
        assertSame(first,results.forFrame(token,200))
        assertSame(next,results.forFrame(token,235))
        assertEquals(0f,next.weightAt(234),0f)
        assertEquals(1f,next.weightAt(515),0f)
        assertEquals(.5f,next.weightAt(615),.0001f)
        assertNull(results.forFrame(token,715))
    }
    @Test fun maskNeverLeaksAcrossTrackChangesOrSeeks(){
        val a=SkinMatte(Any(),100,direct(1))
        val b=SkinMatte(Any(),240,direct(1))
        val results=SkinResults(b,a)
        assertSame(a,results.forFrame(a.token,210))
        assertNull(results.forFrame(b.token,210))
        assertNull(results.forFrame(null,240))
        assertNull(results.forFrame(a.token,240))
        assertSame(b,results.forFrame(b.token,240))
        val seek=SkinMatte(Any(),0,direct(1))
        assertNull(SkinResults(seek,b).forFrame(b.token,255))
        assertNull(SkinResults(b,null).forFrame(b.token,210))
    }
    private fun vector(i:Int)=FloatArray(VECTOR_SIZE){if(it==i)1f else 0f}
    private fun model():FloatArray{
        val xyz=FloatArray(3*MESH_SIZE)
        for(i in 0 until MESH_SIZE){
            xyz[3*i]=30f*cos(i.toFloat());xyz[3*i+1]=31f*sin(i.toFloat());xyz[3*i+2]=(i%17).toFloat()
        }
        fun point(i:Int,x:Float,y:Float){xyz[3*i]=x;xyz[3*i+1]=y;xyz[3*i+2]=0f}
        point(33,-25f,0f);point(263,25f,0f);point(10,0f,-31f);point(152,0f,35f)
        return xyz
    }
    @Test fun shapeRemovesCameraPoseFromReferences(){
        val xyz=model()
        val turn=FloatArray(xyz.size)
        for(i in xyz.indices step 3){
            turn[i]=100+xyz[i]*.8f+xyz[i+2]*.6f
            turn[i+1]=50+xyz[i+1]
            turn[i+2]=-xyz[i]*.6f+xyz[i+2]*.8f
        }
        assertArrayEquals(RoleShape.canonical(xyz),RoleShape.canonical(turn),.00001f)
    }
    @Test fun projectedContourResistsJitterWithoutChangingExpressions(){
        val xyz=model()
        val shape=RoleShape(RoleShape.canonical(xyz))
        val p=FloatArray(956){.5f}
        for(i in 0 until MESH_SIZE){
            p[2*i]=.5f+(.8f*xyz[3*i]+.6f*xyz[3*i+2])/160f
            p[2*i+1]=.5f+xyz[3*i+1]/120f
        }
        val jaw=p[304]
        p[304]+=.02f
        val out=shape.project(p,160,120)
        assertTrue(abs(out[304]-jaw)<.015f)
        for(i in listOf(13,14,33,263,145,468))assertEquals(p[2*i],out[2*i],0f)
    }
    @Test fun roleArchiveRestoresSelectionMultipleViewsAndRemoval(){
        val a=Role("A","角色甲",byteArrayOf(1,2),listOf(ReferenceFace(vector(0),RoleShape.canonical(model())),
            ReferenceFace(vector(1),RoleShape.canonical(model()))))
        val b=Role("B","角色乙",byteArrayOf(3),a.photos.take(1))
        val saved=Catalog().save(a,true).save(b,false)
        val copy=RoleCodec.decode(RoleCodec.encode(saved))
        val target=copy.current!!
        assertEquals("角色甲",target.name);assertArrayEquals(a.cover,target.cover)
        assertEquals(2,target.photos.size)
        assertEquals(1f,target.score(vector(1)),.0001f)
        assertEquals(0f,target.score(vector(2)),.0001f)
        val removed=copy.remove(target)
        assertNull(removed.current);assertEquals("B",removed.roles.single().id)
    }
    @Test fun previewMetadataStaysWithItsPhotoAndClearingSelectionKeepsReferences(){
        val first=PhotoInfo(java.util.UUID.randomUUID(),1280,720,130.5f,3)
        val second=PhotoInfo(java.util.UUID.randomUUID(),720,1280,71f,0)
        val a=ReferenceFace(vector(0),RoleShape.canonical(model()),ViewKind.FRONT,first)
        val b=a.copy(vector=vector(1),view=ViewKind.DOWN,info=second)
        val role=Role("a","甲",byteArrayOf(1),listOf(a,a.copy(info=null),b))
        val other=Role("b","乙",byteArrayOf(2),listOf(b.copy(info=null)))
        val stored=Catalog(listOf(role,other),"a")
        val book=RoleCodec.decode(RoleCodec.encode(stored))
        assertEquals(listOf(first,null,second),book.current!!.photos.map{it.info})
        val switched=book.copy(selected="b")
        assertEquals("乙",switched.current!!.name)
        val cleared=RoleCodec.decode(RoleCodec.encode(switched.copy(selected=null)))
        assertNull(cleared.current)
        assertEquals(2,cleared.roles.size)
        assertEquals(setOf(first.id,second.id),cleared.pictures)
        assertTrue(cleared.remove(cleared.roles.first()).pictures.isEmpty())
    }
    @Test fun invalidReferenceMeasurementsAreRejected(){
        val id=java.util.UUID.randomUUID()
        assertThrows(IllegalArgumentException::class.java){PhotoInfo(id,0,720,50f,3)}
        assertThrows(IllegalArgumentException::class.java){PhotoInfo(id,720,1280,Float.NaN,0)}
        assertThrows(IllegalArgumentException::class.java){PhotoInfo(id,720,1280,60f,37)}
    }
    @Test fun badOrMissingSelectionCannotBecomeAllFaces(){
        assertThrows(IllegalArgumentException::class.java){Catalog(selected="missing")}
        val data=RoleCodec.encode(Catalog())
        assertTrue(runCatching{RoleCodec.decode(data.copyOf(6))}.isFailure)
        assertTrue(runCatching{RoleCodec.decode(data+1.toByte())}.isFailure)
    }
    @Test fun modelSamplingUsesOrderedChannelsAndRange(){
        val rgba=direct(16)
        repeat(4){rgba.put(0).put(127).put(-1).put(-1)}
        val rgb=direct(4*256*256*3).asFloatBuffer()
        FaceCrop(0f,0f,1f,0f).sample(rgba,2,2,rgb)
        assertEquals(0f,rgb[0],0f)
        assertEquals(127f,rgb[112*112],0f)
        assertEquals(255f,rgb[2*112*112],0f)
        FaceCrop(0f,0f,1f,0f).sample(rgba,2,2,rgb,true)
        assertEquals(-1f,rgb[0],0f);assertEquals(1f,rgb[2],0f)
    }
    @Test fun oldRoleArchiveRetainsSelectionAndNewViewsRoundTrip(){
        val photo=ReferenceFace(vector(0),RoleShape.canonical(model()),ViewKind.DOWN)
        val role=Role("one","甲",byteArrayOf(42),listOf(photo))
        val encoded=RoleCodec.encode(Catalog(listOf(role),role.id))
        val version4=encoded.copyOf(encoded.size-1).apply{this[3]=4}
        assertTrue(RoleCodec.decode(version4).current!!.pairs.isEmpty())
        val version3=version4.copyOf(version4.size-11).apply{this[3]=3}
        assertEquals(ViewKind.DOWN,RoleCodec.decode(version3).current!!.photos.single().view)
        val version2=version3.copyOf(version3.size-1).apply{this[3]=2}
        val previous=RoleCodec.decode(version2).current!!
        assertEquals(ViewKind.DOWN,previous.photos.single().view)
        assertNull(previous.photos.single().info)
        val legacy=version2.copyOf(version2.size-1).apply{this[3]=1}
        val old=RoleCodec.decode(legacy).current!!
        assertEquals(role.id,old.id)
        assertEquals(ViewKind.UNKNOWN,old.photos.single().view)
        assertEquals(1f,old.score(vector(0)),0f)
        val updated=Role("one","甲",old.cover,old.photos+photo.copy(vector=vector(1)))
        val restored=RoleCodec.decode(RoleCodec.encode(Catalog(listOf(updated),updated.id))).current!!
        assertEquals(listOf(ViewKind.UNKNOWN,ViewKind.DOWN),restored.photos.map{it.view})
        assertEquals(1f,restored.score(vector(1)),0f)
        encoded[encoded.lastIndex]=99
        assertThrows(IllegalArgumentException::class.java){RoleCodec.decode(encoded)}
    }
    @Test fun fastPathNeverMovesIdentityDeadlineOrSurvivesBackwardTime(){
        val gate=RoleGate();val g=image();val a=face()
        fun frame(t:Long,score:Float)=gate.select(listOf(a),g,t,1){score}
        assertNotNull(frame(0,.7f))
        assertNotNull(frame(100,.1f))
        assertNotNull(frame(210,.1f))
        assertNull(frame(215,.1f))
        assertNotNull(frame(450,.8f))
        assertNotNull(frame(520,.1f))
        assertNull(frame(510,.1f))
    }
    @Test fun viewBlendPreservesLiveFeaturesAndInput(){
        val xyz=model()
        val ref=ReferenceFace(vector(0),RoleShape.canonical(xyz),ViewKind.FRONT)
        val left=ref.xyz.copyOf().also{it[3*379]+=.06f}
        val role=Role("a","A",byteArrayOf(1),listOf(ref,ReferenceFace(vector(1),left,ViewKind.LEFT)))
        val input=FloatArray(956){.5f}
        for(i in 0 until MESH_SIZE){
            input[2*i]=.5f+xyz[3*i]/160
            input[2*i+1]=.5f+xyz[3*i+1]/120
        }
        val original=input.copyOf()
        val out=role.project(input,160,120)
        assertArrayEquals(original,input,0f)
        for(i in listOf(13,14,33,61,133,263,468)){
            assertEquals(input[i*2],out[i*2],0f)
            assertEquals(input[i*2+1],out[i*2+1],0f)
        }
    }
    @Test fun opticalRetryRequiresIndependentScoreAndDoesNotRenewDeadline(){
        fun trial(score:Float):Pair<FloatArray?,Int>{
            val gate=RoleGate();val g=image();val a=face()
            assertSame(a,gate.select(listOf(a),g,0,1){.76f})
            assertSame(a,gate.select(listOf(a),g,100,1){error("stable")})
            var calls=0
            val answer=gate.select(listOf(a),g,230,1){if(++calls==1).31f else score}
            assertNull(gate.select(emptyList(),g,316,1){error("expired")})
            return answer to calls
        }
        assertNotNull(trial(.7f).first)
        val low=trial(.45f)
        assertNull(low.first)
        assertEquals(2,low.second)
    }
    @Test fun clearRejectionOrMultipleFacesNeverGetsOpticalRescore(){
        for(multiple in listOf(false,true)){
            val gate=RoleGate();val g=image();val a=face()
            gate.select(listOf(a),g,0,1){.8f}
            gate.select(listOf(a),g,100,1){error("stable")}
            val faces=if(multiple)listOf(a,face(.76f)) else listOf(a)
            var calls=0
            assertNull(gate.select(faces,g,230,1){calls++;if(multiple).32f else .21f})
            assertEquals(faces.size,calls)
        }
    }
    @Test fun backfillRequiresBothFeatureAndGeometryAndDoesNotConsumeAnotherSlot(){
        val old=ReferenceFace(vector(0),RoleShape.canonical(model()))
        val info=PhotoInfo(java.util.UUID.randomUUID(),640,480,80f,0)
        val replacement=old.copy(info=info,view=ViewKind.FRONT)
        val full=List(MAX_PHOTOS){old.copy(vector=vector(it))}
        assertEquals(0,full.importSlot(replacement))
        assertThrows(PhotoProblem::class.java){listOf(replacement).importSlot(replacement)}
        val changed=replacement.copy(xyz=old.xyz.copyOf().apply{this[20]+=.02f})
        assertThrows(PhotoProblem::class.java){full.importSlot(changed)}
        val another=replacement.copy(vector=vector(0).apply{this[0]=.6f;this[50]=.8f})
        assertEquals(1,listOf(old).importSlot(another))
        assertThrows(PhotoProblem::class.java){full.importSlot(another)}
        assertThrows(PhotoProblem::class.java){listOf(old).importSlot(replacement.copy(vector=vector(2)))}
    }

    @Test fun robustFitIgnoresBadTempleAndOutOfFrameAnchors(){
        val xyz=model()
        val shape=RoleShape(RoleShape.canonical(xyz))
        val p=FloatArray(956){.5f}
        for(i in 0 until MESH_SIZE){
            p[2*i]=.5f+xyz[3*i]/160
            p[2*i+1]=.5f+xyz[3*i+1]/120
        }
        val expected=p[2*172]
        p[2*172]+=.02f
        p[2*127]+=.15f
        p[2*356]=.99f
        val rect=floatArrayOf(.10f,0f,.9f,1f)
        val out=shape.project(p,160,120,ViewPose(0f,0f),rect)
        assertTrue(abs(out[2*172]-expected)<.009f)
        assertEquals(p[2*13],out[2*13],0f)
        assertEquals(p[2*263],out[2*263],0f)
        assertSame(p,shape.project(p,160,120,ViewPose(0f,0f),floatArrayOf(0f,0f,.1f,1f)))
    }
}
