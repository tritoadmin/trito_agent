package kr.co.trito.agent.config;

import java.time.Duration;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.Resource;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;

import io.netty.channel.ChannelOption;
import kr.co.trito.agent.tool.LocalFileTools;
import kr.co.trito.agent.tool.LocalSystemTools;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

@Configuration
public class ChatClientConfig {

    @Value("classpath:/prompts/system-agent.st")
    private Resource systemPromptResource;

    @Value("${agent.http-client.pool-name:trito-llm-pool}")
    private String poolName;

    @Value("${agent.http-client.max-connections:100}")
    private int maxConnections;

    @Value("${agent.http-client.max-idle-seconds:15}")
    private long maxIdleSeconds;

    @Value("${agent.http-client.max-life-seconds:60}")
    private long maxLifeSeconds;

    @Value("${agent.http-client.pending-acquire-timeout-seconds:10}")
    private long pendingAcquireTimeoutSeconds;

    @Value("${agent.http-client.connect-timeout-seconds:5}")
    private int connectTimeoutSeconds;

    @Value("${agent.http-client.response-timeout-seconds:120}")
    private long responseTimeoutSeconds;

    @Value("${agent.http-client.max-in-memory-mb:10}")
    private int maxInMemoryMb;

    @Bean
    public ChatMemory chatMemory() {
        return new InMemoryChatMemory();
    }

    @Bean(destroyMethod = "disposeLater")
    public ConnectionProvider llmConnectionProvider() {
        return ConnectionProvider.builder(poolName)
                .maxConnections(maxConnections)
                .maxIdleTime(Duration.ofSeconds(maxIdleSeconds))
                .maxLifeTime(Duration.ofSeconds(maxLifeSeconds))
                .pendingAcquireTimeout(Duration.ofSeconds(pendingAcquireTimeoutSeconds))
                .lifo()
                .build();
    }

    @Bean
    @Primary
    public WebClient.Builder llmWebClientBuilder(ConnectionProvider llmConnectionProvider) {
        HttpClient reactorHttpClient = HttpClient.create(llmConnectionProvider)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, connectTimeoutSeconds * 1000)
                .responseTimeout(Duration.ofSeconds(responseTimeoutSeconds));

        ExchangeStrategies strategies = ExchangeStrategies.builder()
                .codecs(configurer -> configurer.defaultCodecs().maxInMemorySize(maxInMemoryMb * 1024 * 1024))
                .build();

        return WebClient.builder()
                .clientConnector(new ReactorClientHttpConnector(reactorHttpClient))
                .exchangeStrategies(strategies);
    }

    @Bean
    public ChatClient agentChatClient(
            ChatClient.Builder builder,
            LocalSystemTools localSystemTools,
            LocalFileTools localFileTools,
            ChatMemory chatMemory
    ) {
        return builder
                .defaultSystem(systemPromptResource)
                .defaultTools(localSystemTools)
                .defaultTools(localFileTools)
                .defaultAdvisors(new MessageChatMemoryAdvisor(chatMemory))
                .build();
    }
}