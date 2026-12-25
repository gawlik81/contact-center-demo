package com.contactcenter.api;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-414: nginx has its own limit for {@code POST /api/public/tenants-by-email} (zone like {@code auth_limit}: 5 r/s,
 * burst 10, 429 instead of the default 503) in nginx-local-demo.conf and in the copies of the config in DEPLOYMENT.md
 * (prod 7.4 + local-demo). The dedicated location proxies exactly like the generic {@code /api/} one (real client IP
 * headers in particular). Unlike the BE-202 tests this one FAILS, never skips, when the files cannot be found; the
 * comparison is whitespace-insensitive.
 */
@DisplayName("nginx: dedykowany limit dla tenants-by-email (BE-414)")
class NginxTenantLookupLimitTest {

    /** Walks up from the module working directory until the repo file is found; fails when it is not there. */
    private static Path repoFile(String relative) {
        Path dir = Path.of("").toAbsolutePath();
        for (int i = 0; i < 5 && dir != null; i++, dir = dir.getParent()) {
            Path candidate = dir.resolve(relative);
            if (Files.exists(candidate)) {
                return candidate;
            }
        }
        throw new AssertionError("Repo file not found from " + Path.of("").toAbsolutePath() + ": " + relative);
    }

    private static String squash(String text) {
        return text.replaceAll("#[^\\n]*", "").replaceAll("\\s+", " ");
    }

    private static void check(String raw, String where) {
        String conf = squash(raw);
        assertThat(conf).as(where + ": zone").containsPattern(
                "limit_req_zone \\$binary_remote_addr zone=tenant_lookup_limit:\\d+m rate=5r/s;");
        int start = conf.indexOf("location = /api/public/tenants-by-email {");
        assertThat(start).as(where + ": exact-match location").isNotNegative();
        String block = conf.substring(start, conf.indexOf('}', start));
        assertThat(block).as(where + ": location block")
                .contains("limit_req zone=tenant_lookup_limit burst=10 nodelay;")
                .contains("limit_req_status 429;")
                .contains("proxy_pass http://backend;")
                .contains("proxy_set_header X-Real-IP $remote_addr;")
                .contains("proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;");
        // 429 only for the new location: the generic zones keep nginx's default status
        assertThat(conf.replace("limit_req_status 429;", "")).doesNotContain("limit_req_status");
        assertThat(conf.split("limit_req_status 429;", -1).length - 1).as(where + ": exactly one status override")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("nginx-local-demo.conf: strefa tenant_lookup_limit + location = ... z 429 i naglowkami IP klienta")
    void localDemoConf() throws IOException {
        check(Files.readString(repoFile("nginx/nginx-local-demo.conf")), "nginx-local-demo.conf");
    }

    @Test
    @DisplayName("DEPLOYMENT.md: obie kopie konfiguracji nginx (prod i local-demo) maja strefe, location i 429")
    void deploymentDocCopies() throws IOException {
        List<String> blocks = new ArrayList<>();
        Matcher fence = Pattern.compile("(?s)```nginx\\R(.*?)```")
                .matcher(Files.readString(repoFile("DEPLOYMENT.md")));
        while (fence.find()) {
            if (fence.group(1).contains("zone=auth_limit")) {
                blocks.add(fence.group(1));
            }
        }
        assertThat(blocks).as("nginx blocks with auth_limit in DEPLOYMENT.md (prod 7.4 + local-demo)").hasSize(2);
        for (int i = 0; i < blocks.size(); i++) {
            check(blocks.get(i), "DEPLOYMENT.md block " + (i + 1));
        }
    }
}
