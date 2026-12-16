package kr.co.trito.agent.dto;

import java.time.LocalDateTime;

public record AgentAskResponse(
        String conversationId,
        String answer,
        LocalDateTime timestamp
) {
}
