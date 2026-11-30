package com.damon.claude;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import reactor.core.publisher.Flux;

import java.util.Scanner;
import java.util.UUID;

@SpringBootApplication
public class DamonApplication {

    public static void main(String[] args) {
        SpringApplication.run(DamonApplication.class, args);
    }

    @Autowired
    private ChatClient chatSummarizerClient;

    @Bean
    CommandLineRunner commandLineRunner() {
        return args -> {
            String conversationId = UUID.randomUUID().toString();
            System.out.println("\n我是damon-claude:: (输入 exit 退出)\n");
            try (Scanner scanner = new Scanner(System.in)) {
                while (true) {
                    System.out.print("\n你: ");
                    String userMessage = scanner.nextLine().trim();
                    if (userMessage.isEmpty()) {
                        continue;
                    }
                    if ("exit".equalsIgnoreCase(userMessage)) {
                        break;
                    }
                    System.out.print("\nAI: ");
                    Flux<String> content = chatSummarizerClient.prompt()
                            .user(userMessage)
                            .advisors(SessionAdvisors.session(conversationId))
                            .stream()
                            .content();
                    content.doOnNext(System.out::print) // 实时监听并打印流式输出
                            .blockLast();               // 阻塞当前线程，等待 SSE 响应完成
                    System.out.println();
                }
            }
        };
    }
}