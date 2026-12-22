import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import javax.sql.DataSource;
import java.lang.management.ManagementFactory;
import java.sql.Timestamp;
import java.util.*;

/**
 * BE-390: cost of a connection per batch. Same SQL, row shape and batching as ClickHouseDwWriter (JdbcTemplate.batchUpdate,
 * 500 rows) over three DataSource variants: DriverManagerDataSource (current), SingleConnectionDataSource (upper bound),
 * HikariDataSource (proposed, pool size 2).
 */
public class PoolBench {
    static final Random R = new Random(42);
    static final UUID[] TENANTS = ids(3), AGENTS = ids(80), QUEUES = ids(12), CAMPAIGNS = ids(30);
    static final String[] CH = {"PHONE", "EMAIL", "SOCIAL_FACEBOOK", "SOCIAL_WHATSAPP"}, DIR = {"INBOUND", "OUTBOUND"},
            ST = {"COMPLETED", "ABANDONED", "TRANSFERRED"}, DISP = {"", "SALE", "NO_ANSWER", "CALLBACK", "REFUSED"};
    static final String SQL = "INSERT INTO contacts_dw (contact_id, tenant_id, agent_id, queue_id, campaign_id, started_at, ended_at, channel, direction, status, disposition_code, duration_seconds, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    static UUID[] ids(int n) { UUID[] a = new UUID[n]; for (int i = 0; i < n; i++) a[i] = new UUID(R.nextLong(), R.nextLong()); return a; }

    static DataSource ds(String mode, String url) {
        switch (mode) {
            case "perbatch": {
                DriverManagerDataSource d = new DriverManagerDataSource();
                d.setDriverClassName("com.clickhouse.jdbc.ClickHouseDriver"); d.setUrl(url); d.setUsername("default"); d.setPassword("");
                return d;
            }
            case "single": {
                SingleConnectionDataSource d = new SingleConnectionDataSource(url, "default", "", true);
                d.setDriverClassName("com.clickhouse.jdbc.ClickHouseDriver");
                return d;
            }
            case "hikari": {
                HikariConfig c = new HikariConfig();
                c.setDriverClassName("com.clickhouse.jdbc.ClickHouseDriver"); c.setJdbcUrl(url); c.setUsername("default"); c.setPassword("");
                c.setMaximumPoolSize(2); c.setMinimumIdle(0); c.setPoolName("clickhouse-dw");
                return new HikariDataSource(c);
            }
            default: throw new IllegalArgumentException(mode);
        }
    }

    public static void main(String[] a) throws Exception {
        String mode = a[0], url = a[1]; long total = Long.parseLong(a[2]); int batch = Integer.parseInt(a[3]);
        com.sun.management.OperatingSystemMXBean os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        DataSource ds = ds(mode, url);
        JdbcTemplate jt = new JdbcTemplate(ds);
        jt.execute("TRUNCATE TABLE contacts_dw");
        // warm-up (class loading, JIT) - not measured, 5 batches
        for (int w = 0; w < 5; w++) write(jt, batch, 0);
        jt.execute("TRUNCATE TABLE contacts_dw");
        long cpu0 = os.getProcessCpuTime(), w0 = System.nanoTime(), done = 0; int batches = 0;
        while (done < total) { write(jt, batch, done); done += batch; batches++; }
        double wall = (System.nanoTime() - w0) / 1e9, cpu = (os.getProcessCpuTime() - cpu0) / 1e9;
        System.out.printf("E2E mode=%s rows=%d batch=%d batches=%d wall=%.2fs clientCpu=%.2fs rows/s=%.0f msPerBatch=%.2f%n", mode, total, batch, batches, wall, cpu, total / wall, wall * 1000 / batches);
        if (ds instanceof AutoCloseable c) c.close();
    }

    static void write(JdbcTemplate jt, int batch, long off) {
        List<Integer> rows = new ArrayList<>(batch); for (int i = 0; i < batch; i++) rows.add(i);
        long t0 = 1_760_000_000_000L;
        jt.batchUpdate(SQL, rows, batch, (ps, i) -> {
            long s = t0 + (off + i) * 1000L;
            ps.setString(1, new UUID(R.nextLong(), R.nextLong()).toString()); ps.setString(2, TENANTS[R.nextInt(3)].toString());
            ps.setString(3, AGENTS[R.nextInt(80)].toString()); ps.setString(4, QUEUES[R.nextInt(12)].toString()); ps.setString(5, CAMPAIGNS[R.nextInt(30)].toString());
            ps.setTimestamp(6, new Timestamp(s)); ps.setTimestamp(7, new Timestamp(s + 60000));
            ps.setString(8, CH[R.nextInt(4)]); ps.setString(9, DIR[R.nextInt(2)]); ps.setString(10, ST[R.nextInt(3)]); ps.setString(11, DISP[R.nextInt(5)]);
            ps.setInt(12, 30 + R.nextInt(600)); ps.setTimestamp(13, new Timestamp(s + 5000));
        });
    }
}
