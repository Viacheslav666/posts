package ru.posts.api.ord.dadata;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import ru.posts.api.web.dto.ord.OrdDtos;
import ru.posts.ord.api.OrgTypes;

/** Backend proxy for DaData party lookup by INN. Never throws to callers. */
@Component
public class DadataPartyClient {

    private static final Logger log = LoggerFactory.getLogger(DadataPartyClient.class);

    private final DadataProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public DadataPartyClient(DadataProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.restClient = RestClient.builder()
                .baseUrl(trimTrailingSlash(properties.getBaseUrl()))
                .requestFactory(factory)
                .build();
    }

    public OrdDtos.OrdDadataPartyLookupResponse lookup(String inn) {
        String digits = inn == null ? "" : inn.trim();
        if (!properties.isConfigured()) {
            return unavailable(digits, "DaData key is not configured; fill requisites manually");
        }
        if (digits.length() != 10 && digits.length() != 12) {
            return new OrdDtos.OrdDadataPartyLookupResponse(
                    true, false, digits, null, null, null, null, null, "INN must be 10 or 12 digits");
        }
        try {
            String body = restClient
                    .post()
                    .uri("/suggestions/api/4_1/rs/findById/party")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Authorization", "Token " + properties.getApiKey().trim())
                    .header("Accept", MediaType.APPLICATION_JSON_VALUE)
                    .body(Map.of("query", digits))
                    .retrieve()
                    .body(String.class);
            return parse(digits, body);
        } catch (RestClientException ex) {
            log.warn("DaData lookup failed: {}", ex.toString());
            return unavailable(digits, "DaData is unavailable; fill requisites manually");
        } catch (RuntimeException ex) {
            log.warn("DaData lookup failed: {}", ex.toString());
            return unavailable(digits, "DaData is unavailable; fill requisites manually");
        }
    }

    private OrdDtos.OrdDadataPartyLookupResponse parse(String inn, String body) {
        if (body == null || body.isBlank()) {
            return new OrdDtos.OrdDadataPartyLookupResponse(
                    true, false, inn, null, null, null, null, null, "No DaData suggestions");
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode suggestions = root.path("suggestions");
            if (!suggestions.isArray() || suggestions.isEmpty()) {
                return new OrdDtos.OrdDadataPartyLookupResponse(
                        true, false, inn, null, null, null, null, null, "Party not found");
            }
            JsonNode data = suggestions.get(0).path("data");
            String type = data.path("type").asText("");
            String orgType = "INDIVIDUAL".equalsIgnoreCase(type) ? OrgTypes.IP : OrgTypes.JURIDICAL;
            if (inn.length() == 12 && OrgTypes.IP.equals(orgType)) {
                orgType = OrgTypes.IP;
            }
            String name = firstNonBlank(
                    data.path("name").path("short_with_opf").asText(null),
                    data.path("name").path("full_with_opf").asText(null),
                    suggestions.get(0).path("value").asText(null));
            String address = firstNonBlank(
                    data.path("address").path("unrestricted_value").asText(null),
                    data.path("address").path("value").asText(null));
            return new OrdDtos.OrdDadataPartyLookupResponse(
                    true,
                    true,
                    firstNonBlank(data.path("inn").asText(null), inn),
                    blankToNull(data.path("kpp").asText(null)),
                    name,
                    address,
                    orgType,
                    blankToNull(data.path("ogrn").asText(null)),
                    null);
        } catch (Exception ex) {
            log.warn("DaData response parse failed: {}", ex.toString());
            return unavailable(inn, "DaData is unavailable; fill requisites manually");
        }
    }

    private static OrdDtos.OrdDadataPartyLookupResponse unavailable(String inn, String message) {
        return new OrdDtos.OrdDadataPartyLookupResponse(false, false, inn, null, null, null, null, null, message);
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String trimTrailingSlash(String url) {
        if (url == null || url.isBlank()) {
            return "https://suggestions.dadata.ru";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
