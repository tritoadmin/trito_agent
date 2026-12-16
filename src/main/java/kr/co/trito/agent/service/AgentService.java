package kr.co.trito.agent.service;

import kr.co.trito.agent.dto.AgentAskRequest;
import kr.co.trito.agent.dto.AgentAskResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.AbstractChatMemoryAdvisor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.net.SocketException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;

@Slf4j
@Service
public class AgentService {

    private final ChatClient agentChatClient;
    private final int maxRetries;
    private final long retryBackoffMillis;

    public AgentService(
            ChatClient agentChatClient,
            @Value("${agent.http-client.max-retries:2}") int maxRetries,
            @Value("${agent.http-client.retry-backoff-millis:300}") long retryBackoffMillis
    ) {
        this.agentChatClient = agentChatClient;
        this.maxRetries = maxRetries;
        this.retryBackoffMillis = retryBackoffMillis;
    }

    public AgentAskResponse ask(AgentAskRequest request) {
        String sessionId = request.resolvedConversationId();

        String answer = Mono.defer(() -> Mono.justOrEmpty(
                        agentChatClient.prompt()
                                .user(request.message())
                                .advisors(spec -> spec.param(AbstractChatMemoryAdvisor.CHAT_MEMORY_CONVERSATION_ID_KEY, sessionId))
                                .call()
                                .content()
                ))
                .retryWhen(connectionResetRetrySpec("ask", sessionId))
                .block();

        return new AgentAskResponse(sessionId, answer, LocalDateTime.now());
    }

    public Flux<String> stream(String conversationId, String userMessage) {
        String sessionId = (conversationId == null || conversationId.isBlank()) ? "default-session" : conversationId;

        return Flux.defer(() -> agentChatClient.prompt()
                        .user(userMessage)
                        .advisors(spec -> spec.param(AbstractChatMemoryAdvisor.CHAT_MEMORY_CONVERSATION_ID_KEY, sessionId))
                        .stream()
                        .content())
                .retryWhen(connectionResetRetrySpec("stream", sessionId));
    }

    private Retry connectionResetRetrySpec(String mode, String sessionId) {
        return Retry.backoff(maxRetries, Duration.ofMillis(retryBackoffMillis))
                .filter(this::isRetriableConnectionReset)
                .doBeforeRetry(signal -> log.warn(
                        "[AgentService][{}] 연결 리셋으로 재시도합니다. sessionId={}, attempt={}/{}",
                        mode, sessionId, signal.totalRetries() + 1, maxRetries
                ))
                .onRetryExhaustedThrow((spec, signal) -> signal.failure());
    }

    private boolean isRetriableConnectionReset(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof WebClientRequestException) {
                return true;
            }
            if (current instanceof SocketException) {
                String msg = Objects.toString(current.getMessage(), "").toLowerCase();
                if (msg.contains("connection reset") || msg.contains("broken pipe")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }
}