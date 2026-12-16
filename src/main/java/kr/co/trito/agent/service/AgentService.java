package kr.co.trito.agent.service;

import kr.co.trito.agent.dto.AgentAskRequest;
import kr.co.trito.agent.dto.AgentAskResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.AbstractChatMemoryAdvisor;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class AgentService {

    private final ChatClient agentChatClient;

    public AgentAskResponse ask(AgentAskRequest request) {
        String sessionId = request.resolvedConversationId();

        String answer = agentChatClient.prompt()
                .user(request.message())
                .advisors(spec -> spec.param(AbstractChatMemoryAdvisor.CHAT_MEMORY_CONVERSATION_ID_KEY, sessionId))
                .call()
                .content();

        return new AgentAskResponse(sessionId, answer, LocalDateTime.now());
    }

    public Flux<String> stream(String conversationId, String userMessage) {
        String sessionId = (conversationId == null || conversationId.isBlank()) ? "default-session" : conversationId;

        return agentChatClient.prompt()
                .user(userMessage)
                .advisors(spec -> spec.param(AbstractChatMemoryAdvisor.CHAT_MEMORY_CONVERSATION_ID_KEY, sessionId))
                .stream()
                .content();
    }
}
