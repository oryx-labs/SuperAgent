package com.superagent.web.knowledge;

import com.superagent.agent.AgentService;
import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.knowledge.AuthorizeKnowledgeBaseRequest;
import com.superagent.api.knowledge.KnowledgeAdapterDto;
import com.superagent.api.knowledge.CreateKnowledgeBaseRequest;
import com.superagent.api.knowledge.KnowledgeAuthDto;
import com.superagent.api.knowledge.KnowledgeBaseDto;
import com.superagent.api.knowledge.KnowledgeBaseSummaryDto;
import com.superagent.api.knowledge.KnowledgeSearchResultDto;
import com.superagent.api.knowledge.KnowledgeSelectionDto;
import com.superagent.api.knowledge.UpdateKnowledgeBaseRequest;
import com.superagent.core.error.ForbiddenException;
import com.superagent.core.knowledge.KnowledgeSearch;
import com.superagent.core.knowledge.KnowledgeSearchQuery;
import com.superagent.core.knowledge.KnowledgeSearchResult;
import com.superagent.core.knowledge.KnowledgeSelection;
import com.superagent.knowledge.KnowledgeBaseService;
import com.superagent.knowledge.KnowledgeOAuthException;
import com.superagent.knowledge.KnowledgeOAuthService;
import com.superagent.project.ProjectService;
import com.superagent.web.integration.AppUrl;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/** Knowledge bases: configuration, per-person authorisation, and the one search behind the search page. */
@RestController
public class KnowledgeController {

    private final KnowledgeBaseService bases;
    private final KnowledgeSearch search;
    private final AgentService agents;
    private final ProjectService projects;
    private final KnowledgeOAuthService oauth;
    private final AppUrl appUrl;

    public KnowledgeController(KnowledgeBaseService bases, KnowledgeSearch search, AgentService agents,
                               ProjectService projects, KnowledgeOAuthService oauth, AppUrl appUrl) {
        this.bases = bases;
        this.search = search;
        this.agents = agents;
        this.projects = projects;
        this.oauth = oauth;
        this.appUrl = appUrl;
    }

    @GetMapping(ApiPaths.KNOWLEDGE + "/selection")
    public ApiResponse<KnowledgeSelectionDto> selection(@RequestParam String scopeType, @RequestParam String scopeId,
                                                        Authentication auth) {
        requireOwner(scopeType, scopeId, auth.getName());
        return ApiResponse.ok(bases.selection(scopeType, scopeId));
    }

    /** Narrows an Agent / project to some bases; only its owner may. An empty list goes back to every enabled base. */
    @PutMapping(ApiPaths.KNOWLEDGE + "/selection")
    public ApiResponse<KnowledgeSelectionDto> select(@RequestBody KnowledgeSelectionDto request, Authentication auth) {
        requireOwner(request.scopeType(), request.scopeId(), auth.getName());
        return ApiResponse.ok(bases.select(request.scopeType(), request.scopeId(), request.bases()));
    }

    private void requireOwner(String scopeType, String scopeId, String user) {
        if (KnowledgeSelection.AGENT.equals(KnowledgeSelection.scope(scopeType))) {
            agents.require(scopeId, user); // not found unless the caller owns it
        } else if (!user.equals(projects.get(scopeId, user).owner())) {
            throw new ForbiddenException("只有项目负责人能改项目的知识库范围");
        }
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(ApiPaths.KNOWLEDGE + "/bases")
    public ApiResponse<List<KnowledgeBaseDto>> bases() {
        return ApiResponse.ok(bases.list());
    }

    /** The code adapters installed, for adding a knowledge base. */
    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping(ApiPaths.KNOWLEDGE + "/adapters")
    public ApiResponse<List<KnowledgeAdapterDto>> adapters() {
        return ApiResponse.ok(bases.adapters());
    }

    /** Names and status only: what a normal user may filter a search by. */
    @GetMapping(ApiPaths.KNOWLEDGE + "/bases/available")
    public ApiResponse<List<KnowledgeBaseSummaryDto>> available() {
        return ApiResponse.ok(bases.available());
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping(ApiPaths.KNOWLEDGE + "/bases")
    public ApiResponse<KnowledgeBaseDto> create(@RequestBody CreateKnowledgeBaseRequest request) {
        return ApiResponse.ok(bases.create(request));
    }

    /** Handshake and list tools as the administrator; the outcome is stored as the base's health. */
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping(ApiPaths.KNOWLEDGE + "/bases/{id}/test")
    public ApiResponse<KnowledgeBaseDto> test(@PathVariable String id, Authentication auth) {
        return ApiResponse.ok(bases.test(id, auth.getName()));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping(ApiPaths.KNOWLEDGE + "/bases/{id}")
    public ApiResponse<KnowledgeBaseDto> update(@PathVariable String id,
                                                @RequestBody UpdateKnowledgeBaseRequest request) {
        return ApiResponse.ok(bases.update(id, request));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping(ApiPaths.KNOWLEDGE + "/bases/{id}")
    public ApiResponse<Void> delete(@PathVariable String id) {
        bases.delete(id);
        return ApiResponse.empty();
    }

    @GetMapping(ApiPaths.KNOWLEDGE + "/auth")
    public ApiResponse<List<KnowledgeAuthDto>> auths(Authentication auth) {
        return ApiResponse.ok(bases.auths(auth.getName()));
    }

    /**
     * Starts the caller's own OAuth sign-in to a knowledge base. Reached by full-page navigation, so every outcome is
     * a redirect: to the provider, or back to the Knowledge page with a flag the page shows.
     */
    @GetMapping(ApiPaths.KNOWLEDGE + "/bases/{id}/oauth/authorize")
    public ResponseEntity<Void> oauthStart(@PathVariable String id, Authentication auth, HttpServletRequest request) {
        try {
            return redirect(oauth.authorizeUrl(id, auth.getName(), appUrl.base(request)));
        } catch (KnowledgeOAuthException e) {
            return redirect(back("kn_oauth_error", e.code()));
        }
    }

    @GetMapping(KnowledgeOAuthService.CALLBACK_PATH)
    public ResponseEntity<Void> oauthCallback(@RequestParam(required = false) String code,
                                              @RequestParam(required = false) String state,
                                              @RequestParam(required = false) String error,
                                              Authentication auth) {
        if (error != null && !error.isBlank()) {
            return redirect(back("kn_oauth_error", error));
        }
        try {
            return redirect(back("kn_oauth", oauth.callback(code, state, auth.getName())));
        } catch (KnowledgeOAuthException e) {
            return redirect(back("kn_oauth_error", e.code()));
        }
    }

    private static ResponseEntity<Void> redirect(String location) {
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(location)).build();
    }

    /** Back into the app, relative so it lands on whatever host the browser used. */
    private static String back(String key, String value) {
        return "/?" + key + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8) + "#knowledge";
    }

    /** Stores the caller's own key for a base that asks for authorisation; the key is encrypted and not returned. */
    @PostMapping(ApiPaths.KNOWLEDGE + "/bases/{id}/authorize")
    public ApiResponse<KnowledgeAuthDto> authorize(@PathVariable String id,
                                                   @RequestBody AuthorizeKnowledgeBaseRequest request,
                                                   Authentication auth) {
        return ApiResponse.ok(bases.authorize(id, auth.getName(), request));
    }

    @DeleteMapping(ApiPaths.KNOWLEDGE + "/bases/{id}/authorize")
    public ApiResponse<Void> revoke(@PathVariable String id, Authentication auth) {
        bases.revoke(id, auth.getName());
        return ApiResponse.empty();
    }

    @GetMapping(ApiPaths.KNOWLEDGE + "/search")
    public ApiResponse<KnowledgeSearchResultDto> search(@RequestParam String q,
                                                        @RequestParam(required = false) String bases,
                                                        @RequestParam(required = false) String types,
                                                        @RequestParam(defaultValue = "8") int limit,
                                                        Authentication auth) {
        KnowledgeSearchResult result = search.search(new KnowledgeSearchQuery(q, csv(bases), csv(types),
                auth.getName(), null, null, limit));
        return ApiResponse.ok(new KnowledgeSearchResultDto(
                result.hits().stream().map(h -> new KnowledgeSearchResultDto.Hit(h.base(), h.baseName(), h.type(),
                        h.ref(), h.title(), h.locator(), h.snippet(), h.url(), h.updatedAt(), h.score())).toList(),
                result.bases(),
                result.unavailable().stream()
                        .map(u -> new KnowledgeSearchResultDto.Unavailable(u.base(), u.reason())).toList()));
    }

    private static List<String> csv(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }
}
