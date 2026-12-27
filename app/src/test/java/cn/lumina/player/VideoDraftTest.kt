package cn.lumina.player

import cn.lumina.player.RoleImport.Choice
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class VideoDraftTest {
    private fun shot(n:Int,us:Long=n*1000000L,hash:Int=n,person:Int=0):Choice{
        val v=FloatArray(VECTOR_SIZE).apply{this[person]=.8f;this[n+2]=.6f}
        val pose=ViewPose(0f,0f)
        val ref=ReferenceFace(v,FloatArray(MESH_SIZE*3),pose.category,
            PhotoInfo(UUID.randomUUID(),640,480,110f,0),
            FrameOrigin("a".repeat(64),us,hash.toString().padStart(64,'0'),.85f))
        return Choice(VideoCandidate(us/1000,ref,pose,.85f),byteArrayOf(1,n.toByte()),byteArrayOf(n.toByte()))
    }
    private fun VideoDraft.scan(vararg items:Choice):Int{
        preview(items.toList())
        return finish()
    }

    @Test fun roundsAccumulateWithoutReviewAndIgnoreTransientReplacements(){
        val draft=VideoDraft(emptyList())
        val a=shot(1);val b=shot(2);val c=shot(3)
        draft.preview(listOf(b));draft.preview(listOf(a))
        assertTrue(draft.items.isEmpty())
        assertEquals(1,draft.finish())
        draft.preview(listOf(b))
        assertEquals(listOf(a),draft.items)
        draft.preview(listOf(c))
        assertEquals(1,draft.finish())
        assertEquals(0,draft.scan())
        assertEquals(listOf(a,c),draft.items)
        assertEquals(listOf(a,c),draft.selected)
        assertTrue(draft.pending.isEmpty())
    }

    @Test fun overlappingRangesSkipSameTimestampOrImageEvenWithNewIds(){
        val draft=VideoDraft(emptyList())
        val a=shot(1);val b=shot(2)
        draft.scan(a)
        assertEquals(1,draft.scan(shot(1),shot(3,us=1000000),shot(4,hash=1),b))
        assertEquals(0,draft.scan(shot(2),shot(1)))
        assertEquals(listOf(a,b),draft.items)
        assertEquals(2,draft.selected.size)
    }

    @Test fun manualChecksSurviveMoreRoundsAndDetermineSavedCoverAndPhotos(){
        val draft=VideoDraft(emptyList())
        val a=shot(1);val b=shot(2);val c=shot(3)
        draft.scan(a,b)
        assertNull(draft.toggle(a))
        draft.scan(shot(1),c)
        assertEquals(listOf(b),draft.selected)
        assertSame(b,draft.anchor)
        assertNull(draft.toggle(c))
        val result=RoleImport.fromChoices("demo",null,draft.selected)
        assertArrayEquals(b.avatar,result.role.cover)
        assertEquals(listOf(b.candidate.ref,c.candidate.ref),result.role.photos)
        assertEquals(setOf(b.candidate.ref.info!!.id,c.candidate.ref.info!!.id),result.images.keys)
    }

    @Test fun differentPeopleStayAvailableWithoutMixingIdentities(){
        val draft=VideoDraft(emptyList())
        val a=shot(1);val b=shot(2,person=1)
        draft.scan(a);draft.scan(b)
        assertEquals(listOf(a,b),draft.items)
        assertEquals(listOf(a),draft.selected)
        assertNotNull(draft.toggle(b))
        draft.clearChecks()
        assertFalse(draft.canSave)
        assertNull(draft.toggle(b))
        assertSame(b,draft.anchor)
        assertTrue(draft.canSave)
    }

    @Test fun removingAnchorRechecksRemainingViews(){
        val draft=VideoDraft(emptyList())
        val a=shot(1);val b=shot(2);val c=shot(3)
        a.candidate.ref.vector.apply{fill(0f);this[0]=1f}
        for(item in listOf(b,c))item.candidate.ref.vector.apply{
            fill(0f);this[0]=.6f;this[1]=if(item===b).8f else -.8f
        }
        draft.scan(a,b,c)
        assertTrue(draft.canSave)
        draft.toggle(a)
        assertTrue(draft.conflict)
        assertFalse(draft.canSave)
        draft.toggle(b)
        assertTrue(draft.canSave)
    }

    @Test fun fullBasketAllowsSwappingWithoutDiscardingCandidates(){
        val draft=VideoDraft(emptyList())
        val items=(1..16).map{shot(it)}
        items.chunked(4).forEach{draft.scan(*it.toTypedArray())}
        assertEquals(items,draft.items)
        assertEquals(MAX_PHOTOS,draft.selected.size)
        assertNotNull(draft.toggle(items.last()))
        assertNull(draft.toggle(items.first()))
        assertNull(draft.toggle(items.last()))
        assertEquals(MAX_PHOTOS,draft.selected.size)
        assertTrue(draft.isChecked(items.last()))
    }

    @Test fun existingRoleKeepsItsIdentityAndOnlyUsesVacantSlots(){
        val role=Role("1","已有",byteArrayOf(3),(1 until MAX_PHOTOS).map{shot(it).candidate.ref})
        val draft=VideoDraft(role.photos)
        val a=shot(17);val b=shot(18)
        draft.scan(a);draft.scan(b)
        assertEquals(1,draft.room)
        draft.clearChecks()
        assertNull(draft.toggle(b))
        assertNull(draft.anchor)
        val result=RoleImport.fromChoices(role.name,role,draft.selected)
        assertEquals(role.photos+b.candidate.ref,result.role.photos)
        assertArrayEquals(role.cover,result.role.cover)
        assertEquals(1,result.images.size)
    }
}
