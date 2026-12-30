package dev.henrique.dashboard.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = "dashboard.api-key=contract-test-key")
@AutoConfigureMockMvc
class OpenApiContractTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    @DisplayName("AC-02: OpenAPI specification /v3/api-docs is valid and documents all endpoints")
    void openApiDocumentsAllRequiredEndpoints() throws Exception {
        MvcResult result = mvc.perform(get("/v3/api-docs").header("X-API-Key", "contract-test-key"))
                .andExpect(status().isOk())
                .andReturn();

        String json = result.getResponse().getContentAsString();
        JsonNode root = objectMapper.readTree(json);

        assertThat(root.has("openapi")).isTrue();
        assertThat(root.get("openapi").asText()).startsWith("3.");

        JsonNode paths = root.get("paths");
        assertThat(paths).isNotNull();

        List<String> expectedPaths = List.of(
                "/v1/auth/login",
                "/v1/collections",
                "/v1/collections/schedules",
                "/v1/collections/{id}",
                "/v1/items",
                "/v1/items/{id}",
                "/v1/admin/users",
                "/v1/admin/users/{id}/deactivate"
        );

        for (String expectedPath : expectedPaths) {
            assertThat(paths.has(expectedPath))
                    .withFailMessage("OpenAPI missing documented path: %s", expectedPath)
                    .isTrue();
        }

        JsonNode securitySchemes = root.path("components").path("securitySchemes");
        assertThat(securitySchemes.has("apiKey")).isTrue();
        assertThat(securitySchemes.has("bearerAuth")).isTrue();
    }

    @Test
    @DisplayName("Postman collection has exactly the operations of the OpenAPI specification")
    void postmanCollectionMatchesOpenApi() throws Exception {
        String json = mvc.perform(get("/v3/api-docs").header("X-API-Key", "contract-test-key"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        Files.writeString(Path.of("target/openapi.json"), json);
        var operations = new TreeSet<String>();
        objectMapper.readTree(json).path("paths").properties().forEach(path -> path.getValue().fieldNames()
                .forEachRemaining(method -> operations.add(method.toUpperCase(Locale.ROOT) + " " + path.getKey())));

        var requests = new TreeSet<String>();
        objectMapper.readTree(Path.of("postman/poc-dashboard.postman_collection.json").toFile()).path("item")
                .forEach(item -> requests.add(item.path("name").asText()));

        assertThat(requests).isEqualTo(operations);
    }
}
