import cn.lumina.player.*;
import java.io.*;
import java.util.*;

// Feed normalized landmarks to the app's enrollment checks. No identity vectors,
// photos or coordinates are saved. The Android decoder and SFace are excluded.
public class PhotoStream {
    static final DataInputStream input = new DataInputStream(new BufferedInputStream(System.in));
    static List<float[]> scan(PhotoView v) {
        System.out.printf("scan %d %d %d %d %d%n", v.getLeft(), v.getTop(), v.getWidth(),
                          v.getHeight(), v.getAngle());
        try {
            int count = input.readInt();
            List<float[]> found = new ArrayList<>();
            for (int f = 0; f < count; ++f) {
                float[] xyz = new float[468 * 3];
                for (int i = 0; i < xyz.length; ++i) xyz[i] = input.readFloat();
                found.add(xyz);
            }
            return found;
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    public static void main(String[] args) throws IOException {
        while (true) {
            int w = input.readInt();
            if (w == 0) return;
            int h = input.readInt();
            try {
                PhotoFace f = PhotoSearch.INSTANCE.find(w, h, PhotoStream::scan);
                RoleShape.Companion.canonical(f.getXyz());
                if (FaceCrop.Companion.align(f.getP(),w,h) == null)
                    System.out.println("reject alignment");
                else
                    System.out.println("pass " + ViewPose.Companion.from(f.getP(),w,h).getCategory());
            } catch (Exception e) {
                if (!(e instanceof PhotoProblem || e instanceof IllegalArgumentException)) throw new RuntimeException(e);
                System.out.println("reject " + e.getMessage());
            }
        }
    }
}
