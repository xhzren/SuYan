import cn.lumina.player.*;
import java.io.*;
import java.nio.*;
import java.util.*;
// Headless test bridge. Run with the Gradle-compiled Kotlin classes on the classpath.
public class MeshStream {
  static DataOutputStream out = new DataOutputStream(new BufferedOutputStream(System.out));
  static void write(float[] a) throws IOException {
    out.writeInt(a.length);
    ByteBuffer buf=ByteBuffer.allocate(a.length*4).order(ByteOrder.nativeOrder());
    buf.asFloatBuffer().put(a);out.write(buf.array());
  }
  static void write(FloatBuffer buf) throws IOException {
    float[] data=new float[buf.remaining()]; buf.duplicate().get(data);write(data);
  }
  // Optional second half of a frame transaction. Keep the same per-track
  // hue filter on both sides of the temporal whitening comparison.
  static class WhiteReplay {
    final WhiteningMotion motion=new WhiteningMotion();
    SkinMatte[] prior=new SkinMatte[2];
    void process(DataInputStream in,Sample sample,int time,Guide guide,FaceMesh mesh,boolean valid) throws IOException {
      var next=new SkinMatte[2];
      var c=new Complexion[2];
      for(int i=0;i<2;i++){
        var hint=new Complexion(in.readFloat(),in.readFloat());
        var track=valid?mesh.getVisibleTracks()[i]:null;
        c[i]=Complexion.Companion.getNONE();
        if(track==null || hint.getConfidence()<0)continue;
        var token=track.getIdentity();
        SkinMatte last=null;
        for(var old:prior)if(old!=null && old.getToken()==token)last=old;
        c[i]=hint.filtered(last,token,time);
        next[i]=new SkinMatte(token,time,ByteBuffer.allocate(0),null,c[i]);
      }
      prior=next;
      if(sample==null)motion.reset();
      var f=sample==null?WhiteFrame.Companion.getOFF():motion.frame(sample,time,guide,mesh,valid,c[0],c[1]);
      write(new float[]{c[0].getHue(),c[0].getConfidence(),c[1].getHue(),c[1].getConfidence(),
          f.getGain(),f.getFirst().getHue(),f.getFirst().getConfidence(),f.getSecond().getHue(),f.getSecond().getConfidence()});
      if(!valid)write(mesh.getContent());
      out.flush();
    }
  }
  // Request the exact Kotlin-selected crop from the Python model host.
  static List<float[]> detect(DataInputStream input,Tile tile) {
    try {
      out.writeInt(tile==null?-1:tile.getSide());
      if(tile!=null){
        out.writeInt(tile.getLeft());out.writeInt(tile.getTop());
        out.writeInt(tile.getTurn());out.writeBoolean(tile.getMirror());out.writeBoolean(tile.getProfile());
      }
      out.flush();
      int n=input.readInt();
      ArrayList<float[]> faces=new ArrayList<>();
      for(int j=0;j<n;j++){
        float[] a=new float[956];
        for(int i=0;i<a.length;i++)a[i]=input.readFloat();
        faces.add(a);
      }
      return faces;
    } catch(IOException e){throw new UncheckedIOException(e);}
  }
  // Optional in-memory enrollment for headless selected-role regressions.
  static Role enroll(DataInputStream input,IdentityModel model) throws IOException {
    List<ReferenceFace> refs=new ArrayList<>();
    for(int n=input.readInt();n>0;n--){
      int w=input.readInt(),h=input.readInt();
      float[] xyz=new float[468*3];
      for(int k=0;k<xyz.length;k++)xyz[k]=input.readFloat();
      var face=new PhotoView(0,0,w,h,0).project(xyz,w,h);
      var image=ByteBuffer.wrap(input.readNBytes(4*w*h));
      var vector=model.vector(face.getP(),image,w,h,null);
      if(face.problem(w,h)!=null || vector==null ||
          (!refs.isEmpty() && RoleShapeKt.cosine(refs.get(0).getVector(),vector)<.38))
        throw new IllegalArgumentException("Reference "+(refs.size()+1)+": "+(face.problem(w,h)!=null?face.problem(w,h):"identity mismatch"));
      var view=ViewPose.Companion.from(face.getP(),w,h);
      var info=new PhotoInfo(UUID.randomUUID(),w,h,face.distance(33,263),face.getMissed());
      refs.add(new ReferenceFace(vector,RoleShape.Companion.canonical(face.getXyz()),view.getCategory(),info));
    }
    return new Role("test","test",new byte[]{1},refs);
  }
  public static void main(String[] args) throws IOException {
    var input = new DataInputStream(new BufferedInputStream(System.in));
    var look= new Look();
    if(args.length>0 && (args[0].startsWith("whiten-only=") || args[0].startsWith("small-face-only="))){
      Knob knob=args[0].startsWith("whiten-only=")?Knob.LIGHT:Knob.SMALL;
      int level=Integer.parseInt(args[0].substring(args[0].indexOf('=')+1));
      if(args.length!=1 || level<0 || level>100)throw new IllegalArgumentException("Single effect: 0..100");
      // Zero the look before mesh.update: slim, nose and eyes are baked into the pose.
      float[] levels=new float[Knob.values().length];
      levels[knob.ordinal()]=level/100f;
      look=Look.Companion.from(levels,Finish.STANDARD,new Makeup());
    }else if(args.length>0)look=Look.Companion.getLooks().get(args[0]);
    for(int i=1;i<args.length;i+=3){
      var slot=MakeupSlot.valueOf(args[i]);
      String name=args[i+1];
      var style=slot.getOptions().stream().filter(s->s.getName().equals(name)).findFirst().orElseThrow();
      int strength=args[i+2].isEmpty()?style.getInitial():Integer.parseInt(args[i+2]);
      look=look.withStyle(style,strength);
    }
    var makeup=look.getMakeup();
    out.writeInt(makeup.getEye().getCode());
    out.writeInt(makeup.getLip().getCode());
    out.writeInt(makeup.getBlush().getCode());
    out.writeInt(makeup.getContour().getCode());
    write(Arrays.copyOf(look.values(),8));write(look.getUniforms());out.flush();
    boolean live=Boolean.getBoolean("lumina.checkLayer");
    String sface=System.getProperty("lumina.sface");
    var identity=sface==null?null:new IdentityModel(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(sface)));
    var role=identity==null?null:enroll(input,identity);
    var gate=new RoleGate();
    var poses=new RolePoseFilter();
    FaceMesh mesh=new FaceMesh(live);
    var white=Boolean.getBoolean("lumina.whiteReplay")?new WhiteReplay():null;
    int treated=0,original=0;
    FaceSearch search=new FaceSearch();
    String model=System.getProperty("lumina.distant");
    DistantDetector detector=model==null?null:new DistantDetector(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(model)));
    // Fault injection happens after FaceSearch so both runs receive the
    // same model input and crop history. Always register to the current image.
    boolean delayed=Boolean.getBoolean("lumina.delayOneFrame");
    Sample s=null;
    Guide lastGuide=null;
    int epoch=1;
    int lastPts=-1;
    float lastWidth=0,lastSlim=0,maxWidthJump=0,maxSlimJump=0;
    while (true) {
      int w=input.readInt();
      if (w==0)break;
      int h=input.readInt(),pts=input.readInt(),sw=input.readInt(),sh=input.readInt(),n=input.readInt();
      ByteBuffer image=ByteBuffer.wrap(input.readNBytes(sw*sh*4));
      Guide guide=Guide.Companion.video(image,sw,sh);
      boolean cut=SceneBoundary.changed(lastGuide,guide);
      lastGuide=guide;
      if(cut)epoch++;
      out.writeBoolean(cut);out.flush();
      Sample previous=s;
      // A cut may reserve a detector slot even on a skipped sample.
      if(n>=0 || cut){
        var content=PortraitKt.contentRect(image,sw,sh);
        var observed=search.analyze(sw,sh,epoch,pts,guide,content,role==null && n==0,()->{
          if(detector!=null)return detector.propose(image,sw,sh);
          try {
            out.writeInt(-3);out.flush();
            var hints=new ArrayList<FaceHint>();
            for(int count=input.readInt();count>0;count--){
              float x=input.readFloat(),y=input.readFloat(),width=input.readFloat(),height=input.readFloat();
              float score=input.readFloat();
              float[] keypoints=new float[10];
              for(int k=0;k<10;k++)keypoints[k]=input.readFloat();
              hints.add(new FaceHint(x,y,width,height,score,keypoints));
            }
            return hints;
          }catch(IOException e){throw new UncheckedIOException(e);}
        },tile->detect(input,tile));
        List<float[]> faces=observed.getFaces();
        if(n==1 || n==-2)faces=Collections.emptyList();
        out.writeInt(0);out.writeInt(faces.size());out.flush();
        RoleMatch match=null;
        if(role!=null){
          var face=gate.select(faces,guide,pts,epoch,p->{
            var v=identity.vector(p,image,sw,sh,null);
            return v==null?-1f:role.score(v);
          });
          var pose=face==null?null:poses.observe(gate.getToken(),pts,ViewPose.Companion.from(face,sw,sh));
          match=new RoleMatch(face==null?null:gate.getToken(),null,null,pose,role.getId(),gate.getOtherFace());
          faces=face==null?List.of():List.of(role.project(face,sw,sh,pose,content));
        }
        s=role==null && n==0 ? observed : new Sample(epoch,pts,faces,content,guide,match);
      }
      Sample available=delayed && previous!=null ? previous : s;
      boolean valid=available!=null && available.getEpoch()==epoch &&
          mesh.update(available,pts,w,h,look,guide);
      if(live){
        if(valid)treated++;else original++;
        float width=valid?mesh.getPose()[4]:0;
        float slim=valid?mesh.getPose()[6]:0;
        if(width>0 && lastWidth>0)maxWidthJump=Math.max(maxWidthJump,Math.abs(width/lastWidth-1));
        if(lastPts>=0)maxSlimJump=Math.max(maxSlimJump,Math.abs(slim-lastSlim));
        lastWidth=width;lastSlim=slim;lastPts=pts;
      }
      out.writeBoolean(valid);
      if(valid){
        out.writeFloat(mesh.getFaceHeight());
        write(mesh.getFill());write(mesh.getCut());write(mesh.getLips());
        write(Arrays.copyOf(mesh.getEyes(),8*mesh.getNf()));
        write(Arrays.copyOf(mesh.getPose(),16*mesh.getNf()));
        write(mesh.getContent());write(Arrays.copyOf(mesh.getFeatures(),8*mesh.getNf()));
        write(Arrays.copyOf(mesh.getLids(),8*mesh.getNf()));
        write(Arrays.copyOf(mesh.getAdaptive(),8*mesh.getNf()));
        write(Arrays.copyOf(mesh.getLowerFace(),4*mesh.getNf()));
        if(role!=null)write(mesh.getOtherFace());
      }
      out.flush();
      if(white!=null)white.process(input,available!=null && available.getEpoch()==epoch?available:null,pts,guide,mesh,valid);
    }
    if(identity!=null)identity.close();
    if(detector!=null)detector.close();
    if(live)System.err.printf(Locale.ROOT,
        "Full frame: treated=%d original=%d max width change=%.2f%% max slim change=%.4f%n",
        treated,original,100*maxWidthJump,maxSlimJump);
  }
}
