package cn.lumina.player

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class BeautyPlanTest {
    private fun face(width:Float=.72f)=FloatArray(956){.5f}.apply{
        fun point(i:Int,x:Float,y:Float){this[2*i]=x;this[2*i+1]=y}
        point(234,.5f-width/2,.5f);point(454,.5f+width/2,.5f)
        point(10,.5f,.05f);point(152,.5f,.95f)
        point(172,.22f,.72f);point(397,.78f,.72f)
        point(33,.26f,.38f);point(133,.39f,.38f)
        point(362,.61f,.38f);point(263,.74f,.38f)
        point(1,.5f,.55f);point(98,.42f,.55f);point(327,.58f,.55f)
        point(61,.39f,.67f);point(291,.61f,.67f)
        point(151,.5f,.18f);point(50,.24f,.48f);point(280,.76f,.48f)
        point(205,.27f,.56f);point(425,.73f,.56f)
    }
    private fun xyz(p:FloatArray)=FloatArray(MESH_SIZE*3){i->if(i%3==2)0f else p[i/3*2+i%3]*400}
    private fun info()=PhotoInfo(UUID.randomUUID(),400,400,192f,0)
    private fun ref(kind:ViewKind=ViewKind.FRONT,w:Float=.72f)=ReferenceFace(
        FloatArray(VECTOR_SIZE){if(it==0)1f else 0f},RoleShape.canonical(xyz(face(w))),kind,info())
    private val skin=SkinSample(.60f,.008f,.09f,.01f,.08f,1f)
    private val photos=listOf(ref(),ref(ViewKind.LEFT),ref(ViewKind.RIGHT),ref(ViewKind.UP),ref(ViewKind.DOWN))
    private fun generate(refs:List<ReferenceFace> = photos,sample:SkinSample?=skin)=
        PlanAnalysis.generate(refs,List(refs.size){sample})
    private val choices=generate().plans
    private val origin=FrameOrigin("a".repeat(64),2_012_789,"b".repeat(64),.83f)
    private val role=Role("1","甲",byteArrayOf(1),photos)
    private val base=Look()

    @Test fun producesSixDistinctBoundedRecipesFromOrdinaryPhotos(){
        val result=generate()
        assertEquals(5,result.angles)
        assertEquals(5,result.skinCount)
        assertEquals(PlanStyle.entries,choices.map{it.style})
        assertEquals(6,choices.map{it.look}.distinct().size)
        assertTrue(choices[1].look.strength(Knob.CIRCLES)>choices[0].look.strength(Knob.CIRCLES))
        assertTrue(choices[3].look.eyes>choices[2].look.eyes)
        assertTrue(choices[4].look.detail>choices[1].look.detail)
        assertTrue(choices[5].look.smooth>choices[4].look.smooth)
        val changed=generate(photos.map{ref(it.view,.82f)},skin.copy(texture=.024f,light=.32f)).plans
        for((a,b) in choices.zip(changed)){
            assertTrue(a.look.light<b.look.light)
            assertTrue(a.look.smooth<b.look.smooth)
            assertTrue(a.look.slim<b.look.slim)
            assertTrue(a.look.detail>b.look.detail)
            assertEquals(b.style.contour,b.look.makeup.contour)
            assertTrue(b.look.strength(Knob.CONTOUR)>0f)
        }
    }
    @Test fun duplicatedSideViewDoesNotDominateAndBadFramingScalesDown(){
        val left=ref(ViewKind.LEFT,.82f)
        val few=generate(listOf(photos.first(),left))
        assertEquals(few.plans,generate(List(10){left}+photos.first()).plans)
        val side=generate(listOf(left))
        val cropped=generate(listOf(left.copy(info=info().copy(missed=11,eyeSpan=40f))))
        assertTrue(side.shapeConfidence<few.shapeConfidence)
        assertTrue(side.shapeConfidence>cropped.shapeConfidence)
        assertTrue(side.plans.first().look.slim>cropped.plans.first().look.slim)
        assertTrue(generate(photos.reversed()).plans==choices)
    }
    @Test fun missingOrDarkPreviewNeverRequiresATargetOrInvalidatesIdentity(){
        val f=PhotoFace(face(),xyz(face()))
        assertNull(SkinSample.measure(f,400,400){_,_->0})
        val result=generate(listOf(ref(ViewKind.UNKNOWN).copy(info=null)),null)
        assertEquals(0,result.skinCount)
        assertEquals(0,result.angles)
        result.plans.forEach{assertEquals(it.style.baseline.take(6),it.levels.take(6))}
        val bad=generate(listOf(ref().copy(xyz=FloatArray(MESH_SIZE*3))),null)
        assertEquals(0f,bad.shapeConfidence,0f)
        assertSame(base,role.personalize(base))
    }
    @Test fun reanalysisRequiresTheSameFaceAsThatReference(){
        val a=photos.first()
        assertTrue(a.acceptsSkin(a.vector))
        assertFalse(a.acceptsSkin(FloatArray(VECTOR_SIZE){if(it==1)1f else 0f}))
        assertFalse(a.acceptsSkin(FloatArray(VECTOR_SIZE){Float.NaN}))
        assertFalse(a.acceptsSkin(floatArrayOf(1f)))
    }
    @Test fun foreheadAndCheeksContributeToLuminanceTextureAndColorSpread(){
        val f=PhotoFace(face(),xyz(face()))
        val flat=SkinSample.measure(f,400,400){_,_->0xffb18d79.toInt()}!!
        val mixed=SkinSample.measure(f,400,400){x,y->
            if(y<120)0xff625046.toInt()
            else if((x+y)%2==0)0xffbd907c.toInt() else 0xffb18873.toInt()
        }!!
        assertTrue(mixed.texture>flat.texture)
        assertTrue(mixed.spread>flat.spread)
        assertTrue(mixed.contrast>flat.contrast)
        assertTrue(mixed.confidence<flat.confidence)
    }
    @Test fun encryptedPayloadRoundTripRetainsSelectionFavoritesAndIndependentEdits(){
        val original=choices[1]
        val edited=original.edit(0,37)
        val collection=RolePlans(edited).toggle(original).toggle(edited)
        val enriched=role.copy(plans=collection,photos=photos+ref().copy(origin=origin))
        val book=Catalog(listOf(enriched,role.copy(id="2")),role.id)
        val bytes=RoleCodec.encode(book)
        assertEquals(7,bytes[3].toInt())
        val loaded=RoleCodec.decode(bytes)
        assertEquals(collection,loaded.current!!.plans)
        assertEquals(origin,loaded.current!!.photos.last().origin)
        assertEquals(edited.look,loaded.current!!.personalize(base))
        assertEquals(collection,loaded.current!!.copy(photos=photos).plans)
        assertEquals(book.pictures,loaded.pictures)
        assertTrue(loaded.roles.last().plans.empty)
        assertNull(loaded.copy(selected=null).current)
        assertEquals(original,collection.toggle(edited).favorites.single())
        assertEquals(edited,collection.toggle(edited).active)
        assertSame(base,role.copy(plans=collection.pause()).personalize(base))
        assertEquals(6,RoleCodec.encode(book.save(enriched.copy(plans=RolePlans()),false))[3].toInt())
        assertEquals(5,RoleCodec.encode(Catalog(listOf(role)))[3].toInt())
    }
    @Test fun pausingRestoresGeneralStyleAndRetainsTheLastEditedPlan(){
        val prior=choices[1].edit(0,38)
        val paused=role.copy(plans=RolePlans().use(prior).pause())
        val restored=RoleCodec.decode(RoleCodec.encode(Catalog(listOf(paused),paused.id))).current!!
        assertNull(restored.plans.active)
        assertSame(base,restored.personalize(base))
        assertEquals(prior,restored.plans.selected)
        assertEquals(prior,restored.plans.use(prior).active)
    }
    @Test fun corruptOrExcessiveValuesAreRejected(){
        val p=choices.first()
        assertThrows(IllegalArgumentException::class.java){p.edit(0,101)}
        assertThrows(IllegalArgumentException::class.java){p.edit(6,-1)}
        assertThrows(IllegalArgumentException::class.java){RolePlans(null,listOf(p,p))}
        assertThrows(IllegalArgumentException::class.java){RolePlans(null,List(13){p.edit(0,it)})}
        val bytes=RoleCodec.encode(Catalog(listOf(role.copy(plans=RolePlans().toggle(p)))))
        bytes[bytes.lastIndex]=127
        assertThrows(IllegalArgumentException::class.java){RoleCodec.decode(bytes)}
    }
    @Test fun storedPlanStillRespectsPairsTargetsAndZeroStrength(){
        val selected=choices.first()
        val t=TargetPhoto(info(),ViewKind.FRONT,Proportions(.78f,.78f,.19f,.21f),.61f,.01f,.1f,.2f)
        val pair=PhotoPair(t,t.copy(info=info(),light=.8f),ViewPose(0f,0f))
        val custom=role.copy(plans=RolePlans(selected),targets=listOf(t),pairs=listOf(pair))
        val actual=custom.personalize(base)
        assertEquals(custom.copy(plans=RolePlans()).personalize(selected.look),actual)
        assertTrue(actual.light>selected.look.light)
        assertTrue(actual.smooth>selected.look.smooth)
        assertEquals(selected.look.detail,actual.detail,0f)
        assertTrue(Controls(actual,amount=0).effective.values().all{it==0f})
    }
    @Test fun oldSlidersCannotOverrideTheDraftOrSavedPlanAfterUpgrade(){
        val t=TargetPhoto(info(),ViewKind.FRONT,Proportions(.78f,.78f,.19f,.21f),.61f,.01f,.1f,.2f)
        val pair=PhotoPair(t,t.copy(info=info(),light=.8f),ViewPose(0f,0f))
        val plan=choices.first().edit(3,27)
        val saved=role.copy(plans=RolePlans(plan).toggle(choices.last()),targets=listOf(t),pairs=listOf(pair))
        val book=Catalog(listOf(saved,role.copy(id="2")),saved.id)
        val canonical=RoleCodec.encode(book)
        val bytes=canonical.copyOf()
        val start=java.io.DataInputStream(bytes.inputStream()).use{d->
            val version=d.readInt()
            d.readUTF();d.readInt() // selection, role count
            d.readUTF();d.readUTF();d.skipBytes(d.readInt()) // first role and cover
            repeat(d.readInt()){RoleCodec.readReference(d,version)}
            bytes.size-d.available()
        }
        // Old custom offsets and all four reference sliders disabled.
        byteArrayOf(-50,50,-12,25,0,12,0,0,0,0).copyInto(bytes,start)
        val loaded=RoleCodec.decode(bytes)
        val current=loaded.current!!
        assertEquals(saved.plans,current.plans)
        assertEquals(book.pictures,loaded.pictures)
        assertEquals(saved.personalize(base),current.personalize(base))
        assertEquals(saved.personalize(base),current.copy(plans=RolePlans()).personalize(plan.look))
        assertSame(base,loaded.roles.last().personalize(base))
        assertArrayEquals(canonical,RoleCodec.encode(loaded))
        bytes[start+9]=101
        assertThrows(IllegalArgumentException::class.java){RoleCodec.decode(bytes)}
    }
    @Test fun planDoesNotAmplifyAdaptiveFitOrChangeTrackingInSplitView(){
        val a=choices.first().look
        val mesh=FaceMesh()
        val s=Sample(1,0,listOf(face()))
        assertTrue(mesh.update(s,0,400,400,a))
        assertTrue(mesh.adaptive[0]>1f)
        assertTrue(mesh.update(s,0,400,400,a,null,true))
        assertEquals(1f,mesh.adaptive[0],0f)
        val pose=mesh.pose.copyOf()
        val track=mesh.visibleTracks.first()
        mesh.setStrengths(choices.last().look)
        assertTrue(mesh.pose[6]>pose[6])
        mesh.setStrengths(a)
        assertArrayEquals(pose,mesh.pose,0f)
        assertSame(track,mesh.visibleTracks.first())
        assertTrue(mesh.update(s,0,400,400,a))
        assertTrue(mesh.adaptive[0]>1f)
    }
    @Test fun clipRangeIncludesTheSelectedFrameAndStaysInsideTheVideo(){
        for(ms in listOf(0L,300L,5000L,9999L)){
            val f=origin.copy(ptsUs=ms*1000+999)
            val range=f.previewRange(10000)!!
            assertTrue(range.accepts(f.ptsUs))
            assertTrue(range.end<=10000 && range.span<=3000)
        }
        assertNull(origin.previewRange(1000))
        assertNull(origin.previewRange(Long.MAX_VALUE))
    }

    @Test fun manualPreviewPreferenceCannotReplaceAnEnabledChoice(){
        val saved=RolePlans(choices[3])
        assertEquals(choices[3],saved.initial(choices,PlanStyle.CAMERA.name))
        assertEquals(choices[5],saved.pause().initial(choices,PlanStyle.CAMERA.name))
        assertEquals(choices[0],RolePlans().initial(choices,null))
        assertEquals(choices[0],RolePlans().initial(choices,"removed"))
    }

    @Test fun lockedPlansRoundTripAndRegenerationRespectsOnlyTheLockedFields(){
        val plan=choices[1].edit(0,27).edit(1,7).edit(11,14).copy(locks=2049)
        val fresh=choices[1].edit(1,22)
        val regenerated=plan.regenerate(fresh)
        assertEquals(fresh.edit(0,27).edit(11,14).copy(locks=2049),regenerated)
        val saved=RolePlans(plan).toggle(choices[0]).toggle(regenerated)
        val book=Catalog(listOf(role.copy(plans=saved),role.copy(id="other")),role.id)
        val encoded=RoleCodec.encode(book)
        assertEquals(8,encoded[3].toInt())
        assertEquals(saved,RoleCodec.decode(encoded).current!!.plans)
        val favorites=role.copy(plans=RolePlans().toggle(plan))
        val bits=RoleCodec.encode(Catalog(listOf(favorites),role.id))
        assertEquals(8,bits[3].toInt())
        bits[bits.lastIndex-1]=16
        assertThrows(IllegalArgumentException::class.java){RoleCodec.decode(bits)}
        assertThrows(IllegalArgumentException::class.java){plan.regenerate(choices[2])}
    }

    @Test fun eachStyleRestoresInItsOwnSlotAcrossReopenAndSwitches(){
        val saved=choices.mapIndexed{i,plan->plan.edit(0,11+i).withLocks(1 shl i)}
        var plans=RolePlans().toggle(choices.last())
        for(plan in saved)plans=plans.use(plan)
        val texture=saved.single{it.style==PlanStyle.TEXTURE}.edit(1,17)
        plans=plans.use(texture)
        val expected=saved.map{if(it.style==texture.style)texture else it}
        val other=role.copy(id="2",plans=RolePlans(choices.first()))
        val bytes=RoleCodec.encode(Catalog(listOf(role.copy(plans=plans),other),role.id))
        assertEquals(9,bytes[3].toInt())
        val book=RoleCodec.decode(bytes)
        val restored=book.current!!.plans
        assertEquals(texture,restored.active)
        assertEquals(expected,restored.restore(choices))
        assertEquals(choices,book.roles.last().plans.restore(choices))
        assertEquals(listOf(choices.last()),restored.favorites)
        assertNull(restored.pause().active)
        assertEquals(expected,restored.pause().restore(choices))
        assertThrows(IllegalArgumentException::class.java){RolePlans(texture,others=listOf(texture))}
        assertThrows(IllegalArgumentException::class.java){RolePlans(texture,others=listOf(saved[0],saved[0]))}
    }

    @Test fun legacySelectionAndTunedFavoriteKeepTheirOwnOrigins(){
        val texture=choices.single{it.style==PlanStyle.TEXTURE}
        val old=texture.edit(0,17).withLocks(2)
        fun reopen(plans:RolePlans):RolePlans{
            val bytes=RoleCodec.encode(Catalog(listOf(role.copy(plans=plans)),role.id))
            return RoleCodec.decode(bytes).current!!.plans
        }
        val legacy=reopen(RolePlans(old))
        assertEquals(old,legacy.restore(choices)[texture.style.ordinal])
        val tuned=old.copy(tunedFrom=texture.levels)
        val restored=reopen(legacy.use(tuned).toggle(tuned).pause())
        assertEquals(tuned,restored.selected)
        assertEquals(tuned,restored.favorites.single())
        assertEquals(texture.withLocks(2),restored.selected!!.searchBase())
        assertEquals(texture.withLocks(2),tuned.regenerate(texture))
        assertNull(tuned.edit(1,0).tunedFrom)
        assertNull(tuned.withLocks(3).tunedFrom)
        assertThrows(IllegalArgumentException::class.java){tuned.copy(tunedFrom=texture.edit(1,0).levels)}
        assertThrows(IllegalArgumentException::class.java){tuned.copy(tunedFrom=listOf(3))}
    }

    @Test fun sampleOrderPrefersQualityAndDifferentAnglesIndependentlyOfPreview(){
        val a=ref().copy(origin=origin.copy(quality=.99f))
        val b=ref().copy(origin=origin.copy(quality=.98f))
        val all=photos.drop(1)+a+b
        val order=role.copy(photos=all).trialOrder()
        assertEquals(a,order.first())
        assertEquals(b,order.last())
        assertEquals(3,order.take(3).distinctBy{it.view}.size)
        assertEquals(order,role.copy(photos=all.reversed()).trialOrder())
    }

    @Test fun textureRecommendationSurvivesSavingAnotherStyleAndReopeningWithoutCache(){
        val texture=choices.single{it.style==PlanStyle.TEXTURE}.withLocks(1)
        fun optimize(current:BeautyPlan)=PlanOptimizer.search(current.searchBase()){plan,_->
            val lift=.03+kotlin.math.abs(plan.levels[1]-8)*.003
            TrialScore(listOf(TrialReading(ViewKind.FRONT,false,.985,.12,.0,lift,.008,.01,.03,false)))
        }
        val recommendation=requireNotNull(optimize(texture).suggestion())
        fun saveAndReopen(plans:RolePlans,choice:BeautyPlan):RolePlans{
            val updated=role.copy(plans=plans.use(choice))
            return RoleCodec.decode(RoleCodec.encode(Catalog(listOf(updated),role.id))).current!!.plans
        }
        val first=saveAndReopen(role.plans,recommendation)
        val next=saveAndReopen(first,choices.first().edit(0,10))
        val loaded=next.restore(choices).single{it.style==PlanStyle.TEXTURE}
        assertEquals(recommendation,loaded)
        assertEquals(texture,loaded.searchBase())
        val rerun=optimize(loaded)
        assertEquals(recommendation,rerun.suggestion())
        val report=rerun.comparedTo(loaded){error("same winner must not be rendered again")}
        assertTrue(report.matched)
        assertNull(report.suggestion())
    }
}
