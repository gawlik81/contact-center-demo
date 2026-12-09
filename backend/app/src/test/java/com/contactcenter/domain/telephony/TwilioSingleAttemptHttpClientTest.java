package com.contactcenter.domain.telephony;

import com.sun.net.httpserver.HttpServer;
import com.twilio.http.HttpMethod;
import com.twilio.http.Request;
import org.apache.http.client.config.RequestConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("BE-306 L1: klient Twilio dla trwajacego polaczenia nie ponawia zadan")
class TwilioSingleAttemptHttpClientTest {

    @Test
    @DisplayName("POST zakonczony 503 trafia do serwera dokladnie raz")
    void oneAttemptOnServerError() throws IOException {
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.start();
        TwilioTelephonyAdapter.SingleAttemptHttpClient client = new TwilioTelephonyAdapter.SingleAttemptHttpClient(
                RequestConfig.custom().setConnectTimeout(2000).setSocketTimeout(3000).build());
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/Calls/CA1.json";

            assertThat(client.reliableRequest(new Request(HttpMethod.POST, url)).getStatusCode()).isEqualTo(503);
            assertThat(hits).hasValue(1);
        } finally {
            client.close();
            server.stop(0);
        }
    }
}
