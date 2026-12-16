package kr.co.trito.agent.dto;

public record AgentAskRequest(
        String conversationId,
        String message
) {
    public String resolvedConversationId() {
        return (conversationId == null || conversationId.isBlank()) ? "default-session" : conversationId;
    }
}
