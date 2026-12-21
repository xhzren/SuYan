package cn.lumina.player

import org.junit.Assert.*
import org.junit.Test

class PhotoSearchTest {
    private val full=PhotoView(0,0,400,400)
    private fun face()=FloatArray(3*MESH_SIZE){if(it%3==2).08f else .5f}.apply{
        fun at(i:Int,x:Float,y:Float){this[3*i]=x;this[3*i+1]=y}
        at(33,.35f,.35f);at(133,.43f,.35f);at(263,.65f,.35f);at(362,.57f,.35f)
        at(10,.5f,.14f);at(152,.5f,.85f);at(234,.25f,.5f);at(454,.75f,.5f)
        at(61,.4f,.61f);at(291,.6f,.61f)
    }
    @Test fun originalSingleShotKeepsFastPath(){
        var count=0
        val f=PhotoSearch.find(400,400){count++;assertEquals(full,it);listOf(face())}
        assertEquals(1,count)
        assertEquals(120f,f.distance(33,263),.001f)
    }
    @Test fun rotationInvertsBothAxesAndNormalizesDepthInNonSquareCrops(){
        for((angle,xy) in listOf(0 to (.35f to .35f),90 to (.35f to .65f),
            -90 to (.65f to .35f),180 to (.65f to .65f))){
            val f=PhotoView(70,30,410,270,angle).project(face(),600,400)
            assertEquals(70+xy.first*410,f.x(33),.001f)
            assertEquals(30+xy.second*270,f.y(33),.001f)
            assertEquals(.08f*(if(angle%180==0)410 else 270),f.xyz[101],.001f)
        }
    }
    @Test fun canFindRotatedPhotoOffCentreWithoutMirroring(){
        val found=PhotoSearch.find(960,432){
            if(it.angle==90 && it.width==432 && it.left==24)listOf(face()) else emptyList()
        }
        assertEquals(.25f,found.p[2],.0001f)
        assertEquals(.5f,found.p[3],.0001f)
        assertTrue(found.p[67]>found.p[527])
        assertNotNull(FaceCrop.align(found.p,960,432))
        assertTrue(RoleShape.canonical(found.xyz).all{it.isFinite()})
    }
    @Test fun smallForeheadCropIsAllowedButSevereClippingAndMissingFeaturesAreNot(){
        val raw=face()
        for(i in listOf(10,338,297,332,103,67,109))raw[3*i+1]=-.05f
        assertNull(full.project(raw,400,400).problem(400,400))
        raw[3*10+1]=-.4f
        assertTrue(full.project(raw,400,400).problem(400,400)!!.contains("裁切"))
        val cut=face().apply{this[3*61]=1.01f}
        assertTrue(full.project(cut,400,400).problem(400,400)!!.contains("嘴角"))
        val broken=face().apply{this[3*4]=Float.NaN}
        assertNotNull(full.project(broken,400,400).problem(400,400))
    }
    @Test fun sizeUsesSourcePixelsAndAllowsForeshortening(){
        fun check(side:Int)=PhotoView(0,0,side,side).project(face(),400,400).problem(400,400)
        assertTrue(check(60)!!.contains("像素"))
        assertTrue(check(100)!!.contains("像素"))
        val raw=face().apply{
            this[33*3]=.40f;this[263*3]=.60f
        }
        assertNull(PhotoView(0,0,140,140).project(raw,140,140).problem(140,140))
    }
    @Test fun distinctPeopleAreRejectedEvenWhenDiscoveredInSeparatePatches(){
        var calls=0
        assertThrows(PhotoProblem::class.java){PhotoSearch.find(960,432){calls++;listOf(face(),face())}}
        assertEquals(1,calls)
        val error=assertThrows(PhotoProblem::class.java){
            PhotoSearch.find(960,432){if(it.width==432)listOf(face()) else emptyList()}
        }
        assertTrue(error.message!!.contains("单人"))
    }
    @Test fun noFaceIsBoundedAndPreservesFailureType(){
        var count=0
        val problem=assertThrows(PhotoProblem::class.java){
            PhotoSearch.find(960,432){count++; emptyList()}
        }
        assertTrue(problem.message!!.contains("未检测"))
        assertEquals(16,count)
    }
    @Test fun rollDoesNotChangeViewCategory(){
        for(angle in listOf(0,90,-90,180)){
            fun category(x:Float,y:Float):ViewKind{
                val p=full.copy(angle=angle).project(face().apply{this[3]=x;this[4]=y},400,400).p
                return ViewPose.from(p,400,400).category
            }
            assertEquals(ViewKind.LEFT,category(.38f,.50f))
            assertEquals(ViewKind.RIGHT,category(.62f,.50f))
            assertEquals(ViewKind.DOWN,category(.5f,.56f))
            assertEquals(ViewKind.UP,category(.5f,.43f))
            assertEquals(ViewKind.FRONT,category(.5f,.5f))
        }
    }
}
