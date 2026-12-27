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
  public static void main(String[] args) throws IOException {
    var input = new DataInputStream(new BufferedInputStream(System.in));
    var look= new Look();
    if(args.length>0)look=Look.Companion.getLooks().get(args[0]);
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
    FaceMesh mesh=new FaceMesh(live);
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
        List<float[]> faces=search.locate(sw,sh,epoch,pts,()->{
          if(detector!=null)return detector.propose(image,sw,sh);
          try {
            out.writeInt(-3);out.flush();
            var hints=new ArrayList<FaceHint>();
            for(int count=input.readInt();count>0;count--)
              hints.add(new FaceHint(input.readFloat(),input.readFloat(),input.readFloat(),input.readFloat(),input.readFloat()));
            return hints;
          }catch(IOException e){throw new UncheckedIOException(e);}
        },tile->detect(input,tile));
        if(n==1 || n==-2)faces=Collections.emptyList();
        out.writeInt(0);out.writeInt(faces.size());out.flush();
        s=new Sample(epoch,pts,faces,PortraitKt.contentRect(image,sw,sh),guide);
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
      }
      out.flush();
    }
    if(detector!=null)detector.close();
    if(live)System.err.printf(Locale.ROOT,
        "Full frame: treated=%d original=%d max width change=%.2f%% max slim change=%.4f%n",
        treated,original,100*maxWidthJump,maxSlimJump);
  }
}
