import cn.lumina.player.*;
import java.io.*;
import java.nio.*;
import java.util.*;

// Stream the app's exact timestamps and aligned RGB planes to the desktop
// detector host. Output aggregate counts and chosen poses, never embeddings.
public class VideoStream {
    // Request only full, rotated detector inputs. Keep the pixel source and
    // measurements in unrotated coordinates, as on Android.
    private static List<float[]> detect(DataInputStream in,DataOutputStream out,PhotoView view){
        try{
            out.writeInt(view.getAngle());
            out.flush();
            int count=in.readInt();
            List<float[]> result=new ArrayList<>();
            for(int n=0;n<count;n++){
                float[] raw=new float[468*3];
                for(int i=0;i<raw.length;i++)raw[i]=in.readFloat();
                result.add(raw);
            }
            return result;
        }catch(IOException e){throw new UncheckedIOException(e);}
    }

    public static void main(String[] args) throws Exception {
        DataInputStream in = new DataInputStream(new BufferedInputStream(System.in));
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(System.out));
        VideoSelection picker = VideoSelection.INSTANCE;
        ByteBuffer crop = ByteBuffer.allocate(3*112*112*4).order(ByteOrder.LITTLE_ENDIAN);
        List<ReferenceFace> first = new ArrayList<>();
        boolean compare = args[0].equals("--pair");
        List<MeasuredPhoto> pair = new ArrayList<>();
        for (int file=compare?1:0; file<args.length; file++) {
            String source = new File(args[file]).getName();
            String id=ScanHistoryKt.digest(new File(args[file]).getCanonicalPath().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            long duration = in.readLong();
            String left = System.getProperty("start"), right = System.getProperty("end");
            long start = left == null ? 0 : Objects.requireNonNull(ClipTime.INSTANCE.parse(left));
            long end = right == null ? duration : Objects.requireNonNull(ClipTime.INSTANCE.parse(right));
            if (end > duration) throw new IllegalArgumentException("End exceeds video duration");
            ClipPlan plan = new ClipPlan(start,end,ScanDepth.valueOf(System.getProperty("depth","QUICK")));
            List<Long> times = plan.times();
            out.writeLong(start);
            out.writeLong(end);
            out.writeInt(times.size());
            for (long time : times) out.writeLong(time);
            out.flush();
            VideoFaceSearch search=new VideoFaceSearch();
            List<VideoCandidate> good = new ArrayList<>();
            Map<UUID,SkinSample> skin = new HashMap<>();
            for (long request : times) {
                long time = in.readLong();
                if (time < 0) continue;
                int w = in.readInt();
                int h = in.readInt();
                PhotoFace face;
                try{
                    face=search.find(w,h,view->detect(in,out,view));
                }catch(Exception e){
                    if(!(e instanceof PhotoProblem))throw e;
                    out.writeInt(1000);
                    out.flush();
                    continue;
                }
                out.writeInt(1001);
                out.flush();
                byte[] pixels = new byte[w*h*4];
                in.readFully(pixels);
                FaceCrop aligned = FaceCrop.Companion.align(face.getP(),w,h);
                float quality = 0;
                if (face.problem(w,h)==null && aligned!=null) {
                    FloatBuffer rgb = crop.asFloatBuffer();
                    aligned.sample(ByteBuffer.wrap(pixels),w,h,rgb,false);
                    quality = compare ? 1 : picker.quality(face,rgb);
                }
                out.writeBoolean(quality>0);
                if (quality>0) out.write(crop.array());
                out.flush();
                if (quality<=0) continue;
                float[] vector = new float[128];
                for (int i=0; i<vector.length; i++) vector[i]=in.readFloat();
                ViewPose pose = ViewPose.Companion.from(face.getP(),w,h);
                PhotoInfo info = new PhotoInfo(UUID.randomUUID(),w,h,face.distance(33,263),face.getMissed());
                FrameOrigin origin=compare ? null : new FrameOrigin(id,time*1000,ScanHistoryKt.digest(pixels),quality);
                ReferenceFace ref = new ReferenceFace(vector,RoleShape.Companion.canonical(face.getXyz()),pose.getCategory(),info,origin);
                good.add(new VideoCandidate(time,ref,pose,quality));
                kotlin.jvm.functions.Function2<Integer,Integer,Integer> rgb=(x,y)->{
                    int i=(y*w+x)*4;
                    return (pixels[i]&255)<<16 | (pixels[i+1]&255)<<8 | (pixels[i+2]&255);
                };
                if (!compare) skin.put(info.getId(),SkinSample.Companion.measure(face,w,h,rgb));
                if (compare) {
                    TargetPhoto stats = TargetPhoto.Companion.measure(info,ref.getView(),ref.getXyz(),face,rgb);
                    pair.add(new MeasuredPhoto(stats,vector,pose,face.distance(13,14)/face.distance(61,291)));
                }
            }
            List<VideoCandidate> picked = picker.select(good,List.of());
            if (compare) {
                if (picked.size()!=1) throw new IllegalArgumentException("Expected one valid face in "+source);
                if (first.isEmpty()) first.add(picked.get(0).getRef());
                continue;
            }
            if (!picked.isEmpty()) {
                List<ReferenceFace> refs = picked.stream().map(VideoCandidate::getRef).toList();
                PlanAnalysis result=PlanAnalysis.Companion.generate(refs,
                    refs.stream().map(ref->skin.get(ref.getInfo().getId())).toList());
                long distinct=result.getPlans().stream().map(BeautyPlan::getLook).distinct().count();
                if (distinct!=6) throw new AssertionError("Expected six distinct plans");
                System.err.printf("%s: skin samples=%d, distinct plans=%d%n",source,result.getSkinCount(),distinct);
            }
            StringJoiner views = new StringJoiner(", ");
            for (VideoCandidate c : picked) views.add(c.getRef().getView()+"@"+c.getTimeMs());
            SavedFrames saved = new SavedFrames(first,id);
            List<VideoCandidate> fresh=good.stream().filter(c->!saved.redundant(c.getRef())).toList();
            String other = first.isEmpty() ? "" : ", additions to first role="+picker.select(fresh,first).size();
            System.err.println(source+": quality="+good.size()+", selected="+picked.size()+" ["+views+"]"+other);
            if (first.isEmpty()) for (VideoCandidate c : picked) first.add(c.getRef());
        }
        if (compare) {
            Role role=new Role("sample","sample",new byte[]{1},first,new RoleTuning(),List.of(),List.of());
            PhotoPair learned=PhotoPair.Companion.learn(role,pair.get(0),pair.get(1));
            Role next=role.copy(role.getId(),role.getName(),role.getCover(),first,role.getTuning(),List.of(),List.of(learned),role.getPlans());
            Catalog book=new Catalog(List.of(next),next.getId());
            Role restored=RoleCodec.INSTANCE.decode(RoleCodec.INSTANCE.encode(book)).getCurrent();
            Look base=new Look();
            Look result=restored.personalize(base,learned.getPose());
            if (restored.getPhotos().size()!=1 || restored.getPairs().size()!=1 ||
                role.personalize(base,learned.getPose())!=base) throw new AssertionError("pair isolation");
            System.err.printf(Locale.ROOT,"pair round-trip, change in light %.4f, smooth %.4f, slim %.4f%n",
                result.getLight()-base.getLight(),result.getSmooth()-base.getSmooth(),result.getSlim()-base.getSlim());
        }
    }
}
