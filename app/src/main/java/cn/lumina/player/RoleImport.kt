package cn.lumina.player

import android.content.Context
import android.graphics.*
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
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
    private fun preview(bitmap:Bitmap):ByteArray {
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
        val x=(p[8]*w-size/2).roundToInt().coerceIn(0,w-size)
        val y=(p[9]*h-size/2).roundToInt().coerceIn(0,h-size)
        val small=Bitmap.createBitmap(144,144,Bitmap.Config.ARGB_8888)
        Canvas(small).drawBitmap(bitmap,Rect(x,y,x+size,y+size),Rect(0,0,144,144),Paint(Paint.FILTER_BITMAP_FLAG))
        return ByteArrayOutputStream().also{small.compress(Bitmap.CompressFormat.JPEG,87,it)}.toByteArray()
    }

    private class Shot(val ref:ReferenceFace,val pose:ViewPose,val jpeg:ByteArray,val avatar:ByteArray,
                       val quality:Float,val measured:MeasuredPhoto?)

    private class Scanner(val model:IdentityModel,val detector:FaceLandmarker){
        private var buffer=direct(0)

        fun analyze(decoded:Bitmap,video:Boolean=false,measure:Boolean=false):Shot {
            val bmp=if(decoded.config==Bitmap.Config.ARGB_8888)decoded
                else decoded.copy(Bitmap.Config.ARGB_8888,false)?:throw PhotoProblem("图片无法解码")
            val w=bmp.width;val h=bmp.height
            // The MPImage owns its bitmap until close. Keep only small JPEGs
            // and measurements between frames, and reuse the RGBA scratch area.
            return BitmapImageBuilder(bmp).build().use{image->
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
                val face=if(video){
                    // Skip ambiguous frames. Never search a single-person
                    // patch inside a group shot during unattended sampling.
                    val raw=detect(image).singleOrNull()?:throw PhotoProblem("需要单人画面")
                    if(raw.size<3*MESH_SIZE)throw PhotoProblem("关键点不完整")
                    full.project(raw,w,h).also{it.problem(w,h)?.let{problem->throw PhotoProblem(problem)}}
                }else PhotoSearch.find(w,h){view->
                    if(view==full)detect(image) else {
                        val matrix=Matrix().apply{setRotate(view.angle.toFloat())}
                        val patch=Bitmap.createBitmap(bmp,view.left,view.top,view.width,view.height,matrix,false)
                        BitmapImageBuilder(patch).build().use{detect(it)}
                    }
                }
                val p=face.p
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
                var quality=1f
                val vector=model.vector(p,buffer,w,h){rgb->
                    if(video)quality=VideoSelection.quality(face,rgb)
                    quality>0f
                }?:throw PhotoProblem("请换清晰照片")
                val info=PhotoInfo(UUID.randomUUID(),w,h,face.distance(33,263),face.missed)
                val pose=ViewPose.from(p,w,h)
                val xyz=try{RoleShape.canonical(face.xyz)}
                    catch(_:IllegalArgumentException){throw PhotoProblem("三维轮廓不稳定，请换一张清晰照片")}
                val ref=ReferenceFace(vector,xyz,pose.category,info)
                val measurement=if(!measure)null else MeasuredPhoto(
                    TargetPhoto.measure(info,ref.view,ref.xyz,face,bmp::getPixel),vector,pose,
                    face.distance(13,14)/face.distance(61,291))
                Shot(ref,pose,preview(bmp),if(measure)byteArrayOf() else cover(bmp,p),quality,measurement)
            }
        }
    }

    private fun <T> scan(ctx:Context,block:(Scanner)->T):T {
        val options=FaceLandmarker.FaceLandmarkerOptions.builder().setNumFaces(2)
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build()).build()
        IdentityModel(ctx.assets.open("sface.onnx").use{it.readBytes()}).use{model->
            FaceLandmarker.createFromOptions(ctx,options).use{detector->return block(Scanner(model,detector))}
        }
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

    fun video(ctx:Context,uri:Uri,role:Role?,progress:(Int,Int)->Unit):List<Choice>{
        require(uri.scheme=="content")
        val reader=MediaMetadataRetriever()
        try{
            reader.setDataSource(ctx,uri)
            val times=VideoSelection.times(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?:0)
            val frames=mutableListOf<Choice>()
            scan(ctx){scanner->
                for((i,ms) in times.withIndex()){
                    if(Thread.currentThread().isInterrupted)throw InterruptedException()
                    progress(i+1,times.size)
                    val frame=try{
                        if(Build.VERSION.SDK_INT>=27)
                            reader.getScaledFrameAtTime(ms*1000,MediaMetadataRetriever.OPTION_CLOSEST,960,960)
                        else reader.getFrameAtTime(ms*1000,MediaMetadataRetriever.OPTION_CLOSEST)
                    }catch(_:IllegalArgumentException){null}?:continue
                    try{
                        val bmp=if(max(frame.width,frame.height)<=960)frame else {
                            val scale=960f/max(frame.width,frame.height)
                            Bitmap.createScaledBitmap(frame,max(1,(frame.width*scale).roundToInt()),
                                max(1,(frame.height*scale).roundToInt()),true)
                        }
                        val shot=scanner.analyze(bmp,video=true)
                        frames+=Choice(VideoCandidate(ms,shot.ref,shot.pose,shot.quality),shot.jpeg,shot.avatar)
                    }catch(_:PhotoProblem){ /* Try the next timestamp. */ }
                    finally{if(!frame.isRecycled)frame.recycle()}
                }
            }
            val selected=VideoSelection.select(frames.map{it.candidate},role?.photos.orEmpty())
            if(selected.isEmpty())throw PhotoProblem("未找到可用的新角度，请换一段清晰、光线均匀的单人视频")
            return selected.map{candidate->frames.first{it.candidate===candidate}}
        }finally{reader.release()}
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
