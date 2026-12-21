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

internal class PhotoProblem(message:String):Exception(message)

internal object RoleImport {
    private fun read(ctx:Context,uri:Uri):Bitmap {
        val resolver=ctx.contentResolver
        require(uri.scheme=="content")
        if(Build.VERSION.SDK_INT>=28){
            val source=ImageDecoder.createSource(resolver,uri)
            return ImageDecoder.decodeBitmap(source){decoder,info,_->
                decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(ceil(max(info.size.width,info.size.height)/1280.0).toInt().coerceAtLeast(1))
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

    fun enroll(ctx:Context,uris:List<Uri>,old:Role?,name:String,progress:(Int)->Unit):Pair<Role,List<String>> {
        val photos=old?.photos?.toMutableList()?:mutableListOf()
        var thumb=old?.cover
        val failures=mutableListOf<String>()
        val options=FaceLandmarker.FaceLandmarkerOptions.builder().setNumFaces(2)
            .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build()).build()
        IdentityModel(ctx.assets.open("sface.onnx").use{it.readBytes()}).use { model->
            FaceLandmarker.createFromOptions(ctx,options).use { detector->
                for((index,uri) in uris.withIndex()){
                    if(Thread.interrupted())throw InterruptedException()
                    progress(index+1)
                    try{
                        val decoded=read(ctx,uri)
                        val bmp=if(decoded.config==Bitmap.Config.ARGB_8888)decoded
                            else decoded.copy(Bitmap.Config.ARGB_8888,false)?:throw PhotoProblem("图片无法解码")
                        val w=bmp.width;val h=bmp.height
                        // BitmapImageBuilder owns the bitmap until image.close().
                        BitmapImageBuilder(bmp).build().use { image->
                            val found=detector.detect(image).faceLandmarks()
                            if(found.isEmpty())throw PhotoProblem("未找到人脸")
                            if(found.size!=1)throw PhotoProblem("请使用单人照")
                            val face=found.single()
                            val p=FloatArray(2*face.size);val xyz=FloatArray(3*MESH_SIZE)
                            face.forEachIndexed{i,q->
                                p[2*i]=q.x();p[2*i+1]=q.y()
                                if(i<MESH_SIZE){xyz[3*i]=q.x()*w;xyz[3*i+1]=q.y()*h;xyz[3*i+2]=q.z()*w}
                            }
                            if(hypot((p[66]-p[526])*w,(p[67]-p[527])*h)<32f ||
                                contour.any{p[2*it] !in 0f..1f || p[2*it+1] !in 0f..1f})
                                throw PhotoProblem("脸太小或不完整")
                            // Native ARGB_8888 stores R, G, B, A bytes on all supported
                            // little-endian Android ABIs. Strip any padded row stride.
                            val pixels=direct(bmp.byteCount)
                            bmp.copyPixelsToBuffer(pixels)
                            if(bmp.rowBytes!=w*4){
                                val row=ByteArray(w*4)
                                for(y in 1 until h){
                                    pixels.position(y*bmp.rowBytes);pixels.get(row)
                                    pixels.position(y*w*4);pixels.put(row)
                                }
                            }
                            pixels.rewind()
                            val vector=model.vector(p,pixels,w,h)?:throw PhotoProblem("请换清晰照片")
                            if(photos.isNotEmpty()){
                                if(cosine(photos.first().vector,vector)<.38f)throw PhotoProblem("与首张照片不匹配")
                                if(photos.any{cosine(it.vector,vector)>.9999f})throw PhotoProblem("重复照片")
                            }
                            val ref=ReferenceFace(vector,RoleShape.canonical(xyz))
                            if(thumb==null)thumb=cover(bmp,p)
                            photos.add(ref)
                        }
                    }catch(e:Exception){
                        failures.add("第 ${index+1} 张 · "+((e as? PhotoProblem)?.message?:"无法读取或识别"))
                    }
                }
            }
        }
        if(photos.size==(old?.photos?.size?:0))throw PhotoProblem(failures.joinToString("\n"))
        return Role(old?.id?:UUID.randomUUID().toString(),name,thumb!!,photos) to failures
    }
}
