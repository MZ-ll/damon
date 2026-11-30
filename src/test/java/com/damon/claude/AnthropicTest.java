package com.damon.claude;

import org.junit.jupiter.api.Test;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import reactor.core.publisher.Flux;

@SpringBootTest
public class AnthropicTest {

    @Test
    public void testChatClient(@Autowired AnthropicChatModel chatModel) {
        ChatClient chatClient = ChatClient.builder(chatModel).build();
        String content = chatClient.prompt()
                .user("Hello")
                .call()
                .content();
        System.out.println(content);
    }

    /**

     */
    @Test
    public void testChatStream(@Autowired AnthropicChatModel chatModel) {
        ChatClient chatClient = ChatClient.builder(chatModel).build();
        Flux<String> content = chatClient.prompt()
                .user("Hello")
                .stream()
                .content();
        // 阻塞输出
        content.toIterable().forEach(System.out::println);
    }
}