package com.superagent.companymcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A curl example becomes one candidate operation: method, path relative to the system, parameters and risk. */
class CurlImporterTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void postWithJsonBodyQueryAndPathGivesATypedSchemaWithLocations() throws Exception {
        var r = CurlImporter.parse("""
                curl -s -X POST 'https://api.example.com/v1/tickets/{id}/notes?notify=true' \\
                  -H 'Authorization: Bearer abc' -H 'Content-Type: application/json' -H 'X-Trace: t1' \\
                  -d '{"text":"hello","urgent":false,"score":3}'
                """, "https://api.example.com/v1");
        assertThat(r.warnings()).isEmpty();
        var c = r.operations().get(0);
        assertThat(c.method()).isEqualTo("POST");
        assertThat(c.path()).isEqualTo("/tickets/{id}/notes");
        assertThat(c.risk()).isEqualTo("write");
        JsonNode schema = JSON.readTree(c.paramsSchema());
        assertThat(schema.path("properties").path("id").path("type").asText()).isEqualTo("string");
        assertThat(schema.path("properties").path("notify").path("type").asText()).isEqualTo("string");
        assertThat(schema.path("properties").path("text").path("type").asText()).isEqualTo("string");
        assertThat(schema.path("properties").path("urgent").path("type").asText()).isEqualTo("boolean");
        assertThat(schema.path("properties").path("score").path("type").asText()).isEqualTo("integer");
        assertThat(schema.path("properties").has("Authorization")).isFalse(); // credentials never become parameters
        assertThat(schema.path("properties").path("X-Trace").path("type").asText()).isEqualTo("string");
        assertThat(schema.path("x-locations").path("id").asText()).isEqualTo("path");
        assertThat(schema.path("x-locations").path("notify").asText()).isEqualTo("query");
        assertThat(schema.path("x-locations").path("text").asText()).isEqualTo("body");
        assertThat(schema.path("x-locations").path("X-Trace").asText()).isEqualTo("header");
        assertThat(schema.path("required").toString()).contains("id");
    }

    @Test
    void getWithDataAsQueryAndAnotherHostGetsARelativePathAndAWarning() {
        var r = CurlImporter.parse("curl https://other.example.com/api/list?page=1 -G -d 'size=20'",
                "https://api.example.com/v1");
        var c = r.operations().get(0);
        assertThat(c.method()).isEqualTo("GET");
        assertThat(c.path()).isEqualTo("/api/list");
        assertThat(c.risk()).isEqualTo("read");
        assertThat(r.warnings()).anyMatch(w -> w.contains("主机不同"));
        assertThat(c.paramsSchema()).contains("\"page\"", "\"size\"");
    }

    @Test
    void malformedExamplesAreRefusedWithAReason() {
        assertThatThrownBy(() -> CurlImporter.parse("wget http://x", null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("curl");
        assertThatThrownBy(() -> CurlImporter.parse("curl -X POST https://x -d '{\"a\":'", null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("JSON");
        assertThatThrownBy(() -> CurlImporter.parse("curl -F 'file=@a.png' https://x/upload", null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("表单");
        var del = CurlImporter.parse("curl -X DELETE https://x/a", "https://x").operations().get(0);
        assertThat(del.method()).isEqualTo("DELETE");
        assertThat(del.risk()).isEqualTo("destructive");
    }
}
