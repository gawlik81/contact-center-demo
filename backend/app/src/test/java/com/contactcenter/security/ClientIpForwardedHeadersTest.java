package com.contactcenter.security;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.WebProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.tomcat.autoconfigure.TomcatServerProperties;
import org.springframework.boot.tomcat.autoconfigure.TomcatWebServerFactoryCustomizer;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BE-354 (review M2): the REAL client address behind the reverse proxy. A real embedded Tomcat is configured by the
 * shipped {@code application.yml} (server.forward-headers-strategy, server.tomcat.remoteip.*) through the same Boot
 * customizer as in production; the servlet answers with {@code getRemoteAddr()} - the very call
 * {@code AuthController} feeds into the login limiter. The test client connects from 127.0.0.1.
 */
@DisplayName("BE-354: adres klienta za proxy (X-Forwarded-For tylko od zaufanego proxy)")
class ClientIpForwardedHeadersTest {

    private WebServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop();
        }
    }

    /** Boots Tomcat with the shipped yml; {@code trustedProxies} (nullable) plays the SERVER_TRUSTED_PROXIES env var. */
    private int start(String trustedProxies) throws IOException {
        StandardEnvironment env = new StandardEnvironment();
        if (trustedProxies != null) {
            env.getPropertySources().addFirst(new MapPropertySource("env", Map.of("SERVER_TRUSTED_PROXIES",
                    trustedProxies)));
        }
        List<PropertySource<?>> yml = new YamlPropertySourceLoader().load("application",
                new ClassPathResource("application.yml"));
        yml.forEach(env.getPropertySources()::addLast);
        Binder binder = Binder.get(env);
        ServerProperties serverProperties = binder.bindOrCreate("server", ServerProperties.class);
        TomcatServerProperties tomcatProperties = binder.bindOrCreate("server.tomcat", TomcatServerProperties.class);
        TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory(0);
        new TomcatWebServerFactoryCustomizer(env, serverProperties, tomcatProperties, new WebProperties())
                .customize(factory);
        server = factory.getWebServer(ctx -> ctx.addServlet("echo", new HttpServlet() {
            @Override
            protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
                resp.setContentType("text/plain");
                resp.getWriter().print(req.getRemoteAddr() + "|" + req.getServerName());
            }
        }).addMapping("/*"));
        server.start();
        return server.getPort();
    }

    private static String call(int port, Map<String, String> headers) throws IOException {
        HttpURLConnection c = (HttpURLConnection) URI.create("http://127.0.0.1:" + port + "/ip").toURL().openConnection();
        headers.forEach(c::setRequestProperty);
        try {
            return new String(c.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    @Test
    @DisplayName("domyślna konfiguracja z application.yml: X-Forwarded-For od proxy z sieci prywatnej/loopback jest użyty")
    void forwardedForFromTheTrustedProxyIsUsed() throws Exception {
        int port = start(null);

        assertThat(call(port, Map.of("X-Forwarded-For", "203.0.113.7")).split("\\|")[0]).isEqualTo("203.0.113.7");
    }

    @Test
    @DisplayName("łańcuch: sfałszowany lewy wpis jest pomijany, liczy się ostatni niezaufany adres (dopisany przez nginx)")
    void spoofedLeftmostEntryIsIgnored() throws Exception {
        int port = start(null);

        // client sent "1.1.1.1"; nginx appended the address it really saw (203.0.113.7); the last hop is trusted
        String ip = call(port, Map.of("X-Forwarded-For", "1.1.1.1, 203.0.113.7")).split("\\|")[0];

        assertThat(ip).isEqualTo("203.0.113.7");
    }

    @Test
    @DisplayName("połączenie spoza zaufanej sieci (SERVER_TRUSTED_PROXIES nie obejmuje nadawcy): X-Forwarded-For ignorowany")
    void forwardedForFromAnUntrustedSourceIsIgnored() throws Exception {
        int port = start("10\\.99\\.99\\.\\d+");   // the test client (127.0.0.1) is NOT a trusted proxy

        assertThat(call(port, Map.of("X-Forwarded-For", "203.0.113.7")).split("\\|")[0]).isEqualTo("127.0.0.1");
    }

    @Test
    @DisplayName("bez nagłówka: adres połączenia; X-Forwarded-Host od klienta nie zmienia nazwy serwera")
    void withoutHeaderTheConnectionAddressIsUsedAndHostHeadersAreNotTrusted() throws Exception {
        int port = start(null);

        String[] plain = call(port, Map.of()).split("\\|");
        String[] spoofed = call(port, Map.of("X-Forwarded-Host", "evil.example", "X-Forwarded-Port", "1"))
                .split("\\|");

        assertThat(plain[0]).isEqualTo("127.0.0.1");
        assertThat(spoofed[1]).isEqualTo(plain[1]).isNotEqualTo("evil.example");
    }
}
