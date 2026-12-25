package com.superagent.web.memory;

import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.memory.CompanyInsightDto;
import com.superagent.api.memory.CompanyMemoryDto;
import com.superagent.api.memory.MemoryExportDto;
import com.superagent.core.memory.MemoryFact;
import com.superagent.platform.memory.CompanyMemoryService;
import org.springframework.security.access.prepost.PreAuthorize;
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

/**
 * The company's shared memory: every member reads what all agents are told to know; administrators curate the facts.
 */
@RestController
public class CompanyMemoryController {

    private final CompanyMemoryService memory;

    public CompanyMemoryController(CompanyMemoryService memory) {
        this.memory = memory;
    }

    @GetMapping(ApiPaths.COMPANY_MEMORY)
    public ApiResponse<CompanyMemoryDto> memory(Authentication auth) {
        return ApiResponse.ok(view(auth.getName()));
    }

    @PostMapping(ApiPaths.COMPANY_MEMORY + "/facts")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<CompanyMemoryDto> addFact(@RequestBody Map<String, String> body, Authentication auth) {
        memory.add(auth.getName(), body.get("category"), body.get("text"));
        return ApiResponse.ok(view(auth.getName()));
    }

    @PatchMapping(ApiPaths.COMPANY_MEMORY + "/facts/{factId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<CompanyMemoryDto> updateFact(@PathVariable String factId, @RequestBody Map<String, String> body,
                                                    Authentication auth) {
        memory.update(auth.getName(), factId, body.get("category"), body.get("text"));
        return ApiResponse.ok(view(auth.getName()));
    }

    @DeleteMapping(ApiPaths.COMPANY_MEMORY + "/facts/{factId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<CompanyMemoryDto> deleteFact(@PathVariable String factId, Authentication auth) {
        memory.delete(auth.getName(), factId);
        return ApiResponse.ok(view(auth.getName()));
    }

    /** What several agents or projects learned independently and the company hasn't adopted yet: administrators only. */
    @GetMapping(ApiPaths.COMPANY_MEMORY + "/insights")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<java.util.List<CompanyInsightDto>> insights() {
        return ApiResponse.ok(memory.insights().stream()
                .map(i -> new CompanyInsightDto(i.text(), i.category(), i.sources().stream()
                        .map(s -> new CompanyInsightDto.Source(s.kind(), s.id(), s.name())).toList()))
                .toList());
    }

    /** Adopts one of them into company memory. */
    @PostMapping(ApiPaths.COMPANY_MEMORY + "/insights/promote")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<CompanyMemoryDto> promote(@RequestBody Map<String, String> body, Authentication auth) {
        String text = body.get("text");
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("缺少要采纳的内容");
        }
        memory.promote(auth.getName(), text);
        return ApiResponse.ok(view(auth.getName()));
    }

    @GetMapping(ApiPaths.COMPANY_MEMORY + "/export")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<MemoryExportDto> exportMemory(Authentication auth) {
        return ApiResponse.ok(MemoryExportDto.from(memory.exportMemory(auth.getName())));
    }

    @PostMapping(ApiPaths.COMPANY_MEMORY + "/import")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<MemoryExportDto.ImportResult> importMemory(
            @RequestParam(defaultValue = "merge") String mode, @RequestBody MemoryExportDto file,
            Authentication auth) {
        return ApiResponse.ok(MemoryExportDto.from(memory.importMemory(auth.getName(), mode, file.toFile())));
    }

    private CompanyMemoryDto view(String user) {
        if (!memory.canRead(user)) {
            throw new com.superagent.core.error.ForbiddenException("公司的权限设置不允许你查看公司记忆");
        }
        var facts = memory.facts().stream()
                .map(f -> new CompanyMemoryDto.Fact(f.id(), f.category(), f.text(), f.createdBy(), f.createdAt(),
                        f.updatedAt(), f.useCount()))
                .toList();
        return new CompanyMemoryDto(memory.summary(), memory.updatedAt(), facts);
    }
}
