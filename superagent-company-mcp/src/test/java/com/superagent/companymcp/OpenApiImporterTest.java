package com.superagent.companymcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** OpenAPI 3.x / Swagger 2.0 (JSON and YAML) become candidate tools: locations, $ref, default risk, skips. */
class OpenApiImporterTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String OPENAPI_JSON = """
            {
              "openapi": "3.0.1",
              "paths": {
                "/tickets/{id}": {
                  "parameters": [{"name": "id", "in": "path", "required": true, "schema": {"type": "string"}}],
                  "get": {
                    "operationId": "getTicket",
                    "summary": "查询工单",
                    "description": "按编号查询一个工单",
                    "parameters": [{"name": "status", "in": "query", "schema": {"type": "string", "enum": ["open", "closed"]}}]
                  },
                  "delete": {"summary": "删除工单"}
                },
                "/tickets": {
                  "post": {
                    "summary": "新建工单",
                    "requestBody": {"content": {"application/json": {"schema": {"$ref": "#/components/schemas/TicketInput"}}}}
                  }
                },
                "/upload": {
                  "post": {"operationId": "uploadFile", "requestBody": {"content": {"multipart/form-data": {"schema": {"type": "object"}}}}}
                }
              },
              "components": {
                "schemas": {
                  "TicketInput": {
                    "allOf": [
                      {"type": "object", "properties": {"title": {"type": "string", "description": "标题"}}, "required": ["title"]},
                      {"type": "object", "properties": {"priority": {"type": "integer"}}}
                    ]
                  }
                }
              }
            }
            """;

    @Test
    void openApiJsonTurnsOperationsIntoJsonSchemaParametersWithLocationsAndRiskDefaults() throws Exception {
        OpenApiImporter.Result r = OpenApiImporter.parse(OPENAPI_JSON);
        assertThat(r.operations()).extracting(OpenApiImporter.Candidate::key)
                .containsExactly("get_ticket", "delete_tickets_by_id", "post_tickets");
        assertThat(r.warnings()).singleElement().asString().contains("POST /upload", "表单");

        OpenApiImporter.Candidate get = r.operations().get(0);
        assertThat(get.method()).isEqualTo("GET");
        assertThat(get.path()).isEqualTo("/tickets/{id}");
        assertThat(get.risk()).isEqualTo("read");
        assertThat(get.description()).isEqualTo("查询工单\n按编号查询一个工单");
        JsonNode schema = JSON.readTree(get.paramsSchema());
        assertThat(schema.path("properties").path("id").path("type").asText()).isEqualTo("string");
        assertThat(schema.path("properties").path("status").path("enum").get(0).asText()).isEqualTo("open");
        assertThat(schema.path("x-locations").path("id").asText()).isEqualTo("path");
        assertThat(schema.path("x-locations").path("status").asText()).isEqualTo("query");
        assertThat(schema.path("required")).extracting(JsonNode::asText).containsExactly("id");

        OpenApiImporter.Candidate delete = r.operations().get(1);
        assertThat(delete.risk()).isEqualTo("destructive");
        assertThat(delete.name()).isEqualTo("删除工单");

        OpenApiImporter.Candidate post = r.operations().get(2);
        assertThat(post.risk()).isEqualTo("write");
        JsonNode postSchema = JSON.readTree(post.paramsSchema());
        assertThat(postSchema.path("properties").path("title").path("description").asText()).isEqualTo("标题");
        assertThat(postSchema.path("properties").path("priority").path("type").asText()).isEqualTo("integer");
        assertThat(postSchema.path("x-locations").path("title").asText()).isEqualTo("body");
        assertThat(postSchema.path("required")).extracting(JsonNode::asText).containsExactly("title");
        assertThat(post.paramsSchema()).doesNotContain("$ref", "allOf");
        assertThat(postSchema.path("properties").toString()).doesNotContain("x-");
    }

    @Test
    void yamlSwaggerDocumentsWorkTooAndNamesStayUnique() throws Exception {
        String yaml = """
                swagger: "2.0"
                paths:
                  /users:
                    get:
                      operationId: listUsers
                      summary: 用户列表
                      parameters:
                        - name: team
                          in: query
                          type: string
                  /users/{id}:
                    get:
                      operationId: listUsers
                      parameters:
                        - name: id
                          in: path
                          required: true
                          type: string
                """;
        OpenApiImporter.Result r = OpenApiImporter.parse(yaml);
        assertThat(r.operations()).extracting(OpenApiImporter.Candidate::key)
                .containsExactly("list_users", "list_users_2");
        JsonNode schema = JSON.readTree(r.operations().get(0).paramsSchema());
        assertThat(schema.path("x-locations").path("team").asText()).isEqualTo("query");
        assertThat(r.operations().get(1).risk()).isEqualTo("read");
    }

    @Test
    void somethingThatIsNotAnOpenApiDocumentIsRefused() {
        assertThatThrownBy(() -> OpenApiImporter.parse("hello: world")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("paths");
        assertThatThrownBy(() -> OpenApiImporter.parse("")).isInstanceOf(IllegalArgumentException.class);
        assertThat(OpenApiImporter.toolKey("getTicket", "GET", "/tickets/{id}", new java.util.HashSet<>()))
                .isEqualTo("get_ticket");
        assertThat(OpenApiImporter.toolKey("", "GET", "/tickets/{id}", new java.util.HashSet<>()))
                .isEqualTo("get_tickets_by_id");
    }
}
