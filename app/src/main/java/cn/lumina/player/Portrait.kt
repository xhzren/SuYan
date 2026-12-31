package cn.lumina.player

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.*
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import java.nio.*
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import kotlin.math.*

data class Sample @JvmOverloads constructor(val epoch:Int,val time:Long,val faces:List<FloatArray>,
                  val content:FloatArray=floatArrayOf(0f,0f,1f,1f), val guide:Guide?=null,val match:RoleMatch?=null,
                  val candidateCount:Int=faces.size,val analysisMs:Long=-1L,val slots:List<SkinSlot> = emptyList(),
                  val profile:ProfileSkin?=null)

// Estimate solid bars in the analysis buffer. Require a hard transition on both sides
// so a dark background on just one side doesn't get mistaken for a video boundary.
fun contentRect(pixels:ByteBuffer,w:Int,h:Int):FloatArray {
    val rect=floatArrayOf(0f,0f,1f,1f)
    fun scan(horizontal:Boolean){
        val n=if(horizontal)w else h
        val m=if(horizontal)h else w
        fun edge(reverse:Boolean):Int{
            for (i in 0..n/3){
                val pos=if(reverse)n-1-i else i
                var lit=0
                for(k in 0..23){
                    val j=(2*k+1)*m/48
                    val q=4*(if(horizontal)j*w+pos else pos*w+j)
                    if((pixels.get(q).toInt() and 255)>12 || (pixels.get(q+1).toInt() and 255)>12 ||
                       (pixels.get(q+2).toInt() and 255)>12)lit++
                }
                if(lit>3)return i
            }
            return 0
        }
        val a=edge(false)
        if(a<2)return
        val b=edge(true)
        if(b<2 || abs(a-b)>max(3,n/45))return
        val axis=if(horizontal)0 else 1
        rect[axis]=a.toFloat()/n;rect[axis+2]=1f-b.toFloat()/n
    }
    scan(true);scan(false)
    return rect
}

// Quick window rebuilds can start multiple landmarker graphs while earlier
// ones are still opening. Do not let them rewrite the same native cache file.
// Map the uncompressed APK entry once. Each graph gets its own buffer cursor.
internal object FaceModels {
    private var asset:ByteBuffer?=null
    @Synchronized fun create(ctx:Context,options:FaceLandmarker.FaceLandmarkerOptions.Builder,
                             cancelled:()->Boolean={false}):FaceLandmarker? {
        if(cancelled())return null
        val data=asset ?: ctx.assets.openFd("face_landmarker.task").use{fd->
            fd.createInputStream().use{stream->
                stream.channel.map(FileChannel.MapMode.READ_ONLY,fd.startOffset,fd.declaredLength)
            }
        }.also{asset=it}
        val base=BaseOptions.builder().setModelAssetBuffer(data.duplicate()).build()
        return FaceLandmarker.createFromOptions(ctx,options.setBaseOptions(base).build())
    }
}

// The GL thread lends a small RGBA buffer only when the worker is idle.
class Portrait(context:Context, val notify:(String)->Unit, val repaint:()->Unit) {
    private val analyzer=FaceAnalyzer(context.applicationContext,notify,repaint)
    internal val roles get()=analyzer.roles
    private var errors=0
    private val queue=Executors.newSingleThreadExecutor()
    private val buffers=DetectorBuffers()
    @Volatile var ready=false
    @Volatile internal var results:Results?=null
    init {
        queue.execute {
            try {
                analyzer.open{queue.isShutdown}
                if(!queue.isShutdown){ready=true;repaint()}
            }
            catch (e:Throwable) {Log.e("Lumina","Face model",e); notify("人脸模型加载失败，播放原画")}
        }
    }
    fun acquire(w:Int,h:Int,priority:Boolean=false):ByteBuffer? =
        if(ready)buffers.acquire(w*h*4,priority) else null
    @Synchronized internal fun analyze(pixels:ByteBuffer,w:Int,h:Int,id:Int,pts:Long,guide:Guide,book:Catalog?,debug:Boolean=false,segment:Boolean=false,history:DelayAnalysis?=null) {
        if(queue.isShutdown){buffers.release(pixels);return}
        queue.execute {
            try {
                val start=if(debug)SystemClock.elapsedRealtime() else 0L
                val selected=analyzer.sample(pixels,w,h,id,pts,guide,book,debug,segment,history)
                val timed=if(debug)selected.copy(analysisMs=SystemClock.elapsedRealtime()-start) else selected
                history?.add(timed)
                results=Results(timed,results?.newest)
                errors=0
            }catch(e:Throwable) {
                Log.e("Lumina","Face detection",e)
                if(++errors>=2){ ready=false; notify("当前设备无法运行人脸检测，已恢复原画") }
            }finally { buffers.release(pixels); repaint() }
        }
    }
    @Synchronized fun close(){
        if(queue.isShutdown)return
        ready=false
        queue.execute{analyzer.close()}
        queue.shutdown()
    }
}

// Each owner constructs, runs and releases its own models on one thread.
// Playback queues samples. Export walks the media clock without skipping work.
internal class FaceAnalyzer(private val ctx:Context,notify:(String)->Unit,repaint:()->Unit,
                            private val offline:Boolean=false,exact:Boolean=false):AutoCloseable {
    private var engine: FaceLandmarker?=null
    private val search=FaceSearch()
    internal val roles=RoleProcessor(ctx.assets,notify,repaint,offline,exact)
    private var local:FaceLandmarker?=null
    private var localDisabled=false
    private var distant:DistantDetector?=null
    private var distantDisabled=false
    private fun proposals(pixels:ByteBuffer,w:Int,h:Int):List<FaceHint>{
        if(distantDisabled)return emptyList()
        return try{
            val detector=distant?:DistantDetector(ctx.assets.open("yunet.onnx").use{it.readBytes()}).also{distant=it}
            detector.propose(pixels,w,h)
        }catch(e:Throwable){
            if(e !is Exception && e !is LinkageError)throw e
            distantDisabled=true
            Log.w("Lumina","Distant search unavailable, continuing with tiles",e)
            emptyList()
        }
    }
    private var patch:ByteBuffer?=null
    private var lastTime=0L
    private fun options(mode:RunningMode)=FaceLandmarker.FaceLandmarkerOptions.builder()
        .setRunningMode(mode).setNumFaces(2)
        .setMinFaceDetectionConfidence(if(mode==RunningMode.IMAGE).48f else .50f).setMinFacePresenceConfidence(.50f)
        .setMinTrackingConfidence(.5f)
    fun open(cancelled:()->Boolean={false}){
        engine=FaceModels.create(ctx,options(RunningMode.VIDEO),cancelled)
    }
    private fun detect(pixels:ByteBuffer,w:Int,h:Int,tile:Tile?):List<FloatArray>{
        val data=if(tile==null)pixels.duplicate() else {
            val bytes=tile.side*tile.side*4
            if((patch?.capacity()?:0)<bytes)patch=direct(bytes)
            tile.extract(pixels,w,patch!!)
        }
        return ByteBufferImageBuilder(data,tile?.side?:w,tile?.side?:h,MPImage.IMAGE_FORMAT_RGBA)
            .build().use { img ->
                val found=if(tile==null)engine!!.detectForVideo(img,lastTime) else {
                    if(local==null)local=checkNotNull(FaceModels.create(ctx,options(RunningMode.IMAGE)))
                    local!!.detect(img)
                }
                found.faceLandmarks().mapNotNull { face ->
                    if(face.size<468) null else FloatArray(face.size*2).also { a ->
                        face.forEachIndexed { i,p -> a[i*2]=p.x();a[i*2+1]=p.y() }
                    }
                }
            }
    }
    fun sample(pixels:ByteBuffer,w:Int,h:Int,id:Int,pts:Long,guide:Guide,book:Catalog?,
               debug:Boolean,segment:Boolean,history:DelayAnalysis?=null):Sample {
        // Keep the model warm on repeat and seek. Epochs isolate results,
        // including a detection that was still running during a seek.
        // MediaPipe needs a strictly monotonic clock even after a backward seek.
        lastTime=max(if(offline)pts else SystemClock.elapsedRealtime(),lastTime+1)
        val content=contentRect(pixels,w,h)
        val result=if(localDisabled)Sample(id,pts,detect(pixels,w,h,null),content,guide) else
            search.analyze(w,h,id,pts,guide,content,book!=null && book.current==null,
                {proposals(pixels,w,h)}){ tile ->
                if(tile==null)detect(pixels,w,h,null)
                else if(localDisabled)emptyList()
                else try {detect(pixels,w,h,tile)}
                catch(e:Throwable){
                    // The optional interpreter must never disable normal detection.
                    Log.w("Lumina","Local face search unavailable",e)
                    localDisabled=true
                    runCatching{local?.close()};local=null
                    emptyList()
                }
            }
        return roles.filter(result,book,pixels,w,h,debug,segment,history)
    }
    override fun close(){
        roles.close();distant?.close();local?.close();engine?.close()
    }
}
fun direct(n:Int):ByteBuffer=ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())

// When SFace confirms the same role again it can create a new optical
// track. Bridge only a small change in shader width, never a landmark,
// skin mask, identity decision or location. Time is presentation time.
internal class RoleWidth {
    private data class Size(val id:String,val epoch:Int,val time:Long,val track:Any,
                            val x:Float,val y:Float,val width:Float,val offset:Float)
    private var last:Size?=null
    private var prior:Size?=null

    fun update(id:String?,epoch:Int,time:Long,track:Any?,pose:FloatArray){
        if(id==null || track==null){last=null;prior=null;return}
        if(last?.time!=time)prior=last
        val old=prior
        val width=pose[4]
        var offset=0f
        if(old!=null && old.id==id && epoch==old.epoch && time-old.time in 1L..100L &&
            width/old.width in .93f..1.07f && hypot(pose[0]-old.x,pose[1]-old.y)<.18f*width){
            val change=if(old.track!==track)old.width-width else old.offset
            offset=change*75f/(75f+(time-old.time))
            pose[4]+=offset
        }
        last=Size(id,epoch,time,track,pose[0],pose[1],pose[4],offset)
    }
}

// Adapted from Rouguang's face.js (MIT) for a fixed-size GPU mesh, with a third
// lip channel and nose handles. MediaPipe coordinates use the top-left origin.
class FaceMesh(requireFace:Boolean=false) {
    val fill=direct(2*36*3*9*5*4).asFloatBuffer()
    val cut=direct(2*80*9*5*4).asFloatBuffer()
    val lips=direct(2*24*9*5*4).asFloatBuffer()
    // Four vec4s per face. Origin and horizontal axis, dimensions and strengths,
    // nose and mouth centres, then eye strengths and the confidence fade.
    val pose=FloatArray(2*16)
    // Per visible track, projected on the eye line in face widths:
    // cheek midpoint, jaw midpoint, half jaw width and chin centre.
    val lowerFace=FloatArray(2*4)
    val eyes=FloatArray(4*4)
    // Left corner, lower lid, right corner, upper lid along the face's
    // vertical axis, relative to the eye centre in units of eye width.
    val lids=FloatArray(4*4)
    // Iris centres and the measured mouth opening, all in decoded pixels.
    val features=FloatArray(2*8)
    // Per-face shape gains and smoothed orientation, in renderer order.
    val adaptive=FloatArray(2*8)
    var enhancements=Enhancement.DEFAULT
    var nf=0
    var skinOnly=false
        private set
    var content=floatArrayOf(0f,0f,1f,1f)
    var faceHeight=0f
    private val ordinary=Tracking(requireFace)
    private var locked:Tracking?=null
    private var token:Any?=null
    // A rejected identity immediately clears its geometry. Only remember
    // when to ease a newly confirmed result back in, never the lost face.
    private val roleWidth=RoleWidth()
    private var roleEpoch=-1
    private var rejectedAt=-1L
    private var returnedAt=-1L
    var roleScale=0f
        private set
    // Centre, half extents and strength in the displayed sample's coordinates.
    val otherFace=FloatArray(5)
    // The display pass reads these on the GL thread, using only [0, nf).
    @get:JvmName("getVisibleTracks") // Keep the desktop replay independent of the build variant.
    internal val visibleTracks=arrayOfNulls<Track>(2)
    internal val eyeLoops=arrayOf(intArrayOf(33,7,163,144,145,153,154,155,133,173,157,158,159,160,161,246),intArrayOf(362,382,381,380,374,373,390,249,263,466,388,387,386,385,384,398))
    internal val brows=arrayOf(intArrayOf(70,63,105,66,107,55,65,52,53,46),intArrayOf(300,293,334,296,336,285,295,282,283,276))
    internal val mouth=intArrayOf(61,146,91,181,84,17,314,405,321,375,291,409,270,269,267,0,37,39,40,185)
    private val eyeGain=FloatArray(2)
    // Both plans use the very same track and matte. These are the only
    // three plan strengths baked into the mesh's shader parameters.
    internal fun setStrengths(p:Look){
        for(i in 0 until nf){
            val base=i*16
            pose[base+6]=p.slim*pose[base+14]
            pose[base+7]=p.nose*pose[base+14]
            pose[base+12]=p.eyes*eyeGain[i]
        }
    }
    @JvmOverloads
    fun update(s:Sample,pts:Long,w:Int,h:Int,p:Look,target:Guide?=s.guide,planned:Boolean=false):Boolean {
        val match=s.match
        if(match==null || s.epoch!=roleEpoch || pts<max(rejectedAt,returnedAt)){
            rejectedAt=-1L;returnedAt=-1L
        }
        roleEpoch=s.epoch
        if(match!=null && match.token==null){
            rejectedAt=pts;returnedAt=-1L
        }else if(token!==match?.token){
            returnedAt=if(rejectedAt>=0L && pts-rejectedAt in 0L..300L)pts else -1L
            rejectedAt=-1L
        }
        if(token!==match?.token){
            token=match?.token
            locked=if(token==null)null else Tracking(true)
        }
        roleScale=0f
        otherFace.fill(0f)
        if(match?.token!=null)match.otherFace?.writeTo(otherFace,pts)
        val tracking=locked?:ordinary
        val points=if(match!=null && token==null)emptyList() else tracking.resolve(s,pts,w,h,target)
        content=tracking.rect
        fill.clear();cut.clear();lips.clear();nf=0;faceHeight=0f
        visibleTracks.fill(null)
        skinOnly=false
        for(t in points) {
            val a=t.p
            val f=if(returnedAt<0L)t.strength else min(t.strength,.30f+(pts-returnedAt)*.0055f)
            // Reacquisition must not brighten the warp, lips or eye makeup.
            // Only the skin rings may keep the previous profile's coverage.
            val skin=if(t.seen==s.time && pts-t.seen<100 && match==null)max(f,t.skinFloor) else f
            val detail=t.detail
            fun x(i:Int)=a[i*2]
            fun y(i:Int)=a[i*2+1]
            fun d(i:Int,j:Int)=hypot((x(i)-x(j))*w,(y(i)-y(j))*h)
            val width=d(234,454);val height=d(10,152)
            if(width<14||height<14) continue
            faceHeight=max(faceHeight,height)
            // Extend just the skin rings along the tracked head axis. The
            // real contour still owns tracking, makeup, scale and warps.
            // Taper towards the temples and on foreshortened profiles.
            val rise=.125f*(width/height/.68f).coerceIn(.35f,1f)
            val upX=(x(10)-x(152))*rise;val upY=(y(10)-y(152))*rise
            fun ring(buf:FloatBuffer,loop:IntArray,inside:Float,outside:Float,kind:Int,ox:Float=0f,oy:Float=0f){
                var cx=0f;var cy=0f
                loop.forEach{cx+=x(it);cy+=y(it)};cx/=loop.size;cy/=loop.size
                fun emit(i:Int,scale:Float,t:Float) {
                    val lift=if(kind<=1 && ox==0f && oy==0f)when(i){
                        10->1f
                        109,338->.94f
                        67,297->.74f
                        103,332->.40f
                        54,284->.10f
                        else->0f
                    }else 0f
                    buf.put(cx+ox+(x(i)-cx+upX*lift)*scale)
                        .put(cy+oy+(y(i)-cy+upY*lift)*scale)
                    when(kind){
                        0->buf.put(skin*t).put(0f).put(0f)
                        1->buf.put(0f).put(skin*t).put(0f)
                        2->buf.put(1f-t).put(1f).put(1f)
                        else->buf.put(0f).put(0f).put(f*t*detail)
                    }
                }
                for(k in loop.indices){
                    val i=loop[k];val j=loop[(k+1)%loop.size]
                    emit(i,0f,1f);emit(i,inside,1f);emit(j,inside,1f)
                    emit(i,inside,1f);emit(i,outside,0f);emit(j,inside,1f)
                    emit(j,inside,1f);emit(i,outside,0f);emit(j,outside,0f)
                }
            }
            ring(fill,contour,.91f,1.045f,0)
            ring(fill,contour,.95f,1.12f,1)
            ring(fill,contour,.52f,1.0f,1,(x(152)-x(10))*.41f,(y(152)-y(10))*.41f)
            // At 10-20 detector pixels, a single pixel of landmark noise
            // can move the entire jaw. Preserve colour and damp only shape.
            val size=width*min(1f,480f/max(w,h))
            val weight=((size-10f)/35f).coerceIn(0f,1f)
            val shape=.20f+.80f*weight*weight*(3f-2f*weight)
            val front=t.angleGain*detail*shape
            val base=nf*16
            val eyeSpan=max(1f,d(33,263))
            if(match!=null)roleScale=3.2f*eyeSpan
            val ex=(x(263)-x(33))*w/eyeSpan
            val ey=(y(263)-y(33))*h/eyeSpan
            val cx=(x(33)+x(263))*.5f*w
            val cy=(y(33)+y(263))*.5f*h
            pose[base]=cx;pose[base+1]=cy
            pose[base+2]=ex;pose[base+3]=ey
            // A profile compresses the distance between the cheek landmarks.
            // Keep the shader's working area over the visible cheek, without
            // expanding the skin mesh or inventing the hidden half of a face.
            val asymmetry=abs(d(234,4)-d(454,4))/width
            val profile=((asymmetry-.46f)/.30f).coerceIn(0f,1f)
            pose[base+4]=width+profile*max(0f,.63f*height-width)
            pose[base+5]=max(.40f*height,(y(152)*h-cy)*ex-(x(152)*w-cx)*ey)
            // Use the same stabilized landmarks as the mesh. Average adjoining
            // contour points so one noisy jaw vertex cannot steer the whole chin.
            fun lateral(i:Int)=((x(i)*w-cx)*ex+(y(i)*h-cy)*ey)/pose[base+4]
            val left=(lateral(58)+2f*lateral(172)+lateral(136))*.25f
            val right=(lateral(288)+2f*lateral(397)+lateral(365))*.25f
            val line=nf*4
            lowerFace[line]=((lateral(234)+lateral(454))*.5f).coerceIn(-.18f,.18f)
            lowerFace[line+1]=((left+right)*.5f).coerceIn(-.18f,.18f)
            lowerFace[line+2]=((right-left)*.5f).coerceIn(.32f,.48f)
            lowerFace[line+3]=((lateral(148)+2f*lateral(152)+lateral(377))*.25f).coerceIn(-.18f,.18f)
            pose[base+8]=x(1)*w;pose[base+9]=y(1)*h
            pose[base+10]=(x(13)+x(14))*.5f*w;pose[base+11]=(y(13)+y(14))*.5f*h
            eyeGain[nf]=f*detail*shape;pose[base+13]=f
            pose[base+14]=f*front;pose[base+15]=max(1f,d(61,291))
            val feat=nf*8
            val memo=if(Enhancement.MEMORY.enabled(enhancements))t.template else null
            val template=memo?:FaceTemplate.observe(a,w,h,t.seen,null,content)
            // Reference proportions already drive the plan. Preserve the
            // live overprocessing guard, pose and occlusion attenuation.
            val gains=template.shape?.gains(!planned && Enhancement.FIT.enabled(enhancements),
                Enhancement.GUARD.enabled(enhancements))
            for(i in 0..3)adaptive[feat+i]=gains?.get(i)?:1f
            adaptive[feat+4]=template.pose.side
            adaptive[feat+5]=template.pose.pitch
            adaptive[feat+6]=front
            adaptive[feat+7]=(d(13,14)/pose[base+15]).coerceIn(0f,1f)
            features[feat+4]=d(78,308)
            features[feat+5]=d(13,14)
            features[feat+6]=d(0,13)
            features[feat+7]=3.2f*eyeSpan // aligned segmentation crop width
            for((side,loop) in eyeLoops.withIndex()){
                ring(cut,loop,1.04f,1.65f,2)
                val i=nf*8+side*4
                // Use corner midpoint along the eye line and lid midpoint
                // perpendicular to it, even when the head is horizontal.
                val cornerX=(x(loop[0])+x(loop[8]))*.5f*w
                val cornerY=(y(loop[0])+y(loop[8]))*.5f*h
                val lidX=(x(loop[4])+x(loop[12]))*.5f*w
                val lidY=(y(loop[4])+y(loop[12]))*.5f*h
                val offset=(lidY-cornerY)*ex-(lidX-cornerX)*ey
                eyes[i]=cornerX-offset*ey
                eyes[i+1]=cornerY+offset*ex
                val iris=468+side*5
                features[feat+side*2]=if(a.size>=956)x(iris)*w else eyes[i]
                features[feat+side*2+1]=if(a.size>=956)y(iris)*h else eyes[i+1]
                eyes[i+2]=max(1f,d(loop[0],loop[8]))
                eyes[i+3]=(d(loop[4],loop[12])/eyes[i+2]*4.5f).coerceIn(.15f,1f)
                if(p.eye.followsLids){
                    for(k in 0..3){
                        val point=loop[4*k]
                        val dx=x(point)*w-eyes[i]
                        val dy=y(point)*h-eyes[i+1]
                        lids[i+k]=(dy*ex-dx*ey)/eyes[i+2]
                    }
                }
            }
            brows.forEach{ring(cut,it,.84f,1.27f,2)}
            ring(cut,mouth,.90f,1.20f,2);ring(lips,mouth,.76f,1.02f,3)
            visibleTracks[nf]=t
            nf++
        }
        // Always prefer a confirmed mesh, including verified optical motion.
        // A five-point region is never an identity or a replacement track.
        if(nf==0 && match==null && s.faces.isEmpty() && s.profile!=null &&
            s.guide!=null && target!=null && pts-s.time in 0L..140L){
            val region=s.profile.follow(s.guide,target)
            if(region!=null){
                skinOnly=true
                nf=1
                faceHeight=region.height*h
                pose.fill(0f);eyes.fill(0f);features.fill(0f);lids.fill(0f);adaptive.fill(0f);lowerFace.fill(0f)
                pose[0]=region.x*w;pose[1]=region.y*h
                pose[2]=1f;pose[4]=region.width*w;pose[5]=faceHeight
                pose[13]=region.strength
                pose[15]=-1f // no mouth width, skin pass only
                eyeGain[0]=0f
                region.mask(fill,cut)
            }
        }
        roleWidth.update(match?.roleId,s.epoch,pts,visibleTracks[0]?.identity,pose)
        setStrengths(p)
        fill.flip();cut.flip();lips.flip()
        return fill.hasRemaining()
    }
}
