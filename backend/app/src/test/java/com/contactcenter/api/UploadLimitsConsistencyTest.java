package com.contactcenter.api;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * BE-202: the nginx upload limit must not be lower than Spring's {@code max-request-size}, otherwise requests in
 * between get an HTML 413 from nginx instead of the {@code problem+json} produced by Spring (BE-163). The nginx 413
 * body must carry the same {@code type} as {@link GlobalExceptionHandler}; the copies of the nginx config in
 * DEPLOYMENT.md must not drift from {@code nginx/nginx-local-demo.conf}; every multipart endpoint must be covered by
 * the nginx upload location. See DEPLOYMENT.md, "Limity uploadu".
 */
@DisplayName("Limity uploadu: nginx >= Spring, ten sam kontrakt 413, pokrycie endpointow (BE-202)")
class UploadLimitsConsistencyTest {

    private static final Path APPLICATION_YML = Path.of("src/main/resources/application.yml");
    private static final Path NGINX_CONF = Path.of("../../nginx/nginx-local-demo.conf");
    private static final Path DEPLOYMENT_MD = Path.of("../../DEPLOYMENT.md");
    private static final Path HANDLER = Path.of("src/main/java/com/contactcenter/api/GlobalExceptionHandler.java");

    /** Upload location in the nginx config: regex (path only), its client_max_body_size and the http-level default. */
    private record NginxLimits(String uploadRegex, long uploadLimitMib, long defaultLimitMib) {
    }

    @Test
    @DisplayName("client_max_body_size w location uploadowym >= max-request-size, a domyslny limit nginx jest mniejszy")
    void nginxUploadLimitCoversSpringRequestLimit() throws IOException {
        assumeNginxReachable();

        long springRequestMb = Long.parseLong(
                find(Files.readString(APPLICATION_YML), "max-request-size:\\s*(\\d+)MB"));
        NginxLimits nginx = parse(Files.readString(NGINX_CONF));

        assertThat(nginx.uploadLimitMib()).isGreaterThanOrEqualTo(springRequestMb);
        assertThat(nginx.defaultLimitMib()).isLessThan(springRequestMb);
    }

    @Test
    @DisplayName("nginx error_page 413 zwraca problem+json z tym samym type i title co GlobalExceptionHandler")
    void nginx413BodyMatchesSpringContract() throws IOException {
        assumeNginxReachable();
        String nginx = Files.readString(NGINX_CONF);
        String handler = Files.readString(HANDLER);

        assertThat(nginx).contains("error_page 413 @payload_too_large;")
                .contains("default_type application/problem+json;")
                .contains("\"type\":\"https://contactcenter.io/errors/payload-too-large\"")
                .contains("\"title\":\"Zbyt duży plik\"")
                .contains("\"status\":413");
        assertThat(handler).contains("\"payload-too-large\", \"Zbyt duży plik\"");
    }

    @Test
    @DisplayName("kopie konfiguracji nginx w DEPLOYMENT.md (prod i local-demo) maja ten sam regex i limity co nginx-local-demo.conf")
    void deploymentDocCopiesMatchNginxConfig() throws IOException {
        assumeNginxReachable();
        assumeTrue(Files.exists(DEPLOYMENT_MD), "DEPLOYMENT.md not reachable from the module working directory");
        NginxLimits expected = parse(Files.readString(NGINX_CONF));

        List<String> blocks = new ArrayList<>();
        Matcher fence = Pattern.compile("(?s)```nginx\\R(.*?)```").matcher(Files.readString(DEPLOYMENT_MD));
        while (fence.find()) {
            if (fence.group(1).contains("location ~ ^/api/")) {
                blocks.add(fence.group(1));
            }
        }

        assertThat(blocks).as("nginx blocks with the upload location in DEPLOYMENT.md (prod 7.4 + local-demo)").hasSize(2);
        blocks.forEach(block -> assertThat(parse(block)).isEqualTo(expected));
    }

    @Test
    @DisplayName("kazdy endpoint multipart (reflection na kontrolerach) pasuje do regexu uploadowego nginx")
    void everyMultipartEndpointIsCoveredByNginxUploadLocation() throws Exception {
        assumeNginxReachable();
        Pattern upload = Pattern.compile(parse(Files.readString(NGINX_CONF)).uploadRegex());

        TreeSet<String> paths = multipartEndpointPaths();

        // the known upload endpoints (incl. the large /json imports) must be discovered - guards the scanner itself
        assertThat(paths).contains("/api/supervisor/plugins", "/api/customers/import", "/api/customers/import/json",
                "/api/email/attachments/upload");
        assertThat(paths).anyMatch(p -> p.endsWith("/contacts/import"));
        assertThat(paths).anyMatch(p -> p.endsWith("/contacts/import/json"));
        assertThat(paths).allSatisfy(p -> assertThat(upload.matcher(p).matches())
                .as("multipart endpoint %s must match the nginx upload location", p).isTrue());
    }

    /** Paths of all main-code REST endpoints accepting multipart ({@code consumes} or MultipartFile/@RequestPart). */
    private static TreeSet<String> multipartEndpointPaths() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        TreeSet<String> paths = new TreeSet<>();
        for (BeanDefinition bd : scanner.findCandidateComponents("com.contactcenter")) {
            Class<?> controller = Class.forName(bd.getBeanClassName());
            if (controller.getProtectionDomain().getCodeSource().getLocation().getPath().contains("test-classes")) {
                continue; // test-only stub controllers
            }
            RequestMapping base = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            List<String> basePaths = base == null || base.path().length == 0 ? List.of("") : Arrays.asList(base.path());
            for (Method m : controller.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
                if (mapping == null || !isMultipart(m, mapping)) {
                    continue;
                }
                List<String> methodPaths = mapping.path().length == 0 ? List.of("") : Arrays.asList(mapping.path());
                for (String b : basePaths) {
                    for (String mp : methodPaths) {
                        paths.add((b + mp).replaceAll("\\{[^}]+}", UUID.randomUUID().toString()));
                    }
                }
            }
        }
        return paths;
    }

    private static boolean isMultipart(Method method, RequestMapping mapping) {
        if (Arrays.asList(mapping.consumes()).contains(MediaType.MULTIPART_FORM_DATA_VALUE)) {
            return true;
        }
        for (Parameter p : method.getParameters()) {
            if (p.isAnnotationPresent(RequestPart.class) || p.getParameterizedType().getTypeName().contains("MultipartFile")) {
                return true;
            }
        }
        return false;
    }

    private static NginxLimits parse(String nginxText) {
        // indentation independent: the first client_max_body_size is the http-level default (it precedes the locations)
        long defaultLimit = Long.parseLong(find(nginxText, "(?m)^\\s*client_max_body_size\\s+(\\d+)m;"));
        String regex = find(nginxText, "(?m)^\\s*location ~ (\\^/api/\\S+) \\{");
        long uploadLimit = Long.parseLong(find(nginxText,
                "location ~ \\^/api/\\S+ \\{\\s*client_max_body_size\\s+(\\d+)m;"));
        return new NginxLimits(regex, uploadLimit, defaultLimit);
    }

    private static void assumeNginxReachable() {
        assumeTrue(Files.exists(NGINX_CONF), "nginx config not reachable from the module working directory");
    }

    private static String find(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        assertThat(m.find()).as("pattern not found: " + regex).isTrue();
        return m.group(1);
    }
}
