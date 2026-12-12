package com.superagent.event.channel;

import com.superagent.core.channel.ChannelChatBinding;
import com.superagent.core.channel.ChannelChatBindingStore;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A chat feeds one project; rebinding replaces the target without touching stored messages. */
class ChannelChatBindingServiceTest {

    private final Map<String, ChannelChatBinding> rows = new HashMap<>();

    private final ChannelChatBindingStore store = new ChannelChatBindingStore() {
        @Override
        public Optional<ChannelChatBinding> find(String channel, String chatId) {
            return Optional.ofNullable(rows.get(channel + "/" + chatId));
        }

        @Override
        public void save(ChannelChatBinding binding) {
            rows.put(binding.channel() + "/" + binding.externalChatId(), binding);
        }

        @Override
        public void delete(String channel, String chatId) {
            rows.remove(channel + "/" + chatId);
        }

        @Override
        public List<ChannelChatBinding> byProject(String projectId) {
            return rows.values().stream().filter(b -> b.projectId().equals(projectId)).toList();
        }

        @Override
        public List<ChannelChatBinding> list() {
            return List.copyOf(rows.values());
        }
    };

    private final ChannelChatBindingService bindings = new ChannelChatBindingService(store);

    @Test
    void aChatFeedsOneProjectAndRebindingReplacesIt() {
        assertThat(bindings.bind("feishu", "chat-1", "p1", "u1").projectId()).isEqualTo("p1");
        assertThat(bindings.find("feishu", "chat-1")).get()
                .extracting(ChannelChatBinding::projectId).isEqualTo("p1");

        bindings.bind("feishu", "chat-1", "p2", "u1");

        assertThat(bindings.find("feishu", "chat-1")).get()
                .extracting(ChannelChatBinding::projectId).isEqualTo("p2");
        assertThat(bindings.byProject("p2")).hasSize(1);
        assertThat(bindings.byProject("p1")).isEmpty();
    }

    @Test
    void unbindingStopsRoutingAndBlankInputIsRefused() {
        bindings.bind("feishu", "chat-1", "p1", "u1");
        bindings.unbind("feishu", "chat-1");
        assertThat(bindings.find("feishu", "chat-1")).isEmpty();

        assertThatThrownBy(() -> bindings.bind("feishu", "", "p1", "u1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bindings.bind("feishu", "chat-1", " ", "u1"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
