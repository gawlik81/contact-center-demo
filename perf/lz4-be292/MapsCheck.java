import net.jpountz.lz4.LZ4Factory;
import java.nio.file.*;
public class MapsCheck { public static void main(String[] a) throws Exception {
 System.out.println("tmpdir=" + System.getProperty("java.io.tmpdir") + " uid=" + Files.readAllLines(Path.of("/proc/self/status")).stream().filter(l -> l.startsWith("Uid:")).findFirst().orElse("Uid:?") + " fastest=" + LZ4Factory.fastestInstance());
 Files.readAllLines(Path.of("/proc/self/maps")).stream().filter(l -> l.contains("lz4")).limit(2).forEach(l -> System.out.println("MAPS " + l)); } }
