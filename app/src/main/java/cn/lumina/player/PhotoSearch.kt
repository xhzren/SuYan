package cn.lumina.player

import kotlin.math.*

internal class PhotoProblem(message:String):Exception(message)

// Detector-only crop. Angle is clockwise, exactly as in Bitmap.createBitmap.
// SFace, the thumbnail and the 3D template always use the unmodified source.
internal data class PhotoView(val left:Int,val top:Int,val width:Int,val height:Int,val angle:Int=0) {
    fun project(raw:FloatArray,w:Int,h:Int):PhotoFace {
        val p=FloatArray(2*MESH_SIZE)
        val xyz=FloatArray(3*MESH_SIZE)
        val depthScale=if(abs(angle)==90)height else width
        repeat(MESH_SIZE){i->
            val u=raw[3*i];val v=raw[3*i+1]
            val x=left+width*when(angle){90->v;-90->1f-v;180->1f-u;else->u}
            val y=top+height*when(angle){90->1f-u;-90->u;180->1f-v;else->v}
            p[2*i]=x/w;p[2*i+1]=y/h
            xyz[3*i]=x;xyz[3*i+1]=y;xyz[3*i+2]=raw[3*i+2]*depthScale
        }
        return PhotoFace(p,xyz)
    }
}

internal class PhotoFace(val p:FloatArray,val xyz:FloatArray) {
    fun x(i:Int)=xyz[3*i]
    fun y(i:Int)=xyz[3*i+1]
    fun distance(i:Int,j:Int)=hypot(x(i)-x(j),y(i)-y(j))
    private fun inside(i:Int)=p[2*i] in 0f..1f && p[2*i+1] in 0f..1f
    val missed get()=contour.count{!inside(it)}
    fun problem(w:Int,h:Int):String? {
        if(xyz.any{!it.isFinite()})return "关键点异常，请换一张清晰照片"
        val span=distance(33,263)
        val height=distance(10,152)
        // Profile foreshortening can compress the eye baseline on a large face.
        if(span<24f || (span<32f && height<80f))return "人脸像素不足，请选原图或更近的照片"
        if(!inside(1) || !inside(61) || !inside(291) ||
            !inside(133) || !inside(362) || !inside(33) || !inside(263))
            return "眼睛、鼻尖或嘴角超出画面，请多保留一些脸部区域"
        if(distance(33,133)<2f || distance(263,362)<2f || distance(61,291)<5f ||
            height/span !in .85f..4.2f || distance(234,454)/height !in .25f..1.65f)
            return "五官定位不稳，请换遮挡较少的角度"
        // Permit a clipped forehead or chin, never a mostly extrapolated face.
        val margin=.18f*height
        if(missed>12 || contour.any{x(it) !in -margin..w+margin || y(it) !in -margin..h+margin})
            return "脸部裁切过多，请多保留额头、下巴和两侧脸颊"
        return null
    }
}

internal object PhotoSearch {
    private fun patches(w:Int,h:Int):List<PhotoView> {
        val side=min(w,h)
        if(side<64)return emptyList()
        if(max(w,h)<side*1.20f){
            val n=(side*.74f).roundToInt()
            return listOf(PhotoView((w-n)/2,(h-n)/2,n,n))
        }
        // Overlap the middle. Quarter centres also cover pillarboxed videos
        // and the individual panes of a wide screenshot.
        return listOf(.25f,.5f,.75f).map{t->
            fun start(n:Int)=(n*t-side*.5f).roundToInt().coerceIn(0,n-side)
            PhotoView(start(w),start(h),side,side)
        }.distinct()
    }

    fun find(w:Int,h:Int,scan:(PhotoView)->List<FloatArray>):PhotoFace {
        var issue:String?=null
        var anchor:PhotoFace?=null
        fun group(views:List<PhotoView>):PhotoFace? {
            var best:PhotoFace?=null
            for(view in views){
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                val found=scan(view)
                if(found.size>1)throw PhotoProblem("检测到多张人脸，请使用单人照")
                val raw=found.singleOrNull()?:continue
                if(raw.size<3*MESH_SIZE)continue
                val face=view.project(raw,w,h)
                val old=anchor
                // Overlapping windows may find the same face. Do not silently
                // pick one of two distinct people from separate regions.
                if(old!=null && hypot(old.x(1)-face.x(1),old.y(1)-face.y(1))>
                    .42f*min(old.distance(10,152),face.distance(10,152)))
                    throw PhotoProblem("检测到不同位置的人脸，请使用单人照")
                if(old==null && face.xyz.all{it.isFinite()})anchor=face
                val reason=face.problem(w,h)
                if(reason!=null){
                    if(issue==null)issue=reason
                    continue
                }
                val prior=best
                if(prior==null || face.missed<prior.missed)best=face
            }
            return best
        }
        val full=PhotoView(0,0,w,h)
        group(listOf(full))?.let{return it}
        val windows=patches(w,h)
        for(angle in intArrayOf(0,90,-90,180)){
            if(angle!=0)group(listOf(full.copy(angle=angle)))?.let{return it}
            group(windows.map{it.copy(angle=angle)})?.let{return it}
        }
        throw PhotoProblem(issue?:"未检测到人脸，请选光线清楚、遮挡较少的单人照")
    }
}
