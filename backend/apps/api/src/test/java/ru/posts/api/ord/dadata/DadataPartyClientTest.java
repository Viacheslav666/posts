package ru.posts.api.ord.dadata;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import ru.posts.api.web.dto.ord.OrdDtos;

class DadataPartyClientTest {

    @Test
    void missingKeyReturnsManualFallbackWithoutThrowing() {
        DadataProperties properties = new DadataProperties();
        properties.setApiKey("");
        DadataPartyClient client = new DadataPartyClient(properties, new ObjectMapper());

        OrdDtos.OrdDadataPartyLookupResponse response = client.lookup("7707083893");

        assertThat(response.available()).isFalse();
        assertThat(response.found()).isFalse();
        assertThat(response.message()).contains("manually");
    }

    @Test
    void lookupParsesPartyPayload() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/suggestions/api/4_1/rs/findById/party", exchange -> {
            byte[] body =
                    """
                    {"suggestions":[{"value":"ООО Тест","data":{"inn":"7707083893","kpp":"770701001","ogrn":"1027700132195","type":"LEGAL","name":{"short_with_opf":"ООО Тест"},"address":{"value":"г Москва"}}}]}
                    """
                            .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            DadataProperties properties = new DadataProperties();
            properties.setApiKey("test-dadata-key");
            properties.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            DadataPartyClient client = new DadataPartyClient(properties, new ObjectMapper());

            OrdDtos.OrdDadataPartyLookupResponse response = client.lookup("7707083893");

            assertThat(response.available()).isTrue();
            assertThat(response.found()).isTrue();
            assertThat(response.name()).isEqualTo("ООО Тест");
            assertThat(response.kpp()).isEqualTo("770701001");
            assertThat(response.address()).isEqualTo("г Москва");
            assertThat(response.orgType()).isEqualTo("juridical");
        } finally {
            server.stop(0);
        }
    }
}
