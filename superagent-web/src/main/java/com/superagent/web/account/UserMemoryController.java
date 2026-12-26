package com.superagent.web.account;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.memory.MemoryExportDto;
import com.superagent.api.memory.UserMemoryDto;
import com.superagent.platform.memory.UserMemoryService;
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

/** The signed-in user's personal memory: they manage their own facts; no admin restriction. */
@RestController
public class UserMemoryController {

    private final UserMemoryService memory;

    public UserMemoryController(UserMemoryService memory) {
        this.memory = memory;
    }

    @GetMapping(ApiPaths.ACCOUNT_MEMORY)
    public ApiResponse<UserMemoryDto> memory(Authentication auth) {
        return ApiResponse.ok(view(auth.getName()));
    }

    @PostMapping(ApiPaths.ACCOUNT_MEMORY + "/facts")
    public ApiResponse<UserMemoryDto> addFact(@RequestBody Map<String, String> body, Authentication auth) {
        memory.add(auth.getName(), body.get("category"), body.get("text"));
        return ApiResponse.ok(view(auth.getName()));
    }

    @PatchMapping(ApiPaths.ACCOUNT_MEMORY + "/facts/{factId}")
    public ApiResponse<UserMemoryDto> updateFact(@PathVariable String factId, @RequestBody Map<String, String> body,
                                                 Authentication auth) {
        memory.update(auth.getName(), factId, body.get("category"), body.get("text"));
        return ApiResponse.ok(view(auth.getName()));
    }

    @DeleteMapping(ApiPaths.ACCOUNT_MEMORY + "/facts/{factId}")
    public ApiResponse<UserMemoryDto> deleteFact(@PathVariable String factId, Authentication auth) {
        memory.delete(auth.getName(), factId);
        return ApiResponse.ok(view(auth.getName()));
    }

    @GetMapping(ApiPaths.ACCOUNT_MEMORY + "/export")
    public ApiResponse<MemoryExportDto> exportMemory(Authentication auth) {
        return ApiResponse.ok(MemoryExportDto.from(memory.exportMemory(auth.getName())));
    }

    @PostMapping(ApiPaths.ACCOUNT_MEMORY + "/import")
    public ApiResponse<MemoryExportDto.ImportResult> importMemory(
            @RequestParam(defaultValue = "merge") String mode, @RequestBody MemoryExportDto file,
            Authentication auth) {
        return ApiResponse.ok(MemoryExportDto.from(memory.importMemory(auth.getName(), mode, file.toFile())));
    }

    private UserMemoryDto view(String userId) {
        var facts = memory.facts(userId).stream()
                .map(f -> new UserMemoryDto.Fact(f.id(), f.category(), f.text(), f.createdBy(), f.createdAt(),
                        f.updatedAt(), f.useCount()))
                .toList();
        return new UserMemoryDto(memory.summary(userId), memory.updatedAt(userId), facts);
    }
}
