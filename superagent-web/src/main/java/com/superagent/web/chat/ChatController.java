package com.superagent.web.chat;

import com.superagent.agent.chat.ChatService;
import com.superagent.agent.chat.ChatSuggestPrefs;
import com.superagent.agent.chat.ChatSuggestService;
import com.superagent.api.ApiPaths;
import com.superagent.api.ApiResponse;
import com.superagent.api.chat.ChatSuggestDto;
import com.superagent.api.chat.ChatSuggestRequest;
import com.superagent.api.chat.ChatSuggestSettingDto;
import com.superagent.api.chat.CreateSessionRequest;
import com.superagent.api.chat.EditMessageRequest;
import com.superagent.api.chat.LiveTurnDto;
import com.superagent.api.chat.RenameSessionRequest;
import com.superagent.api.chat.SendMessageRequest;
import com.superagent.api.chat.SessionDetailDto;
import com.superagent.api.chat.SessionDto;
import com.superagent.runtime.attachment.ImageAttachmentStore;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * Chat endpoints. Session/message management uses the standard
 * {@link ApiResponse} envelope; sending a message streams the agent's reply back
 * as Server-Sent Events.
 */
@RestController
public class ChatController {

    private final ChatService chatService;
    private final ImageAttachmentStore images;
    private final ChatSuggestService suggestService;
    private final ChatSuggestPrefs suggestPrefs;

    public ChatController(ChatService chatService, ImageAttachmentStore images,
                          ChatSuggestService suggestService, ChatSuggestPrefs suggestPrefs) {
        this.chatService = chatService;
        this.images = images;
        this.suggestService = suggestService;
        this.suggestPrefs = suggestPrefs;
    }

    @PostMapping(ApiPaths.SESSIONS)
    public ApiResponse<SessionDto> createSession(@RequestBody(required = false) CreateSessionRequest request,
                                                 Authentication auth) {
        return ApiResponse.ok(chatService.createSessionFor(request, auth.getName()));
    }

    @GetMapping(ApiPaths.SESSIONS)
    public ApiResponse<List<SessionDto>> listSessions(Authentication auth) {
        return ApiResponse.ok(chatService.listSessions(auth.getName()));
    }

    @GetMapping(ApiPaths.SESSIONS + "/{id}")
    public ApiResponse<SessionDetailDto> getSession(@PathVariable String id, Authentication auth) {
        chatService.requireAccess(id, auth.getName());
        return ApiResponse.ok(chatService.getSession(id));
    }

    @PutMapping(ApiPaths.SESSIONS + "/{id}/title")
    public ApiResponse<SessionDto> rename(@PathVariable String id, @RequestBody RenameSessionRequest request,
                                          Authentication auth) {
        chatService.requireAccess(id, auth.getName());
        return ApiResponse.ok(chatService.renameSession(id, request.title()));
    }

    @DeleteMapping(ApiPaths.SESSIONS + "/{id}")
    public ApiResponse<Void> deleteSession(@PathVariable String id, Authentication auth) {
        chatService.requireAccess(id, auth.getName());
        chatService.deleteSession(id);
        return ApiResponse.empty();
    }

    @PostMapping(value = ApiPaths.SESSIONS + "/{id}/messages", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter sendMessage(@PathVariable String id, @RequestBody SendMessageRequest request,
                                  Authentication auth) {
        chatService.requireAccess(id, auth.getName());
        return chatService.sendMessage(id, request.content(), request.images(), request.fileIds(),
                auth == null ? null : auth.getName(), request.model(), request.effort());
    }

    /** The sender is typing to this agent: its CLI starts now, so the message doesn't wait for it (see ChatService#prewarm). */
    @PostMapping(ApiPaths.AGENTS + "/{id}/prewarm")
    public ApiResponse<Boolean> prewarm(@PathVariable String id, @RequestBody(required = false) com.superagent.api.chat.PrewarmRequest request,
                                        Authentication auth) {
        com.superagent.api.chat.PrewarmRequest r = request == null ? new com.superagent.api.chat.PrewarmRequest(null, null) : request;
        return ApiResponse.ok(chatService.prewarm(id, auth.getName(), r.model(), r.effort()));
    }

    @GetMapping(ApiPaths.SESSIONS + "/{id}/messages/{messageId}/images/{index}")
    public ResponseEntity<byte[]> image(@PathVariable String id, @PathVariable String messageId,
                                        @PathVariable int index, Authentication auth) {
        chatService.requireAccess(id, auth.getName());
        return images.read(id, messageId, index).toResponse();
    }

    /** Polled by members who didn't start the running turn: whether the agent is answering, for whom, and its text so far. */
    @GetMapping(ApiPaths.SESSIONS + "/{id}/live")
    public ApiResponse<LiveTurnDto> live(@PathVariable String id, Authentication auth) {
        chatService.requireAccess(id, auth.getName());
        return ApiResponse.ok(chatService.live(id));
    }

    /** Ids of the caller's agents with a reply under way: polled by the sidebar. */
    @GetMapping(ApiPaths.AGENTS + "/replying")
    public ApiResponse<List<String>> replying(Authentication auth) {
        return ApiResponse.ok(chatService.replyingAgents(auth.getName()));
    }

    /** The running turn as it happens, for every viewer: the same events the sender's stream carries, replayed from the start. */
    @GetMapping(value = ApiPaths.SESSIONS + "/{id}/live/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter watchLive(@PathVariable String id, Authentication auth) {
        chatService.requireAccess(id, auth.getName());
        return chatService.watchLive(id, auth.getName());
    }

    @PostMapping(ApiPaths.SESSIONS + "/{id}/stop")
    public ApiResponse<Void> stop(@PathVariable String id, Authentication auth) {
        chatService.requireAccess(id, auth.getName());
        chatService.stopGeneration(id, auth.getName());
        return ApiResponse.empty();
    }

    @PutMapping(ApiPaths.SESSIONS + "/{id}/messages/{messageId}")
    public ApiResponse<Void> editMessage(@PathVariable String id, @PathVariable String messageId,
                                         @RequestBody EditMessageRequest request, Authentication auth) {
        chatService.requireAccess(id, auth.getName());
        chatService.editMessage(id, messageId, request.content());
        return ApiResponse.empty();
    }

    /** Predicts the user's next reply after the latest assistant message (ghost text); never stored. */
    @PostMapping(ApiPaths.CHAT_SUGGEST)
    public ApiResponse<ChatSuggestDto> suggest(@RequestBody(required = false) ChatSuggestRequest request,
                                               Authentication auth) {
        if (request == null || request.sessionId() == null || request.sessionId().isBlank()) {
            throw new IllegalArgumentException("sessionId 不能为空");
        }
        String user = auth.getName();
        chatService.requireAccess(request.sessionId(), user);
        return ApiResponse.ok(new ChatSuggestDto(suggestService.suggest(request.sessionId(), request.prefix(), user)));
    }

    @GetMapping(ApiPaths.CHAT_SUGGEST + "/enabled")
    public ApiResponse<ChatSuggestSettingDto> suggestEnabled(Authentication auth) {
        return ApiResponse.ok(new ChatSuggestSettingDto(suggestPrefs.enabled(auth.getName())));
    }

    @PutMapping(ApiPaths.CHAT_SUGGEST + "/enabled")
    public ApiResponse<ChatSuggestSettingDto> saveSuggestEnabled(@RequestBody(required = false) ChatSuggestSettingDto request,
                                                                 Authentication auth) {
        boolean enabled = request != null && request.enabled();
        suggestPrefs.setEnabled(auth.getName(), enabled);
        return ApiResponse.ok(new ChatSuggestSettingDto(suggestPrefs.enabled(auth.getName())));
    }
}
