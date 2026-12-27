import com.phoneuse.live.VoiceGate;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

/** Run via tools/check-wake.sh. This measures discrimination on synthetic clips only. */
public class WakeProbe {
    private static float[] load(Path dir, String name) throws Exception {
        var data = ByteBuffer.wrap(Files.readAllBytes(dir.resolve(name+".raw")))
            .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        var pcm = new short[data.remaining()];
        data.get(pcm);
        return VoiceGate.features(pcm);
    }
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        int hits = 0, rejects = 0;
        for (String v : new String[]{"slt","rms","kal"}) {
            var profile = new float[][]{load(dir,v+0),load(dir,v+1),load(dir,v+2)};
            for (int i=3; i<14; i++) {
                boolean match = VoiceGate.matches(load(dir,v+i), profile, .38);
                if (match != (i<5)) throw new AssertionError(v+" sample "+i);
                if (match) hits++; else rejects++;
            }
        }
        System.out.printf("PASS  %d target clips, %d rejected controls (synthetic, 3 voices)%n", hits, rejects);
    }
}
