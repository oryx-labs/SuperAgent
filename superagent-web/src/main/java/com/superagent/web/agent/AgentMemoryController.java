package com.superagent.web.agent;

import com.superagent.agent.AgentService;
import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.agent.AgentMemoryDto;
import com.superagent.api.memory.MemoryExportDto;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** An agent's long-term memory: members read it; its owner adds, edits and deletes facts or folds conversation in now. */
@RestController
public class AgentMemoryController {

    private final AgentService agents;

    public AgentMemoryController(AgentService agents) {
        this.agents = agents;
    }

    @GetMapping(ApiPaths.AGENTS + "/{id}/memory")
    public ApiResponse<AgentMemoryDto> memory(@PathVariable String id, Authentication auth) {
        return ApiResponse.ok(agents.memory(id, auth.getName()));
    }

    @PostMapping(ApiPaths.AGENTS + "/{id}/memory/facts")
    public ApiResponse<AgentMemoryDto> addFact(@PathVariable String id, @RequestBody Map<String, String> body,
                                               Authentication auth) {
        return ApiResponse.ok(agents.addFact(id, auth.getName(), body.get("category"), body.get("text")));
    }

    @PatchMapping(ApiPaths.AGENTS + "/{id}/memory/facts/{factId}")
    public ApiResponse<AgentMemoryDto> updateFact(@PathVariable String id, @PathVariable String factId,
                                                  @RequestBody Map<String, String> body, Authentication auth) {
        return ApiResponse.ok(agents.updateFact(id, auth.getName(), factId, body.get("category"), body.get("text")));
    }

    @DeleteMapping(ApiPaths.AGENTS + "/{id}/memory/facts/{factId}")
    public ApiResponse<AgentMemoryDto> deleteFact(@PathVariable String id, @PathVariable String factId,
                                                  Authentication auth) {
        return ApiResponse.ok(agents.deleteFact(id, auth.getName(), factId));
    }

    @PostMapping(ApiPaths.AGENTS + "/{id}/memory/distill")
    public ApiResponse<AgentMemoryDto> distill(@PathVariable String id, Authentication auth) {
        return ApiResponse.ok(agents.distillMemory(id, auth.getName()));
    }

    @GetMapping(ApiPaths.AGENTS + "/{id}/memory/export")
    public ApiResponse<MemoryExportDto> exportMemory(@PathVariable String id, Authentication auth) {
        return ApiResponse.ok(agents.exportMemory(id, auth.getName()));
    }

    @PostMapping(ApiPaths.AGENTS + "/{id}/memory/import")
    public ApiResponse<MemoryExportDto.ImportResult> importMemory(@PathVariable String id,
                                                                  @RequestParam(defaultValue = "merge") String mode,
                                                                  @RequestBody MemoryExportDto file,
                                                                  Authentication auth) {
        return ApiResponse.ok(agents.importMemory(id, auth.getName(), mode, file));
    }
}
