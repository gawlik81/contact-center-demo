package com.contactcenter.domain.contact;

import com.contactcenter.support.PostgresTestDatabase;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-240 (CR BE-230 S4): {@code EXPLAIN (ANALYZE, BUFFERS)} of the {@code contact} half of the routing engine's
 * voice-load probe ({@link OccupiedSlot#VOICE_LOAD_AGENTS_SQL}) on prod-like data: MANY monthly partitions of
 * {@code contact} ({@value #OWN_PARTITIONS} own monthly partitions + the existing ones + default, a realistic tail of open PHONE contacts in the youngest
 * partitions), several tenants. The whole fixture lives in ONE transaction that is rolled back, so the shared
 * per-JVM database is not polluted (own partitions are created far in the past - relative to today - so they never
 * collide with rows other test classes left in {@code contact_default}; only the OWN partitions are analysed) (cf. {@code ProgressiveDialerCampaignLockIntegrationTest#agentFreeProbeUsesV151Indexes}).
 *
 * <p>Kept as a test (not a one-off) because it guards the property the probe's cost depends on: every partition is read
 * through the partial index {@code idx_contact_agent_phone_load} (V151), never sequentially. Timings are only printed
 * (marker {@code BE240-EXPLAIN}), never asserted - they are machine dependent.
 *
 * <p>Finding recorded by the test: the probe carries no {@code started_at} predicate, so EVERY partition is visited
 * (one index probe each). The narrowing control at the end shows partition pruning is available if the open-contact
 * age is ever bounded - see the BE-240 report for why it is NOT applied (an open contact of any age counts as a load).
 */
@DisplayName("BE-240: EXPLAIN (ANALYZE, BUFFERS) sondy VOICE_LOAD (contact) na danych prod-like, wiele partycji")
class VoiceLoadProbeExplainIntegrationTest {

    /** The plan depends on the NUMBER of partitions, not on rows: a small fixture is enough. */
    private static final int OWN_PARTITIONS = 30;
    /** The fixture partitions start this many years before today (never collides with live or default data). */
    private static final int YEARS_BACK = 40;
    private static final int ROWS_PER_PARTITION = 2_000;
    private static final int AGENTS_PER_TENANT = 40;
    private static final int TENANTS = 2;
    private static final int RUNS = 3;

    private static HikariDataSource superPool;

    @BeforeAll
    static void start() {
        superPool = PostgresTestDatabase.superuserPool(2);
    }

    @AfterAll
    static void stop() {
        superPool.close();
    }

    /** {@code relations}: names of the partitions that have a scan node in the plan (a SET, not a node count). */
    private record Measured(String plan, double planningMs, double executionMs, Set<String> relations,
                            int subplansRemoved) {
    }

    @Test
    @DisplayName("sonda contact: kazda partycja z danymi przez indeks czesciowy V151 (zero Seq Scan), brak przycinania; zawezenie started_at przycina")
    void probeReadsEveryPopulatedPartitionThroughThePartialIndex() throws Exception {
        LocalDate first = LocalDate.now().minusYears(YEARS_BACK).withDayOfMonth(1);
        List<String> monthStarts = new ArrayList<>();
        List<String> ownPartitions = new ArrayList<>();
        for (int i = 0; i < OWN_PARTITIONS; i++) {
            LocalDate month = first.plusMonths(i);
            monthStarts.add(month.toString());
            ownPartitions.add(String.format("contact_%d_%02d", month.getYear(), month.getMonthValue()));
        }
        LocalDate last = first.plusMonths(OWN_PARTITIONS - 1);

        Measured batch;
        Measured single;
        Measured narrowed;
        Measured narrowedByNow;
        List<String> openLoadIndexChildren = new ArrayList<>();
        Connection con = superPool.getConnection();
        try {
            con.setAutoCommit(false);
            try (Statement st = con.createStatement()) {
                List<UUID> probeAgents = new ArrayList<>();
                List<String> agentLiterals = new ArrayList<>();
                UUID tenant = null;
                for (int t = 0; t < TENANTS; t++) {
                    UUID tenantId = UUID.randomUUID();
                    if (t == 0) {
                        tenant = tenantId;
                    }
                    st.execute("INSERT INTO tenant (tenant_id, name) VALUES ('" + tenantId + "', 'be240-explain-" + t + "')");
                    for (int a = 0; a < AGENTS_PER_TENANT; a++) {
                        UUID agent = UUID.randomUUID();
                        st.execute("INSERT INTO app_user (user_id, tenant_id, role, email, password_hash, status) "
                                + "VALUES ('" + agent + "', '" + tenantId + "', 'AGENT', '" + agent + "@be240.test', '"
                                + "x".repeat(60) + "', 'AVAILABLE')");
                        agentLiterals.add("('" + tenantId + "', '" + agent + "')");
                        if (t == 0) {
                            probeAgents.add(agent);
                        }
                    }
                }
                st.execute("CREATE TEMP TABLE be240_agents (tenant_id uuid, agent_id uuid, n serial)");
                st.execute("INSERT INTO be240_agents (tenant_id, agent_id) VALUES " + String.join(",", agentLiterals));
                int agentCount = TENANTS * AGENTS_PER_TENANT;

                for (int i = 0; i < OWN_PARTITIONS; i++) {
                    LocalDate month = first.plusMonths(i);
                    st.execute("SELECT create_contact_partition(" + month.getYear() + ", " + month.getMonthValue() + ")");
                    String monthStart = monthStarts.get(i);
                    st.execute("INSERT INTO contact (tenant_id, agent_id, channel, direction, status, started_at) "
                            + "SELECT a.tenant_id, a.agent_id, CASE WHEN g % 10 = 0 THEN 'EMAIL' ELSE 'PHONE' END, "
                            + "'INBOUND', 'COMPLETED', DATE '" + monthStart + "' + (g * INTERVAL '10 seconds') "
                            + "FROM generate_series(1, " + ROWS_PER_PARTITION + ") g "
                            + "JOIN be240_agents a ON a.n = 1 + (g % " + agentCount + ")");
                    if (i >= OWN_PARTITIONS - 3) {
                        // the live tail: open PHONE contacts (what the probe really finds)
                        st.execute("INSERT INTO contact (tenant_id, agent_id, channel, direction, status, started_at) "
                                + "SELECT a.tenant_id, a.agent_id, 'PHONE', 'INBOUND', "
                                + "(ARRAY['QUEUED','ASSIGNED','ACTIVE','ON_HOLD'])[1 + g % 4], "
                                + "DATE '" + monthStart + "' + (g * INTERVAL '3 minutes') "
                                + "FROM generate_series(1, 60) g JOIN be240_agents a ON a.n = 1 + (g * 7 % " + agentCount
                                + ")");
                    }
                }
                // statistics of the OWN partitions only (inside the transaction: undone by the rollback)
                for (String partition : ownPartitions) {
                    st.execute("ANALYZE " + partition);
                }
                try (ResultSet rs = st.executeQuery("SELECT c.relname FROM pg_inherits i JOIN pg_class c "
                        + "ON c.oid = i.inhrelid WHERE i.inhparent = 'idx_contact_agent_phone_load'::regclass")) {
                    while (rs.next()) {
                        openLoadIndexChildren.add(rs.getString(1));
                    }
                }

                String agentList = literalList(probeAgents.subList(0, 30));
                String contactHalf = "SELECT c.agent_id FROM contact c WHERE c.tenant_id = '" + tenant + "'::uuid"
                        + " AND c.agent_id IN (" + agentList + ") AND " + OccupiedSlot.VOICE_CONTACT_LOAD_SQL;
                String singleAgent = "SELECT c.agent_id FROM contact c WHERE c.tenant_id = '" + tenant + "'::uuid"
                        + " AND c.agent_id IN ('" + probeAgents.get(0) + "') AND " + OccupiedSlot.VOICE_CONTACT_LOAD_SQL;
                // "the last day of the data" as a literal bound: plan-time pruning
                String cutoff = " AND c.started_at > TIMESTAMPTZ '" + last.minusDays(1) + " 00:00:00+00'";

                batch = measure(st, contactHalf);
                single = measure(st, singleAgent);
                narrowed = measure(st, contactHalf + cutoff);
                // stable expression: pruned at EXECUTOR START (the whole fixture is decades older than 48 h)
                narrowedByNow = measure(st, contactHalf + " AND c.started_at > NOW() - INTERVAL '48 hours'");

                report("batch, 30 agents (the S7 shape)", batch);
                report("single agent (sticky shape)", single);
                report("batch + started_at literal cutoff", narrowed);
                report("batch + started_at > NOW() - 48 h (stable)", narrowedByNow);
            } finally {
                // undoes the partitions, rows and statistics; nothing is committed to the shared database
                con.rollback();
                con.setAutoCommit(true);
            }
        } finally {
            con.close();
        }

        for (Measured m : List.of(batch, single)) {
            for (String partition : ownPartitions) {
                assertThat(m.relations()).as("no pruning: " + partition + " is visited:\n" + m.plan())
                        .contains(partition);
                assertThat(m.plan()).as("populated partition " + partition + " is not read sequentially")
                        .doesNotContain("Seq Scan on " + partition + " ");
                String child = openLoadIndexChildren.stream().filter(n -> n.startsWith(partition + "_"))
                        .findFirst().orElseThrow(() -> new AssertionError("no V151 index child on " + partition));
                assertThat(m.plan()).as(partition + " is read through the V151 partial index").contains(child);
            }
        }
        // control: a started_at bound is what lets the planner skip partitions (it is NOT in the production SQL)
        Set<String> ownInNarrowed = new LinkedHashSet<>(narrowed.relations());
        ownInNarrowed.retainAll(ownPartitions);
        assertThat(ownInNarrowed.size()).as("literal cutoff prunes at plan time:\n" + narrowed.plan())
                .isLessThan(OWN_PARTITIONS / 2);
        assertThat(narrowedByNow.subplansRemoved()).as("NOW()-based bound prunes at executor start:\n"
                + narrowedByNow.plan()).isGreaterThan(0);
    }

    private static String literalList(List<UUID> ids) {
        return String.join(",", ids.stream().map(id -> "'" + id + "'::uuid").toList());
    }

    /** Runs the query {@value #RUNS} times (warm cache), returns the LAST plan and the best planning/execution times. */
    private static Measured measure(Statement st, String sql) throws SQLException {
        String plan = "";
        double bestExec = Double.MAX_VALUE;
        double planning = Double.MAX_VALUE;
        for (int i = 0; i < RUNS; i++) {
            StringBuilder sb = new StringBuilder();
            try (ResultSet rs = st.executeQuery("EXPLAIN (ANALYZE, BUFFERS) " + sql)) {
                while (rs.next()) {
                    sb.append(rs.getString(1)).append('\n');
                }
            }
            plan = sb.toString();
            bestExec = Math.min(bestExec, number(plan, "Execution Time: ([\\d.]+) ms"));
            planning = Math.min(planning, number(plan, "Planning Time: ([\\d.]+) ms"));
        }
        // scan nodes carry the relation alias ("on contact_2020_01 c_3"); "Bitmap Index Scan on <index>" has none
        Set<String> relations = new LinkedHashSet<>();
        Matcher m = Pattern.compile("\\son (contact_\\w+) c_\\d+").matcher(plan);
        while (m.find()) {
            relations.add(m.group(1));
        }
        Matcher removed = Pattern.compile("Subplans Removed: (\\d+)").matcher(plan);
        return new Measured(plan, planning, bestExec, relations, removed.find() ? Integer.parseInt(removed.group(1)) : 0);
    }

    private static double number(String plan, String regex) {
        Matcher m = Pattern.compile(regex).matcher(plan);
        return m.find() ? Double.parseDouble(m.group(1)) : Double.NaN;
    }

    private static void report(String label, Measured m) {
        System.out.printf(java.util.Locale.ROOT, "BE240-EXPLAIN | %s | relations in plan=%d removed=%d | best planning="
                + "%.3f ms execution(best of %d)=%.3f ms%n", label, m.relations().size(), m.subplansRemoved(),
                m.planningMs(), RUNS, m.executionMs());
    }
}
