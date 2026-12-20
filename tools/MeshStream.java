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
      if(tile!=null){out.writeInt(tile.getLeft());out.writeInt(tile.getTop());}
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
    LiveMotion gate=new LiveMotion();
    int tracked=0,active=0,segments=0;
    boolean last=false;
    FaceSearch search=new FaceSearch();
    Sample s=null;
    while (true) {
      int w=input.readInt();
      if (w==0)break;
      int h=input.readInt(),pts=input.readInt(),sw=input.readInt(),sh=input.readInt(),n=input.readInt();
      if(n>=0){
        List<float[]> faces=search.locate(sw,sh,1,pts,tile->detect(input,tile));
        out.writeInt(0);out.writeInt(faces.size());out.flush();
        ByteBuffer image=ByteBuffer.wrap(input.readNBytes(sw*sh*4));
        Guide guide=Guide.Companion.from(image,sw,sh);
        s=new Sample(1,pts,faces,PortraitKt.contentRect(image,sw,sh),guide);
      }
      Guide guide=n>=0?s.getGuide():Guide.Companion.from(
          ByteBuffer.wrap(input.readNBytes(sw*sh*4)),sw,sh);
      boolean valid=s!=null && mesh.update(s,pts,w,h,look,guide);
      if(live){
        boolean on=false;
        if(valid){
          tracked++;
          Box b=LivePolicyKt.faceBounds(mesh.getPose(),mesh.getNf(),w,h);
          if(b!=null){
            Box area=new Box(b.getX()*guide.getW()/w,b.getY()*guide.getH()/h,
                Math.max(1,b.getW()*guide.getW()/w),Math.max(1,b.getH()*guide.getH()/h));
            on=gate.moving(guide,area,pts);
          }
        }
        if(on)active++;
        if(on && !last)segments++;
        last=on;
      }
      out.writeBoolean(valid);
      if(valid){
        out.writeFloat(mesh.getFaceHeight());
        write(mesh.getFill());write(mesh.getCut());write(mesh.getLips());
        write(Arrays.copyOf(mesh.getEyes(),8*mesh.getNf()));
        write(Arrays.copyOf(mesh.getPose(),16*mesh.getNf()));
        write(mesh.getContent());write(Arrays.copyOf(mesh.getFeatures(),8*mesh.getNf()));
        write(Arrays.copyOf(mesh.getLids(),8*mesh.getNf()));
      }
      out.flush();
    }
    if(live)System.err.printf("Layer check: tracked=%d active=%d segments=%d%n",tracked,active,segments);
  }
}
