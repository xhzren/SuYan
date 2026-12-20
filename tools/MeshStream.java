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
    if(args.length>1) {
      EyeStyle style=EyeStyle.valueOf(args[1]);
      look=look.withEye(style,args.length>2?Integer.parseInt(args[2]):style.getInitial());
    }
    out.writeInt(look.getEye().getCode());
    write(Arrays.copyOf(look.values(),8));write(look.getUniforms());out.flush();
    FaceMesh mesh=new FaceMesh();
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
  }
}
