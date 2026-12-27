package cn.lumina.player

import android.content.Context
import android.graphics.*
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.*

internal data class Enrollment(val role:Role,val errors:List<String>,val images:Map<UUID,ByteArray>)

internal object RoleImport {
    internal fun preview(bitmap:Bitmap):ByteArray {
        val scale=min(1f,640f/max(bitmap.width,bitmap.height))
        val small=Bitmap.createScaledBitmap(bitmap,max(1,(bitmap.width*scale).roundToInt()),
            max(1,(bitmap.height*scale).roundToInt()),true)
        return try{
            ByteArrayOutputStream().also{check(small.compress(Bitmap.CompressFormat.JPEG,86,it))}.toByteArray()
        }finally{if(small!==bitmap)small.recycle()}
    }

    private fun read(ctx:Context,uri:Uri):Bitmap {
        val resolver=ctx.contentResolver
        require(uri.scheme=="content")
        if(Build.VERSION.SDK_INT>=28){
            val source=ImageDecoder.createSource(resolver,uri)
            return ImageDecoder.decodeBitmap(source){decoder,info,_->
                decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                val scale=min(1.0,1280.0/max(info.size.width,info.size.height))
                if(scale<1)decoder.setTargetSize(max(1,(info.size.width*scale).roundToInt()),
                    max(1,(info.size.height*scale).roundToInt()))
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            }
        }
        val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        resolver.openInputStream(uri)!!.use{BitmapFactory.decodeStream(it,null,opts)}
        opts.inJustDecodeBounds=false
        while(max(opts.outWidth,opts.outHeight)/opts.inSampleSize>1280)opts.inSampleSize*=2
        val bmp=resolver.openInputStream(uri)!!.use{BitmapFactory.decodeStream(it,null,opts)}?:throw PhotoProblem("图片无法解码")
        val orientation=runCatching{resolver.openInputStream(uri)!!.use{
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,1)
        }}.getOrDefault(1)
        val matrix=Matrix().apply {
            setRotate(when(orientation){3,4->180f;5,6->90f;7,8->-90f;else->0f})
            if(orientation in listOf(2,4,5,7))postScale(-1f,1f)
        }
        return Bitmap.createBitmap(bmp,0,0,bmp.width,bmp.height,matrix,true)
    }
    private fun cover(bitmap:Bitmap,p:FloatArray):ByteArray {
        val w=bitmap.width;val h=bitmap.height
        val size=min(min(w,h),(hypot((p[20]-p[304])*w,(p[21]-p[305])*h)*1.42f).roundToInt()).coerceAtLeast(1)
        return cover(bitmap,p[8],p[9],size)
    }
    private fun cover(bitmap:Bitmap,noseX:Float,noseY:Float,size:Int):ByteArray {
        val w=bitmap.width;val h=bitmap.height
        val x=(noseX*w-size/2).roundToInt().coerceIn(0,w-size)
        val y=(noseY*h-size/2).roundToInt().coerceIn(0,h-size)
        val small=Bitmap.createBitmap(144,144,Bitmap.Config.ARGB_8888)
        Canvas(small).drawBitmap(bitmap,Rect(x,y,x+size,y+size),Rect(0,0,144,144),Paint(Paint.FILTER_BITMAP_FLAG))
        return ByteArrayOutputStream().also{small.compress(Bitmap.CompressFormat.JPEG,87,it)}.toByteArray()
    }

    internal class Shot(val ref:ReferenceFace,val pose:ViewPose,val jpeg:ByteArray,val avatar:ByteArray,
                       val quality:Float,val measured:MeasuredPhoto?,val crop:FaceRegion?)

    private fun locate(bmp:Bitmap,detector:FaceLandmarker,video:VideoFaceSearch?,
                       image:com.google.mediapipe.framework.image.MPImage):PhotoFace{
        val w=bmp.width;val h=bmp.height
        fun detect(input:com.google.mediapipe.framework.image.MPImage)=
            detector.detect(input).faceLandmarks().map{points->
                FloatArray(3*min(MESH_SIZE,points.size)).also{a->
                    for(i in 0 until a.size/3){
                        val q=points[i]
                        a[3*i]=q.x();a[3*i+1]=q.y();a[3*i+2]=q.z()
                    }
                }
            }
        val full=PhotoView(0,0,w,h)
        fun scanView(view:PhotoView):List<FloatArray>{
            if(view==full)return detect(image)
            val matrix=Matrix().apply{setRotate(view.angle.toFloat())}
            val patch=Bitmap.createBitmap(bmp,view.left,view.top,view.width,view.height,matrix,false)
            return BitmapImageBuilder(patch).build().use{detect(it)}
        }
        return if(video!=null)video.find(w,h,::scanView) else PhotoSearch.find(w,h,::scanView)
    }

    private fun detector(ctx:Context):FaceLandmarker {
        val options=FaceLandmarker.FaceLandmarkerOptions.builder().setNumFaces(2)
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build()).build()
        return FaceLandmarker.createFromOptions(ctx,options)
    }

    // Run only on demand, one private preview at a time. Reuse the same
    // landmarks and rotation search for legacy, gallery and video photos.
    fun plans(ctx:Context,role:Role,progress:(Int)->Unit):PlanAnalysis {
        val samples=MutableList<SkinSample?>(role.photos.size){null}
        val scanner=runCatching{openScanner(ctx)}.getOrNull()
        scanner?.use{
            role.photos.forEachIndexed{i,ref->
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                progress(i+1)
                val info=ref.info?:return@forEachIndexed
                try{
                    val bmp=RoleStore.readPreview(info)?:return@forEachIndexed
                    try{
                        BitmapImageBuilder(bmp).build().use{image->
                            val face=locate(bmp,scanner.detector,null,image)
                            // A second detection on a smaller JPEG can pick a
                            // different person. Check against this exact photo.
                            val vector=scanner.embedding(bmp,face)?:return@forEachIndexed
                            if(ref.acceptsSkin(vector))
                                samples[i]=SkinSample.measure(face,bmp.width,bmp.height,bmp::getPixel)
                        }
                    }finally{if(!bmp.isRecycled)bmp.recycle()}
                }catch(e:InterruptedException){throw e}
                catch(_:Exception){ /* Missing or unusable photo: keep its geometry only. */ }
            }
        }
        return PlanAnalysis.generate(role.photos,samples)
    }

    internal class Scanner(val model:IdentityModel,val detector:FaceLandmarker):AutoCloseable{
        override fun close(){try{detector.close()}finally{model.close()}}
        private var buffer=direct(0)
        private val videoSearch=VideoFaceSearch()

        fun embedding(bmp:Bitmap,face:PhotoFace,accept:((java.nio.FloatBuffer)->Boolean)?=null):FloatArray? {
            val w=bmp.width;val h=bmp.height
            if(buffer.capacity()<bmp.byteCount)buffer=direct(bmp.byteCount)
            buffer.clear()
            bmp.copyPixelsToBuffer(buffer)
            if(bmp.rowBytes!=w*4){
                val row=ByteArray(w*4)
                for(y in 1 until h){
                    buffer.position(y*bmp.rowBytes);buffer.get(row)
                    buffer.position(y*w*4);buffer.put(row)
                }
            }
            buffer.rewind()
            return model.vector(face.p,buffer,w,h,accept)
        }

        // The caller retains the frame in packed RGBA order before MPImage closes it.
        fun trial(bmp:Bitmap,ref:ReferenceFace,video:Boolean):TrialFrame?{
            val w=bmp.width;val h=bmp.height
            return BitmapImageBuilder(bmp).build().use{image->
                val face=locate(bmp,detector,null,image)
                val vector=embedding(bmp,face)?:return null
                if(!ref.acceptsSkin(vector))return null
                val pixels=direct(w*h*4)
                pixels.put(buffer.duplicate().apply{rewind();limit(w*h*4)}).rewind()
                TrialFrame(w,h,pixels,face,vector,video)
            }
        }

        fun analyze(decoded:Bitmap,video:Boolean=false,measure:Boolean=false,jpeg:ByteArray?=null):Shot {
            val bmp=if(decoded.config==Bitmap.Config.ARGB_8888)decoded
                else decoded.copy(Bitmap.Config.ARGB_8888,false)?:throw PhotoProblem("图片无法解码")
            val w=bmp.width;val h=bmp.height
            // The MPImage owns its bitmap until close. Keep only small JPEGs
            // and measurements between frames, and reuse the RGBA scratch area.
            return BitmapImageBuilder(bmp).build().use{image->
                val face=locate(bmp,detector,if(video)videoSearch else null,image)
                val p=face.p
                var quality=1f
                val vector=embedding(bmp,face){rgb->
                    if(video)quality=VideoSelection.quality(face,rgb)
                    quality>0f
                }?:throw PhotoProblem(if(video)"画面质量不足" else "请换清晰照片")
                val info=PhotoInfo(UUID.randomUUID(),w,h,face.distance(33,263),face.missed)
                val pose=ViewPose.from(p,w,h)
                val xyz=try{RoleShape.canonical(face.xyz)}
                    catch(_:IllegalArgumentException){throw PhotoProblem(if(video)"轮廓不稳定" else "三维轮廓不稳定，请换一张清晰照片")}
                val ref=ReferenceFace(vector,xyz,pose.category,info)
                val measurement=if(!measure)null else MeasuredPhoto(
                    TargetPhoto.measure(info,ref.view,ref.xyz,face,bmp::getPixel),vector,pose,
                    face.distance(13,14)/face.distance(61,291))
                val crop=if(video)FaceRegion(p[8].coerceIn(0f,1f),p[9].coerceIn(0f,1f),
                    (face.distance(10,152)*1.42f).roundToInt().coerceIn(1,min(w,h))) else null
                val avatar=when{
                    measure->byteArrayOf()
                    crop!=null->cover(bmp,crop.x,crop.y,crop.side)
                    else->cover(bmp,p)
                }
                Shot(ref,pose,jpeg?:preview(bmp),avatar,quality,measurement,crop)
            }
        }
    }

    private fun <T> scan(ctx:Context,block:(Scanner)->T):T=openScanner(ctx).use(block)
    internal fun openScanner(ctx:Context):Scanner {
        val model=IdentityModel(ctx.assets.open("sface.onnx").use{it.readBytes()})
        return try{Scanner(model,detector(ctx))}
        catch(error:Throwable){model.close();throw error}
    }

    fun enroll(ctx:Context,uris:List<Uri>,old:Role?,name:String,target:Boolean=false,frame:Bitmap?=null,progress:(Int)->Unit):Enrollment {
        val targets=old?.targets?.toMutableList()?:mutableListOf()
        val inputs=if(frame==null)uris else listOf(null)
        if(target)require(old!=null && targets.size+inputs.size<=MAX_TARGETS)
        val images=mutableMapOf<UUID,ByteArray>()
        val photos=old?.photos?.toMutableList()?:mutableListOf()
        var thumb=old?.cover
        val failures=mutableListOf<String>()
        scan(ctx){scanner->
            for((index,uri) in inputs.withIndex()){
                if(Thread.interrupted())throw InterruptedException()
                progress(index+1)
                try{
                    val shot=scanner.analyze(frame?:read(ctx,requireNotNull(uri)),measure=target)
                    val ref=shot.ref
                    val info=requireNotNull(ref.info)
                    if(target){
                        if(cosine(photos.first().vector,ref.vector)<.38f)throw PhotoProblem("目标照与角色不匹配")
                        if(ref.view!=ViewKind.FRONT || info.missed>4)throw PhotoProblem("请选接近正面、脸部完整的目标照")
                        val aim=requireNotNull(shot.measured).stats
                        if(targets.any{it.shape==aim.shape && it.light==aim.light})throw PhotoProblem("重复目标照")
                        targets.add(aim)
                    }else{
                        val slot=photos.importSlot(ref)
                        if(thumb==null)thumb=shot.avatar
                        if(slot==photos.size)photos.add(ref)
                        else photos[slot]=photos[slot].copy(info=info,view=ref.view)
                    }
                    images[info.id]=shot.jpeg
                }catch(e:InterruptedException){throw e}
                catch(e:Exception){
                    failures.add("第 ${index+1} 张 · "+((e as? PhotoProblem)?.message?:"无法读取或识别"))
                }
            }
        }
        if(images.isEmpty())throw PhotoProblem(failures.joinToString("\n"))
        val role=old?.copy(photos=photos,targets=targets)?:Role(UUID.randomUUID().toString(),name,thumb!!,photos)
        return Enrollment(role,failures,images)
    }

    fun pair(ctx:Context,role:Role,original:Uri,beauty:Uri):Enrollment=scan(ctx){scanner->
        fun load(uri:Uri,label:String)=try{scanner.analyze(read(ctx,uri),measure=true)}
            catch(e:PhotoProblem){throw PhotoProblem("$label · ${e.message}")}
        val a=load(original,"原照")
        val b=load(beauty,"美颜照")
        val pair=PhotoPair.learn(role,requireNotNull(a.measured),requireNotNull(b.measured))
        Enrollment(role.copy(pairs=role.pairs+pair),emptyList(),
            mapOf(pair.original.info.id to a.jpeg,pair.beauty.info.id to b.jpeg))
    }

    class Choice(val candidate:VideoCandidate,val jpeg:ByteArray,val avatar:ByteArray)

    fun video(ctx:Context,video:VideoSource,plan:ClipPlan,role:Role?,book:Catalog,history:ScanHistory?,
              progress:(ScanUpdate)->Unit):ScanUpdate {
        require(plan.end<=video.duration)
        val saved=SavedFrames(book.roles.flatMap{it.photos},video.id)
        val pool=VideoPool(role?.photos.orEmpty())
        val times=plan.times()
        val visited=hashSetOf<Long>()
        val seenImages=hashSetOf<String>()
        val crops=mutableMapOf<Long,FaceRegion>()
        val pictures=object:LinkedHashMap<Long,Choice>(10,.75f,true){
            override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Long,Choice>)=size>10
        }
        var scanner:Scanner?=null
        var analyzed=0;var reused=0;var duplicate=0;var rejected=0;var unreadable=0
        var last=0L
        var choices=emptyList<Choice>()
        var latest:ScanUpdate?=null
        var changed=false
        history?.remember(plan)
        try{
            ClipReader().use{reader->
                reader.open(ctx,video)
                fun checkStop(){if(Thread.currentThread().isInterrupted)throw InterruptedException()}
                fun materialize(c:VideoCandidate):Choice?{
                    val origin=requireNotNull(c.ref.origin)
                    val us=origin.ptsUs
                    pictures[us]?.let{return it}
                    checkStop()
                    val frame=reader.read(us)?:return null
                    try{
                        val jpeg=preview(frame)
                        // Never pair old biometrics with a new picture after
                        // a provider replaced the underlying media in place.
                        if(digest(jpeg)!=origin.digest){
                            history?.invalidate(us)
                            return null
                        }
                        val crop=crops.getValue(us)
                        return Choice(c,jpeg,cover(frame,crop.x,crop.y,crop.side)).also{pictures[us]=it}
                    }finally{frame.recycle()}
                }
                for((i,ms) in times.withIndex()){
                    checkStop()
                    val us=reader.resolve(plan,ms)
                    var image:ByteArray?=null
                    var status="未取到画面"
                    var recent:Choice?=null
                    var accepted=false
                    fun inspect(time:Long):FrameAnalysis?{
                        val cached=history?.find(time)
                        if(cached!=null){
                            reused++
                            status="已复用 · 未入选"
                            val hit=cached.getOrThrow()
                            if(hit==null)rejected++ else seenImages.add(requireNotNull(hit.candidate.ref.origin).digest)
                            return hit
                        }
                        val frame=reader.read(time)
                        if(frame==null){unreadable++;return null}
                        try{
                            checkStop()
                            val jpeg=preview(frame)
                            val hash=digest(jpeg)
                            if(saved.savedImage(hash) || !seenImages.add(hash)){
                                duplicate++;status="跳过相同画面"
                                return null
                            }
                            image=jpeg
                            val analyzer=scanner?:openScanner(ctx).also{scanner=it}
                            analyzed++
                            val shot=try{analyzer.analyze(frame,video=true,jpeg=jpeg)}
                            catch(e:PhotoProblem){
                                rejected++
                                status="已跳过 · "+(e.message?:"未入选")
                                history?.record(time,null)
                                return null
                            }
                            val origin=FrameOrigin(video.id,time,hash,shot.quality)
                            val c=VideoCandidate(time/1000,shot.ref.copy(origin=origin),shot.pose,shot.quality)
                            recent=Choice(c,jpeg,shot.avatar)
                            val result=FrameAnalysis(c,requireNotNull(shot.crop))
                            history?.record(time,result)
                            return result
                        }finally{if(!frame.isRecycled)frame.recycle()}
                    }
                    if(us==null)unreadable++
                    else if(!visited.add(us) || saved.saved(us)){
                        duplicate++;status="跳过重复帧"
                    }else{
                        val result=inspect(us)
                        if(result!=null){
                            val candidate=result.candidate
                            if(saved.redundant(candidate.ref)){
                                duplicate++;status="已在角色库"
                            }else if(pool.add(candidate)){
                                recent?.let{pictures[us]=it}
                                crops[us]=result.crop
                                accepted=true
                                changed=true
                                status=(if(recent==null)"复用 · " else "")+candidate.ref.view.title
                            }else{
                                rejected++;status="相似或不匹配"
                            }
                        }
                    }
                    val now=android.os.SystemClock.elapsedRealtime()
                    if(i==0 || i==times.lastIndex || now-last>=175){
                        checkStop()
                        if(changed){
                            val best=pool.best()
                            val rebuilt=best.mapNotNull(::materialize)
                            // Do not silently substitute another face for a
                            // missing majority anchor.
                            choices=if(rebuilt.size==best.size)rebuilt else emptyList()
                            if(rebuilt.size!=best.size){unreadable++;status="回读失败，请重新筛选"}
                            changed=false
                        }
                        if(accepted && choices.any{it.candidate.ref.origin?.ptsUs==us})status="已入选 · $status"
                        val state=ScanUpdate(i+1,times.size,us?.div(1000)?:ms,analyzed,reused,duplicate,rejected,
                            unreadable,choices,image,status,history?.available!=false)
                        latest=state
                        progress(state)
                        last=now
                    }
                }
            }
        }finally{scanner?.close()}
        return requireNotNull(latest)
    }

    fun fromChoices(name:String,role:Role?,selected:List<Choice>):Enrollment {
        require(selected.isNotEmpty())
        val photos=role?.photos.orEmpty().toMutableList()
        for(choice in selected){
            val ref=choice.candidate.ref
            require(photos.importSlot(ref)==photos.size)
            photos+=ref
        }
        val next=role?.copy(photos=photos)?:Role(UUID.randomUUID().toString(),name,selected.first().avatar,photos)
        return Enrollment(next,emptyList(),selected.associate{requireNotNull(it.candidate.ref.info).id to it.jpeg})
    }
}
