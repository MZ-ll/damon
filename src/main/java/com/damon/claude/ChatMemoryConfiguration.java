package com.damon.claude;

import okhttp3.internal.io.FileSystem;
import org.springaicommunity.agent.tools.FileSystemTools;
import com.damon.claude.tools.ShellTools;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionAdvisors;
import org.springframework.ai.session.compaction.ChatModelSummarizer;
import org.springframework.ai.session.compaction.TurnCountTrigger;
import org.springframework.ai.session.compaction.WindowCompactionStrategy;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.cglib.proxy.Proxy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import java.util.stream.Collectors;

@Configuration
public class ChatMemoryConfiguration {
        @Bean
        SessionService sessionService() {
            return DefaultSessionService.builder()
                    .sessionRepository(InMemorySessionRepository.builder().build())
                    .build();
        }

        /*
            chatClient：springai构建的用于对接大模型的对话代理(可以完成记忆/advisor等)
        */
        @Bean
        ChatClient chatClient(ChatClient.Builder builder, SessionService sessionService) {
            return builder
                    .defaultAdvisors(SessionAdvisors.builder(sessionService)
                            .compaction(
                                    new TurnCountTrigger(1),
                                    WindowCompactionStrategy.builder().lastTurns(1).build()
                                    //滑动窗口
                            )
                            .build()).defaultAdvisors(SimpleLoggerAdvisor.builder().build())
                    .build();
        }



    @Bean
    ChatClient chatSummarizerClient(ChatClient.Builder builder,
                                    ChatModel chatModel,
                                    SessionService sessionService,
                                    ToolCallbackProvider toolCallbackProvider) {

        // 1. 用动态代理包装底层 ChatModel，拦截并打印交给模型做摘要的原始内容与摘要结果
        ChatModel loggingSummarizerModel = (ChatModel) Proxy.newProxyInstance(
                ChatModel.class.getClassLoader(),
                new Class<?>[]{ChatModel.class},
                (proxy, method, args) -> {
                    if ("call".equals(method.getName())
                            && args != null
                            && args.length == 1
                            && args[0] instanceof Prompt prompt) {
                        System.out.println("\n========== [触发摘要压缩] 交给模型总结的原始内容 ==========");
                        prompt.getInstructions().forEach(msg ->
                                System.out.println("  [" + msg.getMessageType() + "]: " + msg.getText()));

                        ChatResponse response = (ChatResponse) method.invoke(chatModel, args);
                        System.out.println("========== [摘要生成结果]: "
                                + response.getResult().getOutput().getText() + "\n");
                        return response;
                    }
                    return method.invoke(chatModel, args);
                }
        );

        // 2. 构建带有“会话记忆 + 滚动摘要压缩 + 明文请求日志”的 ChatClient
        /*
         * 滚动摘要 + 滑动窗口执行流程（以 TurnCountTrigger(1) + lastTurns(1) 为例）：
         * 1. 发请求时：取 [原摘要] + [上一轮对话原文] + [当前提问] 组装成 Prompt 发给大模型（此时不调摘要）。
         * 2. 答复结束时：当前轮并入活跃视图，轮数达到 2（> 1），立即触发后台压缩：
         *    - 窗口保留：刚结束的 [本轮对话原文]；
         *    - 滑出压缩：[上一轮对话] 当场滑出窗口，连同 [原摘要] 一起交给底层 ChatModel 总结为 [新摘要]，供下一轮使用。
         */
        return builder
                .defaultAdvisors(SessionAdvisors.builder(sessionService)
                        .compaction(
                                new TurnCountTrigger(10), //超过一轮触发压缩
                                WindowCompactionStrategy.builder()
                                        .lastTurns(10) // 保留最近 1 轮完整问答原文
                                        .summarizer(ChatModelSummarizer.builder(loggingSummarizerModel)
                                                .overlapSize(2)
                                                .build())
                                        //被摘要的内容是原摘要+最近滑出窗口的一轮
                                        .build()
                        )
                        .build())
                .defaultAdvisors(SimpleLoggerAdvisor.builder()
                        .order(Ordered.LOWEST_PRECEDENCE - 1)
                        .requestToString(request -> {
                            if (request == null) {
                                return "null";
                            }
                            return request.prompt().getInstructions().stream().map(msg -> {
                                if (msg instanceof AssistantMessage am && am.hasToolCalls()) {
                                    String calls = am.getToolCalls().stream()
                                            .map(tc -> tc.name() + "(" + tc.arguments() + ")")
                                            .collect(Collectors.joining(", "));
                                    return "\n  [ASSISTANT]: " + am.getText() + " -> 调用工具: " + calls;
                                }
                                if (msg instanceof ToolResponseMessage trm) {
                                    String responses = trm.getResponses().stream()
                                            .map(tr -> tr.name() + " => " + tr.responseData())
                                            .collect(Collectors.joining(", "));
                                    return "\n  [TOOL]: " + responses;
                                }
                                return "\n  [" + msg.getMessageType() + "]: " + msg.getText();
                            }).collect(Collectors.joining());
                        })
                        .responseToString(response -> {
                            if (response == null || response.getResult() == null) {
                                return "null";
                             }
                            var metadata = response.getMetadata();
                            var usage = metadata.getUsage();
                            var result = response.getResult();
                            var output = result.getOutput();

                            StringBuilder sb = new StringBuilder();
                            sb.append("\n  [模型]: ").append(metadata.getModel())
                                    .append(" | [结束原因]: ").append(result.getMetadata().getFinishReason());
                            if (usage != null) {
                                sb.append(" | [Tokens]: 输入=").append(usage.getPromptTokens())
                                        .append(", 输出=").append(usage.getCompletionTokens())
                                        .append(", 总计=").append(usage.getTotalTokens());
                            }
                            if (output.getText() != null && !output.getText().isEmpty()) {
                                sb.append("\n  [回复内容]: ").append(output.getText());
                            }
                            if (output.hasToolCalls()) {
                                String calls = output.getToolCalls().stream()
                                        .map(tc -> tc.name() + "(" + tc.arguments() + ")")
                                        .collect(Collectors.joining(", "));
                                sb.append("\n  [触发工具]: ").append(calls);
                            }
                            return sb.toString();
                        })
                        .build())
                .defaultTools(FileSystemTools.builder().build(), ShellTools.builder().build(),toolCallbackProvider)
                .build();
    }
}