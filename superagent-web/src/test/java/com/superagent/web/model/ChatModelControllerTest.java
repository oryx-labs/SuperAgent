package com.superagent.web.model;

import com.superagent.agent.chat.ChatService;
import com.superagent.api.provider.ChatModelsDto;
import com.superagent.cost.ModelPriceService;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The model picker offers the company's models, then the CLIs on the caller's own computer. */
class ChatModelControllerTest {

    @Test
    void theCallersOwnComputerModelsFollowTheCompanys() {
        ModelPriceService prices = mock(ModelPriceService.class);
        ChatService chats = mock(ChatService.class);
        ChatModelsDto.Model opus = new ChatModelsDto.Model("opus", "claude", "anthropic", "advanced", null, null, List.of());
        ChatModelsDto.Model qoder = new ChatModelsDto.Model("local:qoder", "qoder", "local", ChatModelsDto.OWN_COMPUTER,
                null, null, List.of());
        when(prices.chatChoices()).thenReturn(new ChatModelsDto("opus", List.of(opus)));
        when(chats.ownComputerModels("bob")).thenReturn(List.of(qoder));

        ChatModelsDto listed = new ChatModelController(prices, chats)
                .list(UsernamePasswordAuthenticationToken.authenticated("bob", null, List.of())).data();

        assertThat(listed.models()).extracting(ChatModelsDto.Model::id).containsExactly("opus", "local:qoder");
        assertThat(listed.defaultModel()).isEqualTo("opus");
    }
}
