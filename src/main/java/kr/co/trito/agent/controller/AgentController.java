package kr.co.trito.agent.controller;

import kr.co.trito.agent.dto.AgentAskRequest;
import kr.co.trito.agent.dto.AgentAskResponse;
import kr.co.trito.agent.service.AgentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentController {

    private final AgentService agentService;

    @PostMapping("/ask")
    public AgentAskResponse ask(@RequestBody AgentAskRequest request) {
        return agentService.ask(request);
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<String> stream(
            @RequestParam(defaultValue = "default-session") String conversationId,
            @RequestParam String message
    ) {
        return agentService.stream(conversationId, message);
    }
}
