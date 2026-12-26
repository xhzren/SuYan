package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class AdaptiveTest {
    private val rect=floatArrayOf(0f,0f,1f,1f)
    private fun face()=FloatArray(956){.5f}.apply{
        fun point(i:Int,x:Float,y:Float){this[2*i]=x;this[2*i+1]=y}
        point(234,.14f,.5f);point(454,.86f,.5f)
        point(10,.5f,.05f);point(152,.5f,.95f)
        point(172,.22f,.72f);point(397,.78f,.72f)
        point(33,.26f,.38f);point(133,.39f,.38f)
        point(362,.61f,.38f);point(263,.74f,.38f)
        point(1,.5f,.55f);point(98,.42f,.55f);point(327,.58f,.55f)
        point(61,.39f,.67f);point(291,.61f,.67f)
    }
    private fun xyz(p:FloatArray)=FloatArray(3*MESH_SIZE){if(it%3==2)0f else p[it/3*2+it%3]*400}
    private fun observe(p:FloatArray,t:Long=0,prev:FaceTemplate?=null)=
        FaceTemplate.observe(p,400,400,t,prev,rect)
    private val photo=ReferenceFace(FloatArray(VECTOR_SIZE){if(it==0)1f else 0f},
        RoleShape.canonical(xyz(face())),ViewKind.FRONT,info())
    private fun info()=PhotoInfo(UUID.randomUUID(),400,400,192f,0)
    private val role=Role("one","甲",byteArrayOf(1),listOf(photo))
    private fun target()=TargetPhoto.measure(info(),ViewKind.FRONT,photo.xyz,
        PhotoFace(face(),xyz(face()))){_,_->0xffd8a183.toInt()}

    @Test fun rollingAndBlinkingDoNotChangeProportions(){
        val p=face()
        val shape=observe(p).shape!!
        assertEquals(.80f,shape.width,.0001f)
        p[159*2+1]=.39f
        val rotated=FloatArray(p.size){if(it%2==0)1-p[it+1] else p[it-1]}
        assertArrayEquals(shape.gains(true,true),observe(rotated).shape!!.gains(true,true),.00001f)
        assertArrayEquals(shape.gains(true,true),Proportions.photo(photo.xyz)!!.gains(true,true),.00001f)
    }
    @Test fun incompleteObservationsDoNotTeachOrCrossSeeks(){
        val front=observe(face(),100)
        for(bad in listOf(face().apply{this[2]=.75f},face().apply{this[20]=-.1f},
            face().apply{this[27]=.45f;this[29]=.69f})){
            assertNull(observe(bad).shape)
            assertSame(front.shape,observe(bad,140,front).shape)
            assertNull(observe(bad,99,front).shape)
            assertNull(observe(bad,360,front).shape)
        }
        assertSame(front,observe(face(),100,front))
        val wider=face().apply{this[468]=.06f;this[908]=.94f}
        assertTrue(observe(wider,133,front).shape!!.width in .801f.. .81f)
    }
    @Test fun boundedGainsAndOptOut(){
        val p=Proportions(.5f,1.15f,.355f,.09f)
        assertArrayEquals(FloatArray(4){1f},p.gains(false,false),0f)
        assertTrue(p.gains(true,true).all{it in .54f..1.18f})
        assertTrue(p.gains(true,true)[2]<p.gains(true,false)[2])
        assertFalse(Enhancement.UPSCALE.enabled(Enhancement.DEFAULT))
    }
    @Test fun noTargetKeepsTheFullLookAndAdjustmentsAreLocal(){
        val base=Look()
        assertSame(base,role.personalize(base))
        val other=role.copy(id="two",tuning=RoleTuning(listOf(-50,50,0,0,0,0)))
        val look=other.personalize(base)
        assertEquals((base.smooth-.5f).coerceAtLeast(0f),look.smooth,.0001f)
        assertEquals((base.light+.5f).coerceAtMost(1f),look.light,.0001f)
        assertSame(base,role.personalize(base))
        assertTrue(Controls(look,amount=0).effective.values().all{it==0f})
    }
    @Test fun targetMeasurementsAreOptionalAndBounded(){
        val t=target()
        assertEquals(0f,t.texture,.00001f)
        assertEquals(0f,t.contrast,.00001f)
        assertEquals(55f/255f,t.warmth,.0001f)
        val base=Look.from(FloatArray(30){.45f})
        val aim=t.copy(shape=t.shape.copy(width=.6f,eyes=.27f))
        fun adjust(vararg levels:Int)=RoleTuning(guidance=levels.toList()).apply(base,role.photos,listOf(aim))
        assertSame(base,adjust(0,0,0,0))
        assertEquals(.69f,adjust(100,0,0,0).slim,.0001f)
        assertEquals(.69f,adjust(0,100,0,0).eyes,.0001f)
        assertEquals(.73f,adjust(0,0,100,0).smooth,.0001f)
        assertEquals(base.light,adjust(100,100,100,0).light,0f)
        assertTrue(adjust(0,0,0,100).light>base.light)
        assertThrows(PhotoProblem::class.java){
            TargetPhoto.measure(info(),ViewKind.FRONT,photo.xyz,PhotoFace(face(),xyz(face()))){_,_->0}
        }
    }
    @Test fun v4RoundTripDoesNotEnrollTargets(){
        val target=target()
        val tuning=RoleTuning(listOf(-50,50,-12,25,0,12),listOf(100,0,36,70))
        val next=role.copy(tuning=tuning,targets=listOf(target))
        val book=Catalog(listOf(next),next.id)
        val bytes=RoleCodec.encode(book)
        val v4=bytes.copyOf(bytes.size-1).apply{this[3]=4}
        val legacy=RoleCodec.decode(v4)
        assertEquals(listOf(target),legacy.current!!.targets)
        assertEquals(tuning,legacy.current!!.tuning)
        val copy=RoleCodec.decode(RoleCodec.encode(legacy))
        assertEquals(book.pictures,copy.pictures)
        assertEquals(2,book.pictures.size)
        val current=copy.current!!
        assertEquals(1,current.photos.size)
        assertEquals(tuning,current.tuning)
        assertEquals(listOf(target),current.targets)
        assertEquals(1f,current.score(photo.vector),.0001f)
        assertEquals(1,copy.save(current.copy(targets=emptyList()),false).pictures.size)
        assertTrue(copy.remove(current).pictures.isEmpty())
        assertThrows(IllegalArgumentException::class.java){next.copy(targets=List(4){target})}
        assertThrows(IllegalArgumentException::class.java){target.copy(light=Float.NaN)}
        assertThrows(IllegalArgumentException::class.java){tuning.copy(guidance=listOf(0,0,0,101))}
    }

    @Test fun videoSearchRetriesWholeFramesAndProjectsBack(){
        val scan=VideoFaceSearch()
        val raw=xyz(face()).map{it/400f}.toFloatArray()
        val calls=mutableListOf<Int>()
        fun detect()=scan.find(400,400){v->
            assertEquals(PhotoView(0,0,400,400,v.angle),v)
            calls+=v.angle
            if(v.angle==90)listOf(raw) else emptyList()
        }
        val hit=detect()
        assertEquals(listOf(0,180,-90,90),calls)
        assertEquals(.38f,hit.p[66],.0001f)
        assertEquals(.74f,hit.p[67],.0001f)
        calls.clear()
        detect()
        assertEquals(listOf(0,90),calls)
        calls.clear()
        assertThrows(PhotoProblem::class.java){
            scan.find(400,400){v->calls+=v.angle;listOf(raw,raw)}
        }
        assertEquals(listOf(0),calls)
        calls.clear()
        assertThrows(PhotoProblem::class.java){
            scan.find(400,400){v->calls+=v.angle;emptyList()}
        }
        assertEquals(setOf(0,90,-90,180),calls.toSet())
        assertEquals(4,calls.size)
    }

    @Test fun lightingPairPreservesTargetShapeAndTexture(){
        val base=Look.from(FloatArray(Knob.entries.size){.4f})
        val raw=target()
        val aim=raw.copy(shape=raw.shape.copy(width=.60f,eyes=.27f))
        val only=role.copy(targets=listOf(aim))
        val front=ViewPose(0f,0f)
        val lighting=PhotoPair(raw,raw.copy(info=info(),light=raw.light+.08f),front)
        val before=only.personalize(base)
        assertTrue(before.slim>base.slim)
        val after=only.copy(pairs=listOf(lighting)).personalize(base)
        for(i in Knob.entries)if(i!=Knob.LIGHT)
            assertEquals(i.name,before.values()[i.ordinal],after.values()[i.ordinal],.00001f)
        assertEquals(base.light+.08f*1.8f*.50f,after.light,.0001f)
        val shape=PhotoPair(raw,raw.copy(info=info(),shape=aim.shape),front)
        val mixed=only.copy(pairs=listOf(shape,lighting)).personalize(base)
        assertEquals(after.light,mixed.light,.00001f)
        assertEquals(only.copy(pairs=listOf(shape)).personalize(base).slim,mixed.slim,.00001f)
        assertEquals(after,only.copy(pairs=listOf(lighting)).copy().personalize(base))
    }

    @Test fun warmthAndContrastArePartOfPairEquality(){
        val raw=target()
        fun measure(t:TargetPhoto)=MeasuredPhoto(t,photo.vector,ViewPose(0f,0f),.05f)
        val warm=raw.copy(info=info(),warmth=.20f)
        val learned=PhotoPair.learn(role,measure(raw),measure(warm))
        val next=role.copy(pairs=listOf(learned))
        assertThrows(PhotoProblem::class.java){PhotoPair.learn(next,measure(raw),measure(warm))}
        PhotoPair.learn(next,measure(raw),measure(warm.copy(info=info(),warmth=.16f)))
        PhotoPair.learn(next,measure(raw),measure(warm.copy(info=info(),contrast=.35f)))
    }

    @Test fun invertedHintNeedsFreshEvidenceAndCannotCrossBackToUpright(){
        val scan=VideoFaceSearch()
        val raw=xyz(face()).map{it/400f}.toFloatArray()
        fun rotated(clockwise:Boolean)=raw.copyOf().apply{
            for(i in indices step 3){
                this[i]=if(clockwise)1f-raw[i+1] else raw[i+1]
                this[i+1]=if(clockwise)raw[i] else 1f-raw[i]
            }
        }
        val first=scan.find(400,400){if(it.angle==180)listOf(raw) else emptyList()}
        assertTrue(first.x(263)<first.x(33))
        val confirmed=scan.find(400,400){listOf(if(it.angle==90)rotated(false) else raw)}
        assertArrayEquals(first.p,confirmed.p,.00001f)
        val back=scan.find(400,400){listOf(if(it.angle==90)rotated(true) else raw)}
        assertArrayEquals(face().copyOf(MESH_SIZE*2),back.p,.00001f)
        scan.find(400,400){assertEquals(0,it.angle);listOf(raw)}
    }
}
