import cn.lumina.player.*;
import java.io.*;
import java.nio.*;
import java.util.*;

// Desktop counterpart of PlanRender. The host supplies MediaPipe landmarks,
// SFace inference and EGL. Use the app's alignment, plan, mesh and scoring.
public class PlanStream {
    static final DataInputStream in=new DataInputStream(new BufferedInputStream(System.in));
    static final DataOutputStream out=new DataOutputStream(new BufferedOutputStream(System.out));
    static int w,h;
    static float[] floats(int n) throws IOException {
        float[] a=new float[n];
        for(int i=0;i<n;i++)a[i]=in.readFloat();
        return a;
    }
    static void write(float[] a) throws IOException {
        out.writeInt(a.length);
        ByteBuffer b=ByteBuffer.allocate(a.length*4).order(ByteOrder.LITTLE_ENDIAN);
        b.asFloatBuffer().put(a);
        out.write(b.array());
    }
    static void write(FloatBuffer b) throws IOException {
        float[] v=new float[b.remaining()];b.duplicate().get(v);write(v);
    }
    static float[] identity(PhotoFace face,ByteBuffer pixels) throws IOException {
        ByteBuffer crop=ByteBuffer.allocate(112*112*3*4).order(ByteOrder.LITTLE_ENDIAN);
        FaceCrop.Companion.align(face.getP(),w,h).sample(pixels,w,h,crop.asFloatBuffer(),false);
        out.write(crop.array());out.flush();
        return floats(128);
    }
    record Shot(PhotoFace face,ByteBuffer raw,float[] vector,ViewPose pose,PlanProbe probe,Sample sample){}
    static TrialScore render(List<Shot> shots, BeautyPlan base,BeautyPlan plan) throws IOException {
        var look=plan.getLook();
        var makeup=look.getMakeup();
        out.writeInt(makeup.getEye().getCode());
        out.writeInt(makeup.getLip().getCode());
        out.writeInt(makeup.getBlush().getCode());
        out.writeInt(makeup.getContour().getCode());
        write(Arrays.copyOf(look.values(),8));write(look.getUniforms());
        var mesh=new FaceMesh(false);
        List<TrialReading> readings=new ArrayList<>();
        for(Shot s:shots){
            var sample=s.sample();
            if(!mesh.update(sample,sample.getTime(),w,h,look,sample.getGuide(),true))
                throw new IllegalStateException("Empty mesh");
            out.writeFloat(mesh.getFaceHeight());
            write(mesh.getFill());write(mesh.getCut());write(mesh.getLips());
            write(Arrays.copyOf(mesh.getEyes(),8));write(Arrays.copyOf(mesh.getPose(),16));
            write(mesh.getContent());write(Arrays.copyOf(mesh.getFeatures(),8));
            write(Arrays.copyOf(mesh.getLids(),8));write(Arrays.copyOf(mesh.getAdaptive(),8));
            out.flush();
            byte[] rgba=new byte[w*h*4];in.readFully(rgba);
            var result=ByteBuffer.wrap(rgba);
            float[] vec=identity(s.face(),result);
            readings.add(s.probe().measure(result,RoleShapeKt.cosine(s.vector(),vec),base));
        }
        return new TrialScore(readings);
    }
    static void report(String label,TrialResult trial) {
        if(trial==null)return;
        var q=trial.getScore();
        System.err.printf(Locale.ROOT,"%s score=%.3f minCos=%.5f maxLoss=%.4f jump=%s flicker=%s safe=%s%n",
            label,trial.getValue(),q.getIdentity(),q.getLoss(),q.getJump(),q.getFlicker(),q.getSafe());
        for(var r:q.getReadings())System.err.printf(Locale.ROOT,
            "  %s %s cos=%.5f loss=%.4f shift=%s%n",r.getVideo()?"clip":"ref",r.getView(),
            r.getSimilarity(),r.getDetailLoss(),r.getContourShift());
    }
    public static void main(String[] args) throws IOException {
        w=in.readInt();h=in.readInt();
        int n=in.readInt(),dt=in.readInt();
        List<ReferenceFace> refs=new ArrayList<>();
        List<SkinSample> skin=new ArrayList<>();
        List<Shot> shots=new ArrayList<>();
        for(int i=0;i<n;i++){
            boolean clip=i>=n-3;
            var face=new PhotoView(0,0,w,h,0).project(floats(468*3),w,h);
            if(face.problem(w,h)!=null)throw new IllegalArgumentException(face.problem(w,h));
            byte[] rgba=new byte[w*h*4];in.readFully(rgba);
            var raw=ByteBuffer.wrap(rgba);
            var vector=identity(face,raw);
            if(!refs.isEmpty() && RoleShapeKt.cosine(refs.get(0).getVector(),vector)<.38)
                throw new IllegalArgumentException("Unmatched frame "+i);
            var pose=ViewPose.Companion.from(face.getP(),w,h);
            if(!clip){
                var info=new PhotoInfo(UUID.randomUUID(),w,h,face.distance(33,263),face.getMissed());
                refs.add(new ReferenceFace(vector,RoleShape.Companion.canonical(face.getXyz()),pose.getCategory(),info));
                skin.add(SkinSample.Companion.measure(face,w,h,(x,y)->{
                    int j=(y*w+x)*4;
                    return (rgba[j]&255)<<16 | (rgba[j+1]&255)<<8 | (rgba[j+2]&255);
                }));
            }
            shots.add(new Shot(face,raw,vector,pose,new PlanProbe(raw,w,h,face,clip),null));
        }
        Role role=new Role("test","test",new byte[]{1},refs);
        Object track=new Object();
        var filter=new RolePoseFilter();
        for(int i=0;i<n;i++){
            var s=shots.get(i);
            boolean clip=i>=n-3;
            var token=clip?track:new Object();
            long pts=(long)dt*i;
            var pose=filter.observe(token,pts,s.pose());
            var p=role.project(s.face().getP(),w,h,pose);
            var sample=new Sample(clip?n:i,pts,List.of(p),PortraitKt.contentRect(s.raw(),w,h),
                Guide.Companion.video(s.raw(),w,h),new RoleMatch(token,null,null,pose));
            shots.set(i,new Shot(s.face(),s.raw(),s.vector(),pose,s.probe(),sample));
        }
        var analysis=PlanAnalysis.Companion.generate(refs,skin);
        var base=analysis.getPlans().get(PlanStyle.valueOf(args[0]).ordinal());
        var result=PlanOptimizer.INSTANCE.search(base,()->{
            var r=Runtime.getRuntime();return r.totalMemory()-r.freeMemory();
        },(plan,index)->{
            try{return render(shots,base,plan);}
            catch(IOException e){throw new UncheckedIOException(e);}
        });
        out.writeInt(-1);out.flush();
        report("base",result.getInitial());
        for(var run:result.getRuns()){
            System.err.printf("%s renders=%d ms=%d sampledJvmHeap=%d%n",run.getName(),run.getRenders(),
                run.getMs(),run.getPeakBytes());
            report(run.getName(),run.getBest());
        }
        if(result.getBest()!=null && !result.getBest().getScore().getSafe())throw new AssertionError();
        System.err.println("Selected "+(result.getBest()==null?"initial":result.getBest().getPlan().getLevels()));
    }
}
