import net.jpountz.lz4.*;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.sql.*;
import java.util.*;

/** BE-292: LZ4 microbenchmark + end-to-end JDBC insert into ClickHouse (same SQL/batching as ClickHouseDwWriter). */
public class Lz4Bench {
    static final Random R = new Random(42);
    static final UUID[] TENANTS = ids(3), AGENTS = ids(80), QUEUES = ids(12), CAMPAIGNS = ids(30);
    static final String[] CH = {"PHONE", "EMAIL", "SOCIAL_FACEBOOK", "SOCIAL_WHATSAPP"}, DIR = {"INBOUND", "OUTBOUND"},
            ST = {"COMPLETED", "ABANDONED", "TRANSFERRED"}, DISP = {"", "SALE", "NO_ANSWER", "CALLBACK", "REFUSED"};

    static UUID[] ids(int n) { UUID[] a = new UUID[n]; for (int i = 0; i < n; i++) a[i] = new UUID(R.nextLong(), R.nextLong()); return a; }

    /** ETL-shaped RowBinary-like block: 5 UUID, 2 DateTime64, 4 LowCardinality strings, Nullable Int32, DateTime64. */
    static byte[] rowBinary(int rows, long t0) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(rows * 180);
        DataOutputStream o = new DataOutputStream(bo);
        for (int i = 0; i < rows; i++) {
            uuid(o, new UUID(R.nextLong(), R.nextLong()));
            uuid(o, TENANTS[R.nextInt(3)]); uuid(o, AGENTS[R.nextInt(80)]); uuid(o, QUEUES[R.nextInt(12)]); uuid(o, CAMPAIGNS[R.nextInt(30)]);
            long s = t0 + i * 1000L + R.nextInt(900);
            o.writeLong(Long.reverseBytes(s)); o.writeByte(0); o.writeLong(Long.reverseBytes(s + 1000L * (30 + R.nextInt(600))));
            for (String[] a : new String[][]{CH, DIR, ST, DISP}) { String v = a[R.nextInt(a.length)]; o.writeByte(v.length()); o.writeBytes(v); }
            o.writeByte(0); o.writeInt(Integer.reverseBytes(30 + R.nextInt(600)));
            o.writeLong(Long.reverseBytes(s + 5000));
        }
        return bo.toByteArray();
    }
    static void uuid(DataOutputStream o, UUID u) throws IOException { o.writeLong(Long.reverseBytes(u.getMostSignificantBits())); o.writeLong(Long.reverseBytes(u.getLeastSignificantBits())); }

    static void micro(int rows) throws Exception {
        byte[] src = rowBinary(rows, 1_760_000_000_000L);
        System.out.printf("MICRO os=%s arch=%s java=%s block=%d rows=%d bytes%n", System.getProperty("os.name"), System.getProperty("os.arch"), System.getProperty("java.vm.version"), rows, src.length);
        System.out.println("fastestInstance = " + LZ4Factory.fastestInstance());
        Map<String, LZ4Factory> fs = new LinkedHashMap<>();
        for (String n : new String[]{"nativeInstance", "unsafeInstance", "safeInstance", "fastestInstance"}) {
            try { fs.put(n, (LZ4Factory) LZ4Factory.class.getMethod(n).invoke(null)); }
            catch (Throwable t) { Throwable c = t.getCause() != null ? t.getCause() : t; System.out.println(n + " UNAVAILABLE: " + c); }
        }
        for (var e : fs.entrySet()) {
            LZ4Factory f = e.getValue();
            LZ4Compressor c = f.fastCompressor(); LZ4FastDecompressor d = f.fastDecompressor();
            byte[] dst = new byte[c.maxCompressedLength(src.length)]; byte[] back = new byte[src.length];
            int clen = 0;
            for (int w = 0; w < 3000; w++) clen = c.compress(src, 0, src.length, dst, 0, dst.length);
            for (int w = 0; w < 3000; w++) d.decompress(dst, 0, back, 0, src.length);
            if (!Arrays.equals(src, back)) throw new IllegalStateException("roundtrip");
            double[] cm = new double[7], dm = new double[7];
            for (int r = 0; r < 7; r++) {
                int n = 4000; long t = System.nanoTime();
                for (int i = 0; i < n; i++) c.compress(src, 0, src.length, dst, 0, dst.length);
                cm[r] = (double) src.length * n / ((System.nanoTime() - t) / 1e9) / 1e6;
                t = System.nanoTime();
                for (int i = 0; i < n; i++) d.decompress(dst, 0, back, 0, src.length);
                dm[r] = (double) src.length * n / ((System.nanoTime() - t) / 1e9) / 1e6;
            }
            Arrays.sort(cm); Arrays.sort(dm);
            System.out.printf("RESULT %-16s impl=%-40s ratio=%.2f compress=%.0f MB/s decompress=%.0f MB/s (median of 7)%n", e.getKey(), f, (double) src.length / clen, cm[3], dm[3]);
        }
    }

    static long[] net() throws IOException { for (String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of("/proc/net/dev"))) { l = l.trim(); if (l.startsWith("eth0:")) { String[] f = l.substring(5).trim().split("\\s+"); return new long[]{Long.parseLong(f[0]), Long.parseLong(f[8])}; } } return new long[]{0, 0}; }

    static void e2e(String url, long total, int batch) throws Exception {
        com.sun.management.OperatingSystemMXBean os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        try (Connection c = DriverManager.getConnection(url, "default", "")) {
            try (Statement s = c.createStatement()) { s.execute("TRUNCATE TABLE contacts_dw"); }
            String sql = "INSERT INTO contacts_dw (contact_id, tenant_id, agent_id, queue_id, campaign_id, started_at, ended_at, channel, direction, status, disposition_code, duration_seconds, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
            long[] n0 = net(); long t0 = 1_760_000_000_000L; long done = 0; long cpu0 = os.getProcessCpuTime(); long w0 = System.nanoTime();
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                while (done < total) {
                    for (int i = 0; i < batch; i++, done++) {
                        long s = t0 + done * 1000L;
                        ps.setString(1, new UUID(R.nextLong(), R.nextLong()).toString()); ps.setString(2, TENANTS[R.nextInt(3)].toString());
                        ps.setString(3, AGENTS[R.nextInt(80)].toString()); ps.setString(4, QUEUES[R.nextInt(12)].toString()); ps.setString(5, CAMPAIGNS[R.nextInt(30)].toString());
                        ps.setTimestamp(6, new Timestamp(s)); ps.setTimestamp(7, new Timestamp(s + 60000));
                        ps.setString(8, CH[R.nextInt(4)]); ps.setString(9, DIR[R.nextInt(2)]); ps.setString(10, ST[R.nextInt(3)]); ps.setString(11, DISP[R.nextInt(5)]);
                        ps.setInt(12, 30 + R.nextInt(600)); ps.setTimestamp(13, new Timestamp(s + 5000));
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            }
            double wall = (System.nanoTime() - w0) / 1e9, cpu = (os.getProcessCpuTime() - cpu0) / 1e9;
            long[] n1 = net(); System.out.printf("E2E lz4=%s rows=%d batch=%d wall=%.2fs clientCpu=%.2fs rows/s=%.0f txMB=%.1f rxMB=%.1f%n", net.jpountz.lz4.LZ4Factory.fastestInstance(), total, batch, wall, cpu, total / wall, (n1[1]-n0[1])/1e6, (n1[0]-n0[0])/1e6);
        }
    }

    public static void main(String[] a) throws Exception {
        switch (a[0]) {
            case "micro" -> micro(Integer.parseInt(a[1]));
            case "e2e" -> e2e(a[1], Long.parseLong(a[2]), Integer.parseInt(a[3]));
        }
    }
}
